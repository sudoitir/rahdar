package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.kernel.core.SharedReads;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.platform.broker.PartialArrivals;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Since when the oldest message of a backlog waits, worked out from what is stored: with 1,000 arrivals counted and 40
 * waiting, the oldest that waits is the 961st, and it arrived when the counter passed 960. That holds for a queue that is
 * read in order. No broker is asked (ADR-0297).
 */
@Repository
@RequiredArgsConstructor
public class OldestWaiting {

    /** How far back it looks. What waits longer is said to wait at least this long. */
    static final Duration HORIZON = Duration.ofDays(1);

    /**
     * Since when, on the node where it waits longest.
     *
     * @param atLeast it may have waited longer: the counter began again since, samples are missing, or the search ended
     */
    public record Waiting(Instant since, boolean atLeast) {}

    /**
     * What is known of a subscription, over the nodes that answer for it.
     *
     * @param waiting null when nothing is known to wait
     * @param whole false when a node that holds it was not read lately, gave no backlog, or does not count arrivals
     * @param partitions how many partitions its counters add up. With more than one the wait is that of the newest
     *     arrivals on all of them, and one partition may wait longer
     */
    public record Reading(
            @Nullable String destination, @Nullable Waiting waiting, boolean whole, int partitions) {

        /** Whether it may have waited longer than {@link #waiting} says. */
        public boolean lowerBound() {
            return !whole || partitions > 1 || (waiting != null && waiting.atLeast());
        }
    }

    /**
     * For each queue on each node with a backlog, back from its last reading: the first sample that is not part of the
     * wait. That is one that counted no more than has been read, or one above the sample after it, from before the counter
     * began again. The wait began with the sample after it. Samples that are not packed are searched first. Of the packed
     * hours before them only the ends are compared, and what the hour counted with what its ends differ by, which are the
     * same unless the counter fell in between; only the hour that is found is opened.
     */
    private static final String SEARCH = """
            WITH packed AS MATERIALIZED (SELECT packed_until AS until FROM metric_packing),
                 cell AS (
                 SELECT * FROM unnest(?::text[], ?::uuid[], ?::bigint[], ?::bigint[], ?::timestamptz[])
                            AS c(subscription, node_id, backlog, enqueued, seen_at))
            SELECT w.subscription, w.node_id,
                   CASE WHEN recent.ts IS NOT NULL THEN coalesce(recent.next_ts, w.seen_at)
                        WHEN packed_hour.ts IS NOT NULL THEN packed_hour.ts
                        ELSE coalesce(earliest.ts, oldest.ts, w.seen_at) END AS since,
                   CASE WHEN recent.ts IS NOT NULL
                             THEN recent.value > coalesce(recent.next_value, w.enqueued)
                                  OR coalesce(recent.next_ts, w.seen_at) - recent.ts > interval '15 minutes'
                        WHEN packed_hour.ts IS NOT NULL THEN packed_hour.at_least
                        ELSE true END AS at_least
              FROM cell w CROSS JOIN packed p
              JOIN metric_series s ON s.cluster_id = ?::uuid AND s.subject_kind = 'QUEUE' AND s.metric = ?
                                       AND s.subject_path = w.subscription AND s.node_id = w.node_id
              LEFT JOIN LATERAL (
                   SELECT x.ts, x.value, x.next_ts, x.next_value
                     FROM (SELECT r.ts, r.value, lag(r.ts) OVER (ORDER BY r.ts DESC) AS next_ts,
                                  lag(r.value) OVER (ORDER BY r.ts DESC) AS next_value
                             FROM metric_recent r
                            WHERE r.series_id = s.id AND r.ts >= p.until AND r.ts <= w.seen_at) x
                    WHERE x.value <= w.enqueued - w.backlog OR x.value > coalesce(x.next_value, w.enqueued)
                    ORDER BY x.ts DESC LIMIT 1) recent ON true
              LEFT JOIN LATERAL (
                   SELECT r.ts, r.value FROM metric_recent r
                    WHERE recent.ts IS NULL AND r.series_id = s.id AND r.ts >= p.until AND r.ts <= w.seen_at
                    ORDER BY r.ts LIMIT 1) oldest ON true
              LEFT JOIN LATERAL (
                   SELECT coalesce(c.hour + u.next_at * interval '1 millisecond', c.next_ts, oldest.ts, w.seen_at) AS ts,
                          u.value > coalesce(u.next_value, c.next_value, oldest.value, w.enqueued)
                          OR coalesce(c.hour + u.next_at * interval '1 millisecond', c.next_ts, oldest.ts, w.seen_at)
                             - (c.hour + u.at * interval '1 millisecond') > interval '15 minutes' AS at_least
                     FROM (SELECT h.* FROM (
                                  SELECT hour, offsets, samples, growth,
                                         samples[cardinality(samples)] AS final,
                                         lag(samples[1]) OVER newest_first AS next_value,
                                         lag(hour + offsets[1] * interval '1 millisecond') OVER newest_first AS next_ts,
                                         lead(samples[cardinality(samples)]) OVER newest_first AS before
                                    FROM metric_chunk
                                   WHERE recent.ts IS NULL AND series_id = s.id AND hour >= ?::timestamptz AND hour < p.until
                                  WINDOW newest_first AS (ORDER BY hour DESC)) h
                            WHERE h.samples[1] <= w.enqueued - w.backlog
                               OR h.final > coalesce(h.next_value, oldest.value, w.enqueued)
                               OR h.growth > h.final - coalesce(h.before, h.samples[1]) + 0.5 + h.growth * 1e-6
                            ORDER BY h.hour DESC LIMIT 1) c
                    CROSS JOIN LATERAL (
                          SELECT v.* FROM (
                                 SELECT at, value, lead(at) OVER (ORDER BY at) AS next_at,
                                        lead(value) OVER (ORDER BY at) AS next_value
                                   FROM unnest(c.offsets, c.samples) AS e(at, value)) v
                           WHERE v.value <= w.enqueued - w.backlog
                              OR v.value > coalesce(v.next_value, c.next_value, oldest.value, w.enqueued)
                           ORDER BY v.at DESC LIMIT 1) u) packed_hour ON true
              LEFT JOIN LATERAL (
                   SELECT hour + offsets[1] * interval '1 millisecond' AS ts FROM metric_chunk
                    WHERE recent.ts IS NULL AND packed_hour.ts IS NULL AND series_id = s.id
                      AND hour >= ?::timestamptz AND hour < p.until
                    ORDER BY hour LIMIT 1) earliest ON true
            """;

