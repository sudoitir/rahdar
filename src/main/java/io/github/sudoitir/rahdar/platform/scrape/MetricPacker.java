package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.core.PartitionProvisioner;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
            INSERT INTO metric_chunk (hour, series_id, offsets, samples)
            SELECT ?::timestamptz, series_id,
                   array_agg(floor(extract(epoch FROM ts - ?::timestamptz) * 1000)::integer ORDER BY ts),
                   array_agg(value ORDER BY ts)
              FROM metric_recent
             WHERE slot = ? AND ts >= ? AND ts < ?
             GROUP BY series_id
            ON CONFLICT DO NOTHING
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final PartitionProvisioner partitions;

    /** Packs every hour that has passed, oldest first, then empties what is no longer read. */
    void pack() {
        Instant until = jdbc.queryForObject("SELECT now()", Timestamp.class)
                .toInstant()
                .minus(IN_FLIGHT)
                .truncatedTo(ChronoUnit.HOURS);
        while (!Thread.currentThread().isInterrupted()
                && Boolean.TRUE.equals(
                        partitions.retryingNoPartition(() -> transactions.execute(status -> packNext(until))))) {
            // one hour, one transaction
        }
        emptySlots();
    }

    /** @return whether an hour was packed */
    private boolean packNext(Instant until) {
        jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
        Instant packed = jdbc.queryForObject("SELECT packed_until FROM metric_packing FOR UPDATE", Timestamp.class)
                .toInstant();
        if (!packed.isBefore(until)) {
            return false;
        }
        // Nothing is stored while Rahdar is down: go on from the first hour that holds a sample.
        Timestamp first = jdbc.queryForObject(
                "SELECT min(ts) FROM metric_recent WHERE ts >= ? AND ts < ?",
                Timestamp.class,
                Timestamp.from(packed),
                Timestamp.from(until));
        if (first == null) {
            mark(until);
            return false;
        }
        Instant hour = first.toInstant().truncatedTo(ChronoUnit.HOURS);
        Instant end = hour.plus(1, ChronoUnit.HOURS);
        Timestamp from = Timestamp.from(hour);
        int series = jdbc.update(PACK, from, from, slot(hour), from, Timestamp.from(end));
        mark(end);
        log.debug("Packed the samples of {} series from {}", series, hour);
        return true;
    }

    private void mark(Instant until) {
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(until));
    }

    /**
     * Empties each slot that holds only packed hours. One hour more is left, for a reader that began before the last
     * one was packed, and never the slot that is written now or the one that comes next.
     */
    private void emptySlots() {
        Instant now = jdbc.queryForObject("SELECT now()", Timestamp.class).toInstant();
        for (int slot = 0; slot < SLOTS; slot++) {
            if (slot == slot(now) || slot == slot(now.plus(1, ChronoUnit.HOURS))) {
                continue;
            }
            String table = "metric_recent_" + slot;
            transactions.executeWithoutResult(status -> {
                Boolean done = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM %1$s)
                           AND NOT EXISTS (SELECT 1 FROM %1$s
                                            WHERE ts >= (SELECT packed_until FROM metric_packing) - interval '1 hour')
                        """.formatted(table), Boolean.class);
                if (Boolean.TRUE.equals(done)) {
                    jdbc.execute("TRUNCATE " + table);
                }
            });
        }
    }

    static int slot(Instant at) {
        return (int) (at.getEpochSecond() / 3600 % SLOTS);
    }
}
