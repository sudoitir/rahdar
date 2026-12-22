package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Bucketed reads over the stored samples (metrics spec, ADR-0033, ADR-0287). JDBC, no JPA
 * entity — an analytic read of a partitioned, disposable cache, the same shape as
 * {@code subscription_snapshot}'s bulk-upsert path (ADR-0016).
 *
 * <p>A gauge (point-in-time quantity, e.g. {@code messageCount}) is averaged per
 * bucket with its maximum reported as a peak. A counter (broker-lifetime monotonic,
 * e.g. {@code messagesAdded}) is converted to a per-second rate: each sample's increase
 * over the same subject's previous sample on the same node ({@code lag()}), summed into
 * the bucket the sample falls in. Taking the delta from the previous sample, not from
 * the first sample inside the bucket, counts what was added between two buckets too, so
 * a bucket holding a single sample still reads the traffic (issue #73). Computed per
 * subject and node first — one queue's independent counters on several nodes would
 * make a meaningless cluster-wide difference. {@code GREATEST(..., 0)} clamps a
 * broker-restart counter reset to zero rather than a negative spike.
 */
@Repository
@RequiredArgsConstructor
public class MetricSamples {

    private static final String SUBJECT_PATH = "subject_path";

    /** The subject kind of a plugin's own metric (ADR-0113). */
    public static final String PLUGIN_SUBJECT = "rahdar.plugin";

    private static final String NODE_ID = "node_id";
    private static final String CLUSTER_ID = "cluster_id";
    private static final String BUCKET = "bucket";
    private static final String METRIC = "metric";

    public record Bucket(Instant ts, double value, Double peak) {}

    /** One cluster's bucket of a read over several clusters; the value is a rate or a gauge total by the read's kind. */
    public record ClusterBucket(UUID clusterId, String metric, Instant ts, double value) {}

    /** One node's bucket of a per-node series (ADR-0110). */
    public record NodeBucket(UUID nodeId, Instant ts, double value, Double peak) {}

    /**
     * Every sample with what it measures, wherever it is held: the hours not packed yet, the packed ones, and what a
     * release before ADR-0287 stored. The conditions of the query around it reach each part, but not through the
     * hour of a packed row, so the start of the window is named here as well.
     */
    private static final String SAMPLES = """
                (
                    SELECT ts, value, subject_kind, subject_path, metric, cluster_id, node_id FROM metric_sample
                    UNION ALL
                    SELECT r.ts, r.value, s.subject_kind, s.subject_path, s.metric, s.cluster_id, s.node_id
                      FROM metric_series s JOIN metric_recent r ON r.series_id = s.id
                     WHERE r.ts >= (SELECT packed_until FROM metric_packing)
                    UNION ALL
                    SELECT c.hour + u.at * interval '1 millisecond', u.value,
                           s.subject_kind, s.subject_path, s.metric, s.cluster_id, s.node_id
                      FROM metric_series s JOIN metric_chunk c ON c.series_id = s.id,
                           unnest(c.offsets, c.samples) AS u(at, value)
                     WHERE c.hour > CAST(:from AS timestamptz) - interval '1 hour' AND c.hour < CAST(:to AS timestamptz)
                ) samples
            """;

    /** {@link #SAMPLES} for a read that begins at {@code :lookbackFrom}. */
    private static final String SAMPLES_LOOKING_BACK = """
                (
                    SELECT ts, value, subject_kind, subject_path, metric, cluster_id, node_id FROM metric_sample
                    UNION ALL
                    SELECT r.ts, r.value, s.subject_kind, s.subject_path, s.metric, s.cluster_id, s.node_id
                      FROM metric_series s JOIN metric_recent r ON r.series_id = s.id
                     WHERE r.ts >= (SELECT packed_until FROM metric_packing)
                    UNION ALL
                    SELECT c.hour + u.at * interval '1 millisecond', u.value,
                           s.subject_kind, s.subject_path, s.metric, s.cluster_id, s.node_id
                      FROM metric_series s JOIN metric_chunk c ON c.series_id = s.id,
                           unnest(c.offsets, c.samples) AS u(at, value)
                     WHERE c.hour > CAST(:lookbackFrom AS timestamptz) - interval '1 hour' AND c.hour < CAST(:to AS timestamptz)
                ) samples
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final SettingsService settings;
    private final ClusterKinds kinds;

    /**
     * A subject's counter rate between its oldest and newest sample in a window.
     *
     * @param asOf the newest sample's time, so a reader can state the rate's age
     * @param span the time between the two samples the rate spans — a slow-tier queue's
     *     rate is an average over minutes, and a reader must be able to say so
     */
    public record SubjectRate(double rate, Instant asOf, Duration span) {

        /**
         * Several nodes' rates as one: summed, as of the newest, spanning the longest — the same
         * aggregate {@link #latestRateWithTimeBySubject} computes in SQL.
         */
        public static SubjectRate sum(Collection<SubjectRate> perNode) {
            double rate = 0;
            Instant asOf = Instant.EPOCH;
            Duration span = Duration.ZERO;
            for (SubjectRate r : perNode) {
                rate += r.rate();
                if (r.asOf().isAfter(asOf)) {
                    asOf = r.asOf();
                }
                if (r.span().compareTo(span) > 0) {
                    span = r.span();
                }
            }
            return new SubjectRate(rate, asOf, span);
        }
    }

    /**
     * The last two samples of one series.
     *
     * @param olderAt null when the series has only one, and {@code newerAt} too when it has none
     * @param usualGap the longest time between two samples up to the older one; null when there is none before it
     */
    record SamplePair(UUID nodeId, Instant newerAt, double newer, Instant olderAt, double older, Duration usualGap) {}

    private record Series(String subscription, UUID nodeId) {}

    private record Sample(Instant at, double value) {}

    /**
     * Two samples closer than this are not a rate: each replica stores a series on its own clock, so two can land
     * moments apart.
     */
    private static final Duration MIN_GAP = Duration.ofSeconds(10);

    /** Enough for three samples when two replicas have stored each of them. */
    private static final int LAST_SAMPLES = 5;

    /**
     * The last samples since {@code from} of every subscription in the cluster's snapshot on every node, as pairs. One
     * index probe for each, so the cost does not grow with the window. A subscription without a sample has an entry
     * with no time at all.
     */
    Map<String, List<SamplePair>> lastPairs(UUID clusterId, String metric, Instant from, Instant now) {
        String sql = """
                SELECT s.subscription, s.node_id, last.ts, last.value
                  FROM subscription_snapshot s
                  LEFT JOIN metric_series e
                         ON e.cluster_id = :clusterId AND e.subject_kind = 'QUEUE' AND e.metric = :metric
                        AND e.subject_path = s.subscription AND e.node_id = s.node_id
                  LEFT JOIN LATERAL (
                       SELECT ts, value FROM (
                         (SELECT r.ts, r.value FROM metric_recent r
                           WHERE r.series_id = e.id AND r.ts >= :from AND r.ts < :to
                             AND r.ts >= (SELECT packed_until FROM metric_packing)
                           ORDER BY r.ts DESC LIMIT %1$d)
                         UNION ALL
                         (SELECT c.hour + u.at * interval '1 millisecond', u.value
                            FROM metric_chunk c, unnest(c.offsets, c.samples) AS u(at, value)
                           WHERE c.series_id = e.id AND c.hour < :to
                             AND c.hour > CAST(:from AS timestamptz) - interval '1 hour'
                             AND c.hour + u.at * interval '1 millisecond' >= :from
                             AND c.hour + u.at * interval '1 millisecond' < :to)
                         UNION ALL
                         (SELECT m.ts, m.value FROM metric_sample m
                           WHERE m.cluster_id = :clusterId AND m.subject_kind = 'QUEUE'
                             AND m.subject_path = s.subscription AND m.metric = :metric AND m.node_id = s.node_id
                             AND m.ts >= :from AND m.ts < :to
                           ORDER BY m.ts DESC LIMIT %1$d)) found
                        ORDER BY ts DESC LIMIT %1$d) last ON true
                 WHERE s.cluster_id = :clusterId
                """.formatted(LAST_SAMPLES);
        // The database stamps samples with its own clock, which may run ahead of this one.
        MapSqlParameterSource p = windowParams(clusterId, metric, from, now.plus(Duration.ofMinutes(5)));
        Map<Series, List<Sample>> series = new HashMap<>();
        jdbc.query(sql, p, rs -> {
            List<Sample> samples = series.computeIfAbsent(
                    new Series(rs.getString("subscription"), rs.getObject(NODE_ID, UUID.class)),
                    k -> new ArrayList<>(LAST_SAMPLES));
            Timestamp at = rs.getTimestamp("ts");
            if (at != null) {
                samples.add(new Sample(at.toInstant(), rs.getDouble("value")));
            }
        });
        Map<String, List<SamplePair>> out = new HashMap<>();
        series.forEach((key, samples) ->
                out.computeIfAbsent(key.subscription(), k -> new ArrayList<>()).add(pair(key.nodeId(), samples)));
        return out;
    }

    private static SamplePair pair(UUID nodeId, List<Sample> samples) {
        samples.sort(Comparator.comparing(Sample::at).reversed());
        Sample newer = samples.isEmpty() ? null : samples.getFirst();
        Sample older = before(newer, samples);
        return new SamplePair(
                nodeId,
                newer == null ? null : newer.at(),
                newer == null ? 0 : newer.value(),
                older == null ? null : older.at(),
                older == null ? 0 : older.value(),
                longestGap(older, samples));
    }

    /** The longest, not the last: a sweep may store a sample moments after the regular one. */
    private static Duration longestGap(Sample upTo, List<Sample> newestFirst) {
        Duration longest = null;
        for (Sample later = upTo, earlier = before(upTo, newestFirst);
                earlier != null;
                later = earlier, earlier = before(earlier, newestFirst)) {
            Duration gap = Duration.between(earlier.at(), later.at());
            longest = longest == null || gap.compareTo(longest) > 0 ? gap : longest;
        }
        return longest;
    }

    /** The newest sample at least {@link #MIN_GAP} before {@code sample}; null when there is none. */
    private static Sample before(Sample sample, List<Sample> newestFirst) {
        if (sample == null) {
            return null;
        }
        Instant latest = sample.at().minus(MIN_GAP);
        return newestFirst.stream()
                .filter(s -> !s.at().isAfter(latest))
                .findFirst()
                .orElse(null);
    }

    /**
     * Each sample with how far its counter moved since the one before it on the same node. A counter that went
     * backwards (the broker restarted) moved by nothing, as in {@link #rateSeries}.
     */
    private static final String MOVED = """
            SELECT subject_path, node_id, ts,
                   GREATEST(value - lag(value) OVER (PARTITION BY subject_path, node_id ORDER BY ts), 0) AS moved
              FROM """ + SAMPLES + """
             WHERE cluster_id = :clusterId AND subject_kind = 'QUEUE' AND metric = :metric
               AND ts >= :from AND ts < :to""";

    /**
     * Each subject's average rate over a window, computed per node and summed, divided by the
     * time each node's samples actually span rather than by the window, and carrying the
     * longest span and the newest sample's time. A subject with no node sampled twice in
     * the window is omitted, never zero.
     */
    public Map<String, SubjectRate> latestRateWithTimeBySubject(
            UUID clusterId, String metric, Instant from, Instant to) {
        // Per node first: each node's counter is its own lifetime count, so max - min across
        // nodes would subtract one broker's counter from another's.
        String sql = """
                SELECT subject_path,
                       sum(delta / span_seconds) AS rate,
                       max(as_of) AS as_of,
                       max(span_seconds) AS span_seconds
                  FROM (SELECT subject_path,
                               sum(moved)::double precision AS delta,
                               max(ts) AS as_of,
                               EXTRACT(EPOCH FROM max(ts) - min(ts))::double precision AS span_seconds
                          FROM (%s) samples
                         GROUP BY subject_path, node_id
                        HAVING count(*) >= 2 AND max(ts) > min(ts)) per_node
                 GROUP BY subject_path
                """.formatted(MOVED);
        MapSqlParameterSource p = windowParams(clusterId, metric, from, to);
        Map<String, SubjectRate> out = new HashMap<>();
        jdbc.query(sql, p, rs -> {
            double spanSeconds = rs.getDouble("span_seconds");
            out.put(
                    rs.getString(SUBJECT_PATH),
                    new SubjectRate(
                            rs.getDouble("rate"),
                            rs.getTimestamp("as_of").toInstant(),
                            Duration.ofMillis(Math.round(spanSeconds * 1000))));
        });
        return out;
    }

    /**
     * {@link #latestRateWithTimeBySubject} without the sum across nodes: each subject's rate on each
     * node that sampled it twice in the window (ADR-0110). The per-node rates of a subject add up to
     * its {@link #latestRateWithTimeBySubject} rate exactly; see {@link SubjectRate#sum}.
     *
     * @return subject name → node id → rate on that node
     */
    public Map<String, Map<UUID, SubjectRate>> latestRateWithTimeBySubjectAndNode(
            UUID clusterId, String metric, Instant from, Instant to) {
        String sql = """
                SELECT subject_path, node_id,
                       sum(moved)::double precision AS delta,
                       max(ts) AS as_of,
                       EXTRACT(EPOCH FROM max(ts) - min(ts))::double precision AS span_seconds
                  FROM (%s) samples
                 GROUP BY subject_path, node_id
                HAVING count(*) >= 2 AND max(ts) > min(ts)
                """.formatted(MOVED);
        MapSqlParameterSource p = windowParams(clusterId, metric, from, to);
        Map<String, Map<UUID, SubjectRate>> out = new HashMap<>();
        jdbc.query(sql, p, rs -> {
            double spanSeconds = rs.getDouble("span_seconds");
            out.computeIfAbsent(rs.getString(SUBJECT_PATH), k -> new HashMap<>())
                    .put(
                            rs.getObject(NODE_ID, UUID.class),
                            new SubjectRate(
                                    rs.getDouble("delta") / spanSeconds,
                                    rs.getTimestamp("as_of").toInstant(),
                                    Duration.ofMillis(Math.round(spanSeconds * 1000))));
        });
        return out;
    }

    /** A sample that differs from the one before it on its node, or is the first or the last one there. */
    record Move(String subject, UUID nodeId, String metric, Instant at, double value) {}

    /**
     * The samples of a few queues in which something changed, with the first and the last of each series, in the order
     * they were taken. A queue at rest costs two rows, however long the window.
     */
    List<Move> moves(
            UUID clusterId, Collection<String> metrics, Collection<String> subjects, Instant from, Instant now) {
        String sql = """
                SELECT subject_path, node_id, metric, ts, value
                  FROM (SELECT subject_path, node_id, metric, ts, value,
                               lag(value) OVER series AS before, lead(ts) OVER series AS next_ts
                          FROM """ + SAMPLES + """
                         WHERE cluster_id = :clusterId AND subject_kind = 'QUEUE' AND metric IN (:metrics)
                           AND subject_path IN (:subjects)
                           AND ts >= :from AND ts < :to
                        WINDOW series AS (PARTITION BY subject_path, node_id, metric ORDER BY ts)) moved
                 WHERE before IS NULL OR next_ts IS NULL OR before <> value
                 ORDER BY ts
                """;
        // The database stamps samples with its own clock, which may run ahead of this one.
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("clusterId", clusterId)
                .addValue("metrics", metrics)
                .addValue("subjects", subjects)
                .addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(now.plus(Duration.ofMinutes(5))));
        return jdbc.query(
                sql,
                p,
                (rs, i) -> new Move(
                        rs.getString(SUBJECT_PATH),
                        rs.getObject(NODE_ID, UUID.class),
                        rs.getString(METRIC),
                        rs.getTimestamp("ts").toInstant(),
                        rs.getDouble("value")));
    }

    /**
     * When each node of the cluster was first sampled in the window. A few index probes for each series, so the cost
     * does not grow with the window. What a release before ADR-0287 stored is found through the snapshot, which keeps
     * the rows of a node that stopped answering.
     */
    Map<UUID, Instant> firstSampled(UUID clusterId, String metric, Instant from, Instant now) {
        String sql = """
                SELECT node_id, min(ts) AS ts FROM (
                    SELECT s.node_id, m.ts
                      FROM subscription_snapshot s CROSS JOIN LATERAL (
                           SELECT ts FROM metric_sample
                            WHERE cluster_id = :clusterId AND subject_kind = 'QUEUE' AND metric = :metric
                              AND subject_path = s.subscription AND node_id = s.node_id
                              AND ts >= :from AND ts < :to
                            ORDER BY ts LIMIT 1) m
                     WHERE s.cluster_id = :clusterId
                    UNION ALL
                    SELECT s.node_id, r.ts
                      FROM metric_series s CROSS JOIN LATERAL (
                           SELECT ts FROM metric_recent
                            WHERE series_id = s.id AND ts >= :from AND ts < :to
                              AND ts >= (SELECT packed_until FROM metric_packing)
                            ORDER BY ts LIMIT 1) r
                     WHERE s.cluster_id = :clusterId AND s.subject_kind = 'QUEUE' AND s.metric = :metric
                    UNION ALL
                    SELECT s.node_id, c.hour + u.at * interval '1 millisecond'
                      FROM metric_series s CROSS JOIN LATERAL (
                           SELECT hour, offsets FROM metric_chunk
                            WHERE series_id = s.id AND hour < :to
                              AND hour > CAST(:from AS timestamptz) - interval '1 hour'
                            ORDER BY hour LIMIT 2) c
                           CROSS JOIN LATERAL unnest(c.offsets) AS u(at)
                     WHERE s.cluster_id = :clusterId AND s.subject_kind = 'QUEUE' AND s.metric = :metric
                       AND c.hour + u.at * interval '1 millisecond' >= :from
                       AND c.hour + u.at * interval '1 millisecond' < :to) found
                 WHERE node_id IS NOT NULL
                 GROUP BY node_id
                """;
        Map<UUID, Instant> out = new HashMap<>();
        jdbc.query(sql, windowParams(clusterId, metric, from, now), rs -> {
            out.put(rs.getObject(NODE_ID, UUID.class), rs.getTimestamp("ts").toInstant());
        });
        return out;
    }

    /** Which of these queues ever had more than zero of a gauge, as far back as samples are kept. */
    public Set<String> everAboveZero(UUID clusterId, String metric, Collection<String> subjects) {
        String sql = """
                SELECT subject_path FROM metric_sample
                 WHERE cluster_id = :clusterId AND subject_kind = 'QUEUE' AND metric = :metric
                   AND subject_path IN (:subjects) AND value > 0
                UNION
                SELECT s.subject_path FROM metric_series s
                 WHERE s.cluster_id = :clusterId AND s.subject_kind = 'QUEUE' AND s.metric = :metric
                   AND s.subject_path IN (:subjects)
                   AND (EXISTS (SELECT 1 FROM metric_recent r WHERE r.series_id = s.id AND r.value > 0)
                        OR EXISTS (SELECT 1 FROM metric_chunk c WHERE c.series_id = s.id AND c.peak > 0))
                """;
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("clusterId", clusterId)
                .addValue(METRIC, metric)
                .addValue("subjects", subjects);
        return new HashSet<>(jdbc.queryForList(sql, p, String.class));
    }

    /**
     * The per-second slope of a gauge per subject over a window, by least-squares
     * regression (ADR-0089). Answers "is this climbing, and how fast" where
     * {@link #latestRateWithTimeBySubject} answers "how fast is it moving through".
     *
     * <p>Comparing the first and last sample cannot tell a queue oscillating around a
     * mean from one climbing steadily; a regression over every sample in the window can.
     * Postgres' {@code regr_slope} does it in the database, so no rows cross into the
     * JVM and there is no hand-rolled regression to test.
     *
     * <p>Computed per node and summed, like every other read here: the same queue on two
     * nodes is two independent series, and a cluster-wide regression over both would
     * interleave them into a meaningless line. A subject with fewer than two samples, or
     * with every sample at one instant (a zero-variance x, where {@code regr_slope} is
     * undefined and returns NULL), is omitted rather than reported as flat — "not
     * measurable" and "not moving" are different facts.
     *
     * @return subject name → change in the gauge per second; positive is growing
     */
    public Map<String, Double> depthSlopeBySubject(UUID clusterId, String metric, Instant from, Instant to) {
        String sql = """
                SELECT subject_path, sum(slope) AS slope
                  FROM (SELECT subject_path,
                               regr_slope(value, EXTRACT(EPOCH FROM ts)) AS slope
                          FROM """ + SAMPLES + """
                         WHERE cluster_id = :clusterId AND subject_kind = 'QUEUE' AND metric = :metric
                           AND ts >= :from AND ts < :to
                         GROUP BY subject_path, node_id
                        HAVING count(*) >= 2 AND max(ts) > min(ts)) per_node
                 WHERE slope IS NOT NULL
                 GROUP BY subject_path
                """;
        MapSqlParameterSource p = windowParams(clusterId, metric, from, to);
        Map<String, Double> out = new HashMap<>();
        jdbc.query(sql, p, rs -> {
            out.put(rs.getString(SUBJECT_PATH), rs.getDouble("slope"));
        });
        return out;
    }

    /**
     * A queue gauge's buckets: one queue's average and peak when {@code subjectName} is given, and
     * the cluster's total when it is not ({@link #clusterGaugeTotal}).
     */
    public List<Bucket> gaugeSeries(
            UUID clusterId, String metric, String subjectName, Instant from, Instant to, Duration step) {
        return subjectName == null
                ? clusterGaugeTotal(clusterId, metric, from, to, step)
                : gaugeSeries("QUEUE", clusterId, metric, subjectName, from, to, step);
    }

    /**
     * A cluster's gauge total at each bucket's end: the sum, over every queue on every node, of
     * that queue's last sample at or before the end, while that sample is still within the queue's
     * own sampling interval (ADR-0127, issue #72). Averaging every sample in a bucket, as before,
     * read 10,000 messages over 50 queues as about 200, and a queue on the slow sweep, absent from
     * most fine buckets, dropped out of them entirely.
     *
     * <p>Each sample holds from its own time until the queue's next sample, and for at most one and
     * a half of the gap since the previous one, so a deleted queue stops counting. A sample with no
     * previous one uses two slow-tier intervals. There is no peak: the total's maximum inside a
     * bucket is not a sum of the queues' maxima. A bucket with no sample at all is left out.
     */
    public List<Bucket> clusterGaugeTotal(UUID clusterId, String metric, Instant from, Instant to, Duration step) {
        return gaugeTotalByCluster(List.of(clusterId), metric, from, to, step).stream()
                .map(b -> new Bucket(b.ts(), b.value(), null))
                .toList();
    }

    /**
     * {@link #clusterGaugeTotal} for several clusters in one statement, each cluster's total kept apart. The same
     * rule per cluster: the queues' last still-fresh samples, summed at each bucket's end. An empty list reads
     * nothing and asks the database nothing.
     */
    public List<ClusterBucket> gaugeTotalByCluster(
            Collection<UUID> clusterIds, String metric, Instant from, Instant to, Duration step) {
        return gaugeTotalByCluster(clusterIds, metric, from, to, step, null);
    }

    /** As {@link #gaugeTotalByCluster(Collection, String, Instant, Instant, Duration)}; the statement gives up after {@code timeout}. */
    public List<ClusterBucket> gaugeTotalByCluster(
            Collection<UUID> clusterIds, String metric, Instant from, Instant to, Duration step, Duration timeout) {
        return byCluster(clusterIds, metric, from, to, step, timeout, true);
    }

    /** {@link #gaugeTotalByCluster} worked out from every queue's own samples. */
    List<ClusterBucket> addedUpGauge(
            Collection<UUID> clusterIds,
            Collection<String> metrics,
            Instant from,
            Instant to,
            Duration step,
            Duration timeout) {
        String sql = """
                WITH samples AS (
                  SELECT cluster_id, metric, ts, value,
                         lead(ts) OVER w AS next_ts,
                         ts - lag(ts) OVER w AS gap
                    FROM """ + SAMPLES_LOOKING_BACK + """
                   WHERE cluster_id IN (:clusterIds) AND subject_kind = 'QUEUE' AND metric IN (:metrics)
                     AND ts >= :lookbackFrom AND ts < :to
                  WINDOW w AS (PARTITION BY cluster_id, metric, subject_path, node_id ORDER BY ts)
                ), spans AS (
                  -- The bucket ends at which this sample is the queue's latest, still-fresh value.
                  SELECT cluster_id, metric, value,
                         date_bin(make_interval(secs => :stepSeconds), ts, TIMESTAMPTZ '2000-01-01 00:00+00')
                             + make_interval(secs => :stepSeconds) AS first_end,
                         LEAST(COALESCE(next_ts, 'infinity'),
                               ts + COALESCE(gap, make_interval(secs => :fallbackSeconds)) * 1.5,
                               CAST(:to AS timestamptz) + make_interval(secs => :stepSeconds)) AS last_end
                    FROM samples
                )
                SELECT cluster_id, metric, bucket_end - make_interval(secs => :stepSeconds) AS bucket, sum(value) AS v
                  FROM spans, generate_series(first_end, last_end, make_interval(secs => :stepSeconds)) AS bucket_end
                 WHERE bucket_end - make_interval(secs => :stepSeconds)
                           >= date_bin(make_interval(secs => :stepSeconds), CAST(:from AS timestamptz), TIMESTAMPTZ '2000-01-01 00:00+00')
                   AND bucket_end - make_interval(secs => :stepSeconds) < :to
                 GROUP BY cluster_id, metric, bucket_end ORDER BY cluster_id, metric, bucket_end
                """;
        MapSqlParameterSource p = clusterParams(clusterIds, null, from, to, step)
                .addValue("metrics", metrics)
                .addValue("fallbackSeconds", (double) lookback().toSeconds());
        return template(timeout)
                .query(
                        sql,
                        p,
                        (rs, i) -> new ClusterBucket(
                                rs.getObject(CLUSTER_ID, UUID.class),
                                rs.getString(METRIC),
                                rs.getTimestamp(BUCKET).toInstant(),
                                rs.getDouble("v")));
    }

    /**
     * Counter rates for several clusters and metrics in one statement: the same per-subject, per-node deltas as
     * {@link #rateSeries}, summed into each cluster's and metric's bucket, so a cluster's value equals its own
     * {@link #rateSeries} total. An empty list reads nothing and asks the database nothing.
     */
    public List<ClusterBucket> rateSeriesByCluster(
            Collection<UUID> clusterIds, Collection<String> metrics, Instant from, Instant to, Duration step) {
        return rateSeriesByCluster(clusterIds, metrics, from, to, step, null);
    }

    /** As {@link #rateSeriesByCluster(Collection, Collection, Instant, Instant, Duration)}; the statement gives up after {@code timeout}. */
    public List<ClusterBucket> rateSeriesByCluster(
            Collection<UUID> clusterIds,
            Collection<String> metrics,
            Instant from,
            Instant to,
            Duration step,
            Duration timeout) {
        return metrics.stream()
                .sorted()
                .flatMap(metric -> byCluster(clusterIds, metric, from, to, step, timeout, false).stream())
                .toList();
    }

    /** {@link #rateSeriesByCluster} worked out from every queue's own samples. */
    List<ClusterBucket> addedUpRate(
            Collection<UUID> clusterIds,
            Collection<String> metrics,
            Instant from,
            Instant to,
            Duration step,
            Duration timeout) {
        String sql = """
                WITH deltas AS (
                        SELECT cluster_id, metric, bucket, subject_path, node_id, GREATEST(value - previous, 0) AS delta
                          FROM (SELECT cluster_id, metric, ts, value, subject_path, node_id,
                                       date_bin(make_interval(secs => :stepSeconds), ts, TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket,
                                       lag(value) OVER (PARTITION BY cluster_id, metric, subject_path, node_id ORDER BY ts) AS previous
                                  FROM """ + SAMPLES_LOOKING_BACK + """
                                 WHERE cluster_id IN (:clusterIds) AND subject_kind = 'QUEUE' AND metric IN (:metrics)
                                   AND ts >= :lookbackFrom AND ts < :to) samples
                         -- Tested before the clamp: GREATEST skips NULLs, so it would read "no predecessor" as 0.
                         WHERE ts >= :from AND previous IS NOT NULL
                ), moved AS (
                        SELECT cluster_id, metric, bucket, subject_path, node_id, sum(delta) AS delta
                          FROM deltas GROUP BY cluster_id, metric, bucket, subject_path, node_id
                )
                SELECT cluster_id, metric, bucket, sum(delta) / :stepSeconds AS v
                  FROM (SELECT cluster_id, metric, bucket, delta FROM moved
                         WHERE NOT (metric = :arrivals AND cluster_id IN (:logs))
                        UNION ALL
                        -- Every group on a topic counts the same arrivals, so a topic's are counted once.
                        SELECT cluster_id, metric, bucket, max(delta) FROM moved
                         WHERE metric = :arrivals AND cluster_id IN (:logs)
                         GROUP BY cluster_id, metric, bucket, node_id, split_part(subject_path, '/', 2)) counted
                 GROUP BY cluster_id, metric, bucket ORDER BY cluster_id, metric, bucket
                """;
        List<UUID> logs = clusterIds.stream().filter(kinds::sharesLogs).toList();
        MapSqlParameterSource p = clusterParams(clusterIds, null, from, to, step)
                .addValue("metrics", metrics)
                .addValue("arrivals", MetricKeys.ENQUEUED.name())
                // An empty list is not valid SQL; no cluster has this id.
                .addValue("logs", logs.isEmpty() ? List.of(new UUID(0, 0)) : logs);
        return template(timeout)
                .query(
                        sql,
                        p,
                        (rs, i) -> new ClusterBucket(
                                rs.getObject(CLUSTER_ID, UUID.class),
                                rs.getString(METRIC),
                                rs.getTimestamp(BUCKET).toInstant(),
                                rs.getDouble("v")));
    }

    /** The subject kind of a cluster's own series: a total for each minute, written by {@link MetricTotals}. */
    static final String TOTAL = "CLUSTER";

    private static final String TOTALS = """
            SELECT cluster_id, date_bin(make_interval(secs => :stepSeconds), ts, TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket,
                   min(ts) AS first, max(ts) AS last, sum(value) AS added,
                   (array_agg(value ORDER BY ts DESC))[1] AS at_end,
                   array_agg(before ORDER BY ts) FILTER (WHERE ts - before > interval '90 seconds') AS gap_after,
                   array_agg(ts ORDER BY ts) FILTER (WHERE ts - before > interval '90 seconds') AS gap_until
              FROM (SELECT cluster_id, ts, value, lag(ts) OVER (PARTITION BY cluster_id ORDER BY ts) AS before
                      FROM """ + SAMPLES + """
                     WHERE cluster_id IN (:clusterIds) AND subject_kind = 'CLUSTER' AND metric = :metric
                       AND ts >= :from AND ts < :to) totals
             GROUP BY cluster_id, bucket ORDER BY cluster_id, bucket
            """;

    /** Minutes without a total: what is in them is added up from the queues. */
    private record Gap(Instant from, Instant until) {}

    /** One cluster's buckets as they are put together, and the gaps still to be filled. */
    private static final class Assembly {
        private final NavigableMap<Instant, Double> buckets = new TreeMap<>();
        private final List<Gap> gaps = new ArrayList<>();
        private Instant until;

        void gap(Instant from, Instant until) {
            if (from.isBefore(until)) {
                gaps.add(new Gap(from, until));
            }
        }
    }

    /**
     * A cluster's buckets from its totals of each minute, which cost the same however many queues it has. Minutes
     * without a total are added up from the queues here: the newest ones, those before an earlier release was replaced,
     * and any in between. A minute in which nothing was sampled costs nothing to add up.
     */
    private List<ClusterBucket> byCluster(
            Collection<UUID> clusterIds,
            String metric,
            Instant from,
            Instant to,
            Duration step,
            Duration timeout,
            boolean gauge) {
        if (clusterIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, Assembly> clusters = new TreeMap<>();
        clusterIds.forEach(id -> clusters.put(id, new Assembly()));
        template(timeout).query(TOTALS, clusterParams(clusterIds, metric, from, to, step), rs -> {
            Assembly cluster = clusters.get(rs.getObject(CLUSTER_ID, UUID.class));
            Instant first = rs.getTimestamp("first").toInstant();
            if (cluster.until == null && first.isAfter(from.plus(MetricTotals.EVERY))) {
                cluster.gap(from, first);
            }
            if (rs.getArray("gap_after") != null) {
                Timestamp[] after = (Timestamp[]) rs.getArray("gap_after").getArray();
                Timestamp[] until = (Timestamp[]) rs.getArray("gap_until").getArray();
                for (int i = 0; i < after.length; i++) {
                    cluster.gap(after[i].toInstant().plus(MetricTotals.EVERY), until[i].toInstant());
                }
            }
            cluster.until = rs.getTimestamp("last").toInstant().plus(MetricTotals.EVERY);
            cluster.buckets.put(
                    rs.getTimestamp(BUCKET).toInstant(),
                    gauge ? rs.getDouble("at_end") : rs.getDouble("added") / step.toSeconds());
        });
        Map<Gap, List<UUID>> gaps = new HashMap<>();
        clusters.forEach((id, cluster) -> {
            cluster.gap(cluster.until == null ? from : cluster.until, to);
            cluster.gaps.forEach(
                    gap -> gaps.computeIfAbsent(gap, k -> new ArrayList<>()).add(id));
        });
        gaps.forEach((gap, ids) -> {
            List<ClusterBucket> added = gauge
                    ? addedUpGauge(ids, List.of(metric), gap.from(), gap.until(), step, timeout)
                    : addedUpRate(ids, List.of(metric), gap.from(), gap.until(), step, timeout);
            for (ClusterBucket b : added) {
                NavigableMap<Instant, Double> buckets = clusters.get(b.clusterId()).buckets;
                if (!gauge) {
                    buckets.merge(b.ts(), b.value(), Double::sum);
                } else if (b.ts().plus(step).isAfter(gap.until())) {
                    // The bucket ends after the gap, so its own total is the better one: here only part is still fresh.
                    buckets.putIfAbsent(b.ts(), b.value());
                } else {
                    buckets.put(b.ts(), b.value());
                }
            }
        });
        List<ClusterBucket> out = new ArrayList<>();
        clusters.forEach(
                (id, cluster) -> cluster.buckets.forEach((ts, v) -> out.add(new ClusterBucket(id, metric, ts, v))));
        return out;
    }

    /** The template, or one over the same pool whose statements give up after {@code timeout}. */
    private NamedParameterJdbcTemplate template(Duration timeout) {
        if (timeout == null) {
            return jdbc;
        }
        JdbcTemplate bounded = new JdbcTemplate(jdbc.getJdbcTemplate().getDataSource());
        bounded.setQueryTimeout((int) Math.max(1, timeout.toSeconds()));
        return new NamedParameterJdbcTemplate(bounded);
    }

    private MapSqlParameterSource clusterParams(
            Collection<UUID> clusterIds, String metric, Instant from, Instant to, Duration step) {
        // pgjdbc cannot infer a SQL type for a bare Instant; see windowParams.
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("clusterIds", clusterIds)
                .addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(to))
                .addValue("lookbackFrom", Timestamp.from(from.minus(lookback())))
                .addValue("stepSeconds", (double) step.toSeconds());
        return metric == null ? p : p.addValue(METRIC, metric);
    }

    /** A plugin metric's gauge buckets for one subject (ADR-0113). */
    public List<Bucket> pluginSeries(
            UUID clusterId, String metric, String subjectName, Instant from, Instant to, Duration step) {
        return gaugeSeries(PLUGIN_SUBJECT, clusterId, metric, subjectName, from, to, step);
    }

    private List<Bucket> gaugeSeries(
            String subjectType,
            UUID clusterId,
            String metric,
            String subjectName,
            Instant from,
            Instant to,
            Duration step) {
        String sql = """
                SELECT date_bin(make_interval(secs => :stepSeconds), ts, TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket,
                       avg(value) AS v, max(value) AS peak
                  FROM """ + SAMPLES + """
                 WHERE cluster_id = :clusterId AND subject_kind = :subjectType AND metric = :metric
                   AND (:subjectName::text IS NULL OR subject_path = :subjectName)
                   AND ts >= :from AND ts < :to
                 GROUP BY bucket ORDER BY bucket
                """;
        return jdbc.query(
                sql,
                params(clusterId, metric, subjectName, from, to, step).addValue("subjectType", subjectType),
                (rs, i) -> new Bucket(
                        rs.getTimestamp(BUCKET).toInstant(), rs.getDouble("v"), (Double) rs.getObject("peak")));
    }

    public List<Bucket> rateSeries(
            UUID clusterId, String metric, String subjectName, Instant from, Instant to, Duration step) {
        if (subjectName == null) {
            return byCluster(List.of(clusterId), metric, from, to, step, null, false).stream()
                    .map(b -> new Bucket(b.ts(), b.value(), null))
                    .toList();
        }
        String sql = """
                SELECT bucket, sum(delta) / :stepSeconds AS v
                  FROM (%s) deltas
                 GROUP BY bucket ORDER BY bucket
                """.formatted(DELTAS);
        return jdbc.query(
                sql,
                rateParams(clusterId, metric, subjectName, from, to, step),
                (rs, i) -> new Bucket(rs.getTimestamp(BUCKET).toInstant(), rs.getDouble("v"), null));
    }

    /**
     * Each counter sample's increase over its subject's previous sample on the same node, with the
     * bucket it falls in. The previous sample may predate {@code :from}, so rows are read from
     * {@code :lookbackFrom}; a sample with no predecessor there has no delta and counts nothing.
     */
    private static final String DELTAS = """
            SELECT node_id, bucket, GREATEST(value - previous, 0) AS delta
              FROM (SELECT node_id, ts, value,
                           date_bin(make_interval(secs => :stepSeconds), ts, TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket,
                           lag(value) OVER (PARTITION BY subject_path, node_id ORDER BY ts) AS previous
                      FROM """ + SAMPLES_LOOKING_BACK + """
                     WHERE cluster_id = :clusterId AND subject_kind = 'QUEUE' AND metric = :metric
                       AND (:subjectName::text IS NULL OR subject_path = :subjectName)
                       AND ts >= :lookbackFrom AND ts < :to) samples
             -- Tested before the clamp: GREATEST skips NULLs, so it would read "no predecessor" as 0.
             WHERE ts >= :from AND previous IS NOT NULL
            """;

    /**
     * {@link #params} plus how far before {@code from} a counter's previous sample is looked for:
     * two slow-tier intervals, so a queue on the slowest sweep still finds its last sample after
     * one missed scrape.
     */
    private MapSqlParameterSource rateParams(
            UUID clusterId, String metric, String subjectName, Instant from, Instant to, Duration step) {
        return params(clusterId, metric, subjectName, from, to, step)
                .addValue("lookbackFrom", Timestamp.from(from.minus(lookback())));
    }

    private Duration lookback() {
        return settings.duration(ScrapeSettings.TIER_C).multipliedBy(2);
    }

    /**
     * {@link #gaugeSeries} for one subject, kept apart per node (ADR-0110): the average in each
     * bucket on each node, and its peak. The same rows and index as the total; only the grouping
     * differs.
     */
    public List<NodeBucket> gaugeSeriesByNode(
            UUID clusterId, String metric, String subjectName, Instant from, Instant to, Duration step) {
        String sql = """
                SELECT node_id,
                       date_bin(make_interval(secs => :stepSeconds), ts, TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket,
                       avg(value) AS v, max(value) AS peak
                  FROM """ + SAMPLES + """
                 WHERE cluster_id = :clusterId AND subject_kind = 'QUEUE' AND metric = :metric
                   AND subject_path = :subjectName
                   AND ts >= :from AND ts < :to
                 GROUP BY node_id, bucket ORDER BY node_id, bucket
                """;
        return jdbc.query(
                sql,
                params(clusterId, metric, subjectName, from, to, step),
                (rs, i) -> new NodeBucket(
                        rs.getObject(NODE_ID, UUID.class),
                        rs.getTimestamp(BUCKET).toInstant(),
                        rs.getDouble("v"),
                        (Double) rs.getObject("peak")));
    }

    /**
     * {@link #rateSeries} for one subject, kept apart per node (ADR-0110). Computed exactly as the
     * total is, so the nodes' buckets add up to the total's.
     */
    public List<NodeBucket> rateSeriesByNode(
            UUID clusterId, String metric, String subjectName, Instant from, Instant to, Duration step) {
        String sql = """
                SELECT node_id, bucket, sum(delta) / :stepSeconds AS v
                  FROM (%s) deltas
                 GROUP BY node_id, bucket ORDER BY node_id, bucket
                """.formatted(DELTAS);
        return jdbc.query(
                sql,
                rateParams(clusterId, metric, subjectName, from, to, step),
                (rs, i) -> new NodeBucket(
                        rs.getObject(NODE_ID, UUID.class),
                        rs.getTimestamp(BUCKET).toInstant(),
                        rs.getDouble("v"),
                        null));
    }

    private MapSqlParameterSource params(
            UUID clusterId, String metric, String subjectName, Instant from, Instant to, Duration step) {
        return windowParams(clusterId, metric, from, to)
                .addValue("subjectName", subjectName)
                .addValue("stepSeconds", (double) step.toSeconds());
    }

    private static MapSqlParameterSource windowParams(UUID clusterId, String metric, Instant from, Instant to) {
        // pgjdbc cannot infer a SQL type for a bare java.time.Instant parameter
        // ("Can't infer the SQL type to use..."); java.sql.Timestamp maps to
        // timestamptz without ambiguity.
        return new MapSqlParameterSource(Map.of(
                "clusterId", clusterId, "metric", metric, "from", Timestamp.from(from), "to", Timestamp.from(to)));
    }
}