    /**
     * Each subscription on each node. After a failover the snapshot still holds the lost node's rows: of two nodes that
     * share a broker's own id, the one read last answers.
     */
    private static final String CELLS = """
            SELECT subscription, destination, node_id, backlog, enqueued, acknowledged, seen_at, partitions
              FROM (SELECT coalesce((q.native_attributes ->> 'rahdar.partitions')::integer, 1) AS partitions,
                           q.subscription, q.destination, q.node_id, q.backlog, q.enqueued, q.acknowledged, q.ts AS seen_at,
                           row_number() OVER (PARTITION BY q.subscription, coalesce(nullif(n.native_node_id, ''), n.id::text)
                                                  ORDER BY q.ts DESC) AS place
                      FROM subscription_snapshot q JOIN broker_node n ON n.id = q.node_id
                     WHERE q.cluster_id = ?) cells
             WHERE place = 1
            """;

    /** How many are searched in one statement, and how long a read goes on with further ones. */
    private static final int AT_ONCE = 500;

    private static final Duration BUDGET = Duration.ofSeconds(1);

    private record Key(String subscription, UUID nodeId) {}

    private record Cell(
            Key key,
            String destination,
            @Nullable Long backlog,
            long enqueued,
            long acknowledged,
            Instant seenAt,
            int partitions) {

        /** Whether much of what waits came in another way than what is counted, so that the count does not know its age. */
        boolean unexplained() {
            return (acknowledged + backlog - enqueued) * 2 > backlog;
        }

        long read() {
            return enqueued - backlog;
        }
    }

    /** What was found for a queue that had been read this far. */
    private record Found(long read, long enqueued, Waiting waiting, long searchedAt) {

        /** While nobody reads it, its oldest message stays the same one, and so does the time it arrived. */
        boolean holdsFor(Cell cell) {
            return cell.read() == read && cell.enqueued() >= enqueued;
        }
    }

    private final JdbcTemplate jdbc;
    private final ScrapeCadence cadence;
    private final SystemExtensions extensions;
    private final Clock clock;

    private final SharedReads<UUID, Map<String, Reading>> shared = new SharedReads<>();
    private final Map<UUID, Map<Key, Found>> known = new ConcurrentHashMap<>();

    /**
     * Every subscription of the cluster's snapshot, by name. Everybody who asks at about the same time, a screen or a
     * rule, gets one answer.
     */
    public Map<String, Reading> of(UUID clusterId) {
        return shared.get(clusterId, () -> read(clusterId));
    }

    @EventListener(condition = "#signal.kind() == 'cluster-deleted'")
    void onClusterDeleted(ReplicaSignal signal) {
        known.remove(UUID.fromString(signal.key()));
    }

