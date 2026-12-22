package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.core.PartitionProvisioner;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Packs each hour of samples that has passed into one row per series, about a twentieth of the size, and empties the
 * slots of {@code metric_recent} whose hours are packed (ADR-0287). An hour and the mark that says it is packed are
 * written in one transaction, so a reader sees it in one place or in the other.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class MetricPacker {

    /** The slots of {@code metric_recent}: its partitions, one per hour in turn. */
    static final int SLOTS = 4;

    /** A write that began just before the hour ended, or the total of its last minute, may still be on its way. */
    private static final Duration IN_FLIGHT = Duration.ofMinutes(5);

    private static final String PACK = """
            INSERT INTO metric_chunk (hour, series_id, average, peak, growth, offsets, samples)
            SELECT h.hour, s.series_id, s.average, s.peak,
                   s.growth + coalesce(greatest(s.samples[1] - before.samples[cardinality(before.samples)], 0), 0),
                   s.offsets, s.samples
              FROM (SELECT ?::timestamptz AS hour) h
             CROSS JOIN LATERAL (
                   SELECT series_id, avg(value) AS average, max(value) AS peak,
                          coalesce(sum(greatest(value - previous, 0)) FILTER (WHERE previous IS NOT NULL), 0) AS growth,
                          array_agg(floor(extract(epoch FROM ts - h.hour) * 1000)::integer ORDER BY ts) AS offsets,
                          array_agg(value ORDER BY ts) AS samples
                     FROM (SELECT series_id, ts, value,
                                  lag(value) OVER (PARTITION BY series_id ORDER BY ts) AS previous
                             FROM metric_recent
                            WHERE slot = ? AND ts >= h.hour AND ts < h.hour + interval '1 hour') r
                    GROUP BY series_id) s
              LEFT JOIN metric_chunk before
                ON before.series_id = s.series_id AND before.hour = h.hour - interval '1 hour'
            """;

    /** Whether a slot holds rows, and none that a reader may still need. */
    private static final String EMPTIABLE = """
            SELECT EXISTS (SELECT 1 FROM metric_recent WHERE slot = ?::smallint)
               AND NOT EXISTS (SELECT 1 FROM metric_recent
                                WHERE slot = ?::smallint
                                  AND ts >= (SELECT packed_until FROM metric_packing) - interval '1 hour')
            """;

    private static final List<String> TRUNCATE = List.of(
            "TRUNCATE metric_recent_0",
            "TRUNCATE metric_recent_1",
            "TRUNCATE metric_recent_2",
            "TRUNCATE metric_recent_3");

    /** Puts packed hours back as they were, for a clock that was ahead when they were packed. */
    private static final String UNPACK = """
            INSERT INTO metric_recent (ts, value, series_id, slot)
            SELECT c.hour + u.at * interval '1 millisecond', u.value, c.series_id,
                   (floor(extract(epoch FROM c.hour) / 3600)::bigint % 4)::smallint
              FROM metric_chunk c, unnest(c.offsets, c.samples) AS u(at, value)
             WHERE c.hour >= ?
            ON CONFLICT DO NOTHING
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final PartitionProvisioner partitions;

    /** Packs every hour that has passed, oldest first, then empties what is no longer read. */
    void pack() {
        transactions.executeWithoutResult(status -> followTheClockBack());
        Instant until = now().minus(IN_FLIGHT).truncatedTo(ChronoUnit.HOURS);
        while (!Thread.currentThread().isInterrupted()) {
            Optional<Instant> hour = nextHour(until);
            if (hour.isEmpty()) {
                break;
            }
            // The day may be past: Rahdar was down since, and housekeeping has dropped it or it never had one.
            partitions.ensureFor(MetricSampleStore.CHUNKS.table(), hour.get());
            transactions.executeWithoutResult(status -> pack(hour.get()));
        }
        emptySlots();
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT now()", Timestamp.class).toInstant();
    }

    /** The first hour that is not packed and holds a sample; with none, everything is marked as packed. */
    private Optional<Instant> nextHour(Instant until) {
        return transactions.execute(status -> {
            jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
            Instant packed = lockMark();
            if (!packed.isBefore(until)) {
                return Optional.empty();
            }
            Timestamp first = jdbc.queryForObject(
                    "SELECT min(ts) FROM metric_recent WHERE ts >= ? AND ts < ?",
                    Timestamp.class,
                    Timestamp.from(packed),
                    Timestamp.from(until));
            if (first == null) {
                mark(until);
                return Optional.empty();
            }
            return Optional.of(first.toInstant().truncatedTo(ChronoUnit.HOURS));
        });
    }

    private void pack(Instant hour) {
        jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
        if (lockMark().isAfter(hour)) {
            return; // another replica was here in between
        }
        int series = jdbc.update(PACK, Timestamp.from(hour), slot(hour));
        mark(hour.plus(1, ChronoUnit.HOURS));
        log.debug("Packed the samples of {} series from {}", series, hour);
    }

    /**
     * A mark in the future was set by a clock that ran ahead and was put right. New samples are before it, where no
     * reader looks for them. What was packed from this hour on is unpacked, and the mark goes back to the end of the
     * last hour that stays packed.
     */
    private void followTheClockBack() {
        Instant hour = now().truncatedTo(ChronoUnit.HOURS);
        if (!lockMark().isAfter(hour)) {
            return;
        }
        jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
        Timestamp from = Timestamp.from(hour);
        jdbc.update(UNPACK, from);
        jdbc.update("DELETE FROM metric_chunk WHERE hour >= ?", from);
        // Not to this hour: the one before may be waiting to be packed.
        Timestamp last = jdbc.queryForObject(
                "SELECT max(hour) FROM metric_chunk WHERE hour >= ?",
                Timestamp.class,
                Timestamp.from(hour.minus(SLOTS, ChronoUnit.HOURS)));
        Instant packed = last == null
                ? hour.minus(SLOTS - 2L, ChronoUnit.HOURS)
                : last.toInstant().plus(1, ChronoUnit.HOURS);
        mark(packed);
        // A day that is packed again is folded again, from what is really in it.
        Timestamp day = Timestamp.from(packed.truncatedTo(ChronoUnit.DAYS));
        jdbc.update("DELETE FROM metric_day WHERE day >= ?", day);
        jdbc.update(
                "UPDATE metric_packing SET folded_until = least(folded_until, ?) WHERE folded_until IS NOT NULL", day);
        log.warn("The database clock went back: samples are packed again from {}", packed);
    }

    private Instant lockMark() {
        return jdbc.queryForObject("SELECT packed_until FROM metric_packing FOR UPDATE", Timestamp.class)
                .toInstant();
    }

    private void mark(Instant until) {
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(until));
    }

    /**
     * Empties each slot that holds only packed hours. One hour more is left, for a reader that began before the last
     * one was packed, and never the slot that is written now or the one that comes next.
     */
    private void emptySlots() {
        Instant now = now();
        for (int slot = 0; slot < SLOTS; slot++) {
            if (slot == slot(now) || slot == slot(now.plus(1, ChronoUnit.HOURS))) {
                continue;
            }
            int due = slot;
            try {
                transactions.executeWithoutResult(status -> empty(due));
            } catch (RuntimeException e) {
                log.warn("Could not empty slot {}; the next run tries again", due, e);
            }
        }
    }

    private void empty(int slot) {
        jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
        if (Boolean.TRUE.equals(jdbc.queryForObject(EMPTIABLE, Boolean.class, slot, slot))) {
            jdbc.execute(TRUNCATE.get(slot));
        }
    }

    static int slot(Instant at) {
        return (int) (at.getEpochSecond() / 3600 % SLOTS);
    }
}
