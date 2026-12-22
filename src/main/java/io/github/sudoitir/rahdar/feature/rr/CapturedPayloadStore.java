package io.github.sudoitir.rahdar.feature.rr;

import io.github.sudoitir.rahdar.kernel.lifecycle.ManagedStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef.QuotaUnit;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreUsage;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionDrops;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The captured request and reply bodies inside {@code rr_event.detail}, under the data lifecycle
 * (ADR-0134). Purging strips the payload keys from old events and keeps the events, so a flow's timeline
 * outlives its bodies; a timeline that lost a body simply shows the event without one.
 */
class CapturedPayloadStore implements ManagedStore {

    private static final StoreDef DEF = new StoreDef(
            "captured-payloads",
            "Captured payloads",
            List.of("rr_event"),
            QuotaUnit.BYTES,
            Duration.ofDays(3),
            Duration.ofHours(1),
            Duration.ofDays(90));

    /** {@code jsonb_exists}, not the {@code ?} operator, which JDBC would read as a placeholder. */
    private static final String HAS_PAYLOAD = "jsonb_exists(detail, '" + RrPayloads.BODY_PREVIEW + "')";

    private static final String KEYS =
            RrPayloads.KEYS.stream().map(k -> "'" + k + "'").collect(Collectors.joining(","));
    private static final String WITHOUT = "(detail - ARRAY[" + KEYS + "])";

    /** What stripping frees for one event: its detail's size minus the size left over. */
    private static final String FREED = "octet_length(detail::text) - octet_length(" + WITHOUT + "::text)";

    private static final String OLD = "ts < ? AND " + HAS_PAYLOAD;

    /** Takes the names of the keys to strip as one text, separated by commas. */
    private static final String STRIP_OLDEST = """
            WITH named AS (SELECT string_to_array(?, ',') AS keys),
            batch AS (
                SELECT seq, ts, octet_length(detail::text) - octet_length((detail - keys)::text) AS freed
                  FROM rr_event, named
                 WHERE ts >= ? AND ts < ? AND jsonb_exists(detail, 'bodyPreview')
                 LIMIT ?),
            taken AS (SELECT seq, ts, freed, sum(freed) OVER (ORDER BY ts, seq) - freed AS before FROM batch),
            stripped AS (
                UPDATE rr_event e SET detail = nullif(e.detail - n.keys, '{}'::jsonb)
                  FROM taken t, named n
                 WHERE e.seq = t.seq AND e.ts = t.ts AND t.before < ?
                RETURNING t.freed)
            SELECT coalesce(sum(freed), 0) FROM stripped
            """;

    private final JdbcTemplate jdbc;
    private final PartitionDrops drops;

    /** The days before this hold no body, so a trim need not read them again; a past day never gains one. */
    private volatile Instant strippedBefore = Instant.EPOCH;

    CapturedPayloadStore(JdbcTemplate jdbc, PartitionDrops drops) {
        this.jdbc = jdbc;
        this.drops = drops;
    }

    @Override
    public StoreDef def() {
        return DEF;
    }

    /** A real count: only the events that hold a body, and the bytes that stripping would free. */
    @Override
    public StoreUsage usage() {
        return jdbc.queryForObject(
                "SELECT count(*), coalesce(sum(" + FREED + "), 0) FROM rr_event WHERE " + HAS_PAYLOAD,
                (rs, i) -> new StoreUsage(rs.getLong(1), rs.getLong(2)));
    }

    @Override
    public PurgeEstimate preview(Instant cutoff) {
        return jdbc.queryForObject(
                "SELECT count(*), coalesce(sum(" + FREED + "), 0) FROM rr_event WHERE " + OLD,
                (rs, i) -> new PurgeEstimate(rs.getLong(1), rs.getLong(2)),
                Timestamp.from(cutoff));
    }

    /**
     * By primary key, not {@code ctid}: the table is partitioned and a {@code ctid} is only unique within one
     * partition. An emptied detail becomes null, as it is when recorded.
     */
    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        return jdbc.update(
                "UPDATE rr_event SET detail = nullif(" + WITHOUT + ", '{}'::jsonb) WHERE (seq, ts) IN (SELECT seq, ts"
                        + " FROM rr_event WHERE " + OLD + " LIMIT ?)",
                Timestamp.from(cutoff),
                limit);
    }

    /**
     * Strips bodies of the oldest day that has any, until their sizes add up to {@code excessBytes}; the shortest
     * retention stays. One day at a time, because the table has no index that leads with the time: a batch reads one
     * partition and stops at its limit.
     */
    @Override
    public long trimOldestBytes(long excessBytes, int limit) {
        Instant keepFrom = Instant.now().minus(DEF.minRetention());
        for (Instant day : drops.starts(RrFlowStore.EVENT_PARTITIONS)) {
            if (day.isBefore(strippedBefore)) {
                continue;
            }
            Instant next = day.plus(1, ChronoUnit.DAYS);
            Instant end = next.isBefore(keepFrom) ? next : keepFrom;
            if (!day.isBefore(end)) {
                return 0;
            }
            long freed = strip(day, end, excessBytes, limit);
            if (freed > 0) {
                return freed;
            }
            if (end.equals(next)) {
                strippedBefore = next;
            }
        }
        return 0;
    }

    private long strip(Instant from, Instant to, long excessBytes, int limit) {
        Long freed = jdbc.queryForObject(
                STRIP_OLDEST,
                Long.class,
                String.join(",", RrPayloads.KEYS),
                Timestamp.from(from),
                Timestamp.from(to),
                limit,
                excessBytes);
        return freed == null ? 0 : freed;
    }
}