    Map<String, Reading> read(UUID clusterId) {
        Instant fresh = clock.instant().minus(cadence.staleAfter());
        List<Cell> cells = jdbc.query(CELLS, OldestWaiting::cell, clusterId);
        Map<Key, Found> found = found(clusterId, cells, fresh);
        Map<String, Reading> out = new HashMap<>();
        for (Cell cell : cells) {
            Reading reading;
            if (cell.backlog() == null || cell.seenAt().isBefore(fresh)) {
                reading = new Reading(cell.destination(), null, false, cell.partitions());
            } else if (cell.backlog() == 0) {
                reading = new Reading(cell.destination(), null, true, cell.partitions());
            } else {
                Found here = found.get(cell.key());
                boolean holds = here != null && here.holdsFor(cell);
                reading = new Reading(cell.destination(), holds ? here.waiting() : null, holds, cell.partitions());
            }
            out.merge(cell.key().subscription(), reading, OldestWaiting::over);
        }
        return Map.copyOf(out);
    }

    /**
     * What is known of the cells that have a backlog, with the ones that moved searched again: those never searched, or
     * searched longest ago, first. What the time does not allow is searched by the next read, and is not known until then.
     */
    private Map<Key, Found> found(UUID clusterId, List<Cell> cells, Instant fresh) {
        boolean partial =
                extensions.forCluster(clusterId, PartialArrivals.class).isPresent();
        Map<Key, Found> before = known.getOrDefault(clusterId, Map.of());
        Map<Key, Found> now = new HashMap<>();
        List<Cell> moved = new ArrayList<>();
        for (Cell cell : cells) {
            if (cell.backlog() == null
                    || cell.backlog() == 0
                    || cell.enqueued() == 0
                    || (partial && cell.unexplained())
                    || cell.seenAt().isBefore(fresh)) {
                continue;
            }
            Found had = before.get(cell.key());
            if (had != null) {
                now.put(cell.key(), had);
            }
            if (had == null || !had.holdsFor(cell)) {
                moved.add(cell);
            }
        }
        moved.sort(Comparator.comparingLong(
                c -> before.containsKey(c.key()) ? before.get(c.key()).searchedAt() : Long.MIN_VALUE));
        long start = System.nanoTime();
        for (int i = 0; i < moved.size() && System.nanoTime() - start < BUDGET.toNanos(); i += AT_ONCE) {
            search(clusterId, moved.subList(i, Math.min(moved.size(), i + AT_ONCE)), now);
        }
        known.put(clusterId, now);
        return now;
    }

    private void search(UUID clusterId, List<Cell> cells, Map<Key, Found> into) {
        Map<Key, Cell> asked = new HashMap<>();
        cells.forEach(c -> asked.put(c.key(), c));
        Timestamp from = Timestamp.from(clock.instant().minus(HORIZON));
        long at = System.nanoTime();
        jdbc.query(
                SEARCH,
                rs -> {
                    Key key = new Key(rs.getString("subscription"), rs.getObject("node_id", UUID.class));
                    Cell cell = asked.get(key);
                    Waiting waiting = new Waiting(rs.getTimestamp("since").toInstant(), rs.getBoolean("at_least"));
                    into.put(key, new Found(cell.read(), cell.enqueued(), waiting, at));
                },
                cells.stream().map(c -> c.key().subscription()).toArray(String[]::new),
                cells.stream().map(c -> c.key().nodeId()).toArray(UUID[]::new),
                cells.stream().map(Cell::backlog).toArray(Long[]::new),
                cells.stream().map(Cell::enqueued).toArray(Long[]::new),
                cells.stream().map(c -> Timestamp.from(c.seenAt())).toArray(Timestamp[]::new),
                clusterId,
                MetricKeys.ENQUEUED.name(),
                from,
                from);
    }

    private static Cell cell(ResultSet rs, int row) throws SQLException {
        long backlog = rs.getLong("backlog");
        boolean unknown = rs.wasNull();
        return new Cell(
                new Key(rs.getString("subscription"), rs.getObject("node_id", UUID.class)),
                rs.getString("destination"),
                unknown ? null : backlog,
                rs.getLong("enqueued"),
                rs.getLong("acknowledged"),
                rs.getTimestamp("seen_at").toInstant(),
                rs.getInt("partitions"));
    }

    /** Two nodes that both hold it: the longer wait, which is only a lower bound while the other is not known. */
    private static Reading over(Reading a, Reading b) {
        Waiting longest = a.waiting() == null
                        || (b.waiting() != null
                                && b.waiting().since().isBefore(a.waiting().since()))
                ? b.waiting()
                : a.waiting();
        return new Reading(a.destination(), longest, a.whole() && b.whole(), Math.max(a.partitions(), b.partitions()));
    }
}
