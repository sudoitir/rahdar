package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The history of chosen subscriptions, each on its own or added up for their cluster. They follow the rules of the
 * cluster totals ({@link MetricSamples#addedUpGauge}, {@link MetricSamples#addedUpRate}): a gauge is the sum over the
 * nodes of the last sample still fresh at a bucket's end, a counter the sum of its increases. So the subscriptions of a
 * cluster add up to the cluster, but for a log that several of them read, whose arrivals the cluster counts once. Of a
 * day that is folded only hourly averages are left, so there a gauge is the sum of those.
 */
@Repository
@RequiredArgsConstructor
public class SubscriptionSeries {

    /** A subscription of a cluster; the name is null in the buckets of a whole cluster. */
    public record Subject(UUID clusterId, String name) {}

    public record SubjectBucket(Subject subject, Instant ts, double value) {}

    /** What is read: of which subscriptions, over which time. A statement gives up after {@code timeout}. */
    public record Reading(
            boolean gauge,
            String metric,
            Collection<Subject> subjects,
            Instant from,
            Instant to,
            Duration step,
            Duration timeout) {}

    private static final String CHOSEN = """
            chosen AS (
              SELECT * FROM unnest(:clusters::uuid[], :names::text[]) AS c(cluster_id, subject_path)
            )""";

    private static final String KNOWN = """
            SELECT DISTINCT cluster_id, subject_path FROM metric_series
             WHERE cluster_id IN (:clusterIds) AND subject_kind = 'QUEUE' AND metric = :metric
            """;

    /**
     * Each series' value in every hour of the window: what a packed hour keeps beside its samples, so that thousands of
     * subscriptions are weighed without unpacking one. The hours at the ends of the window count whole.
     */
    private static final String WEIGH = "WITH " + CHOSEN + """
            , series AS (
              SELECT s.id, s.cluster_id, s.subject_path
                FROM metric_series s JOIN chosen USING (cluster_id, subject_path)
               WHERE s.subject_kind = 'QUEUE' AND s.metric = :metric
            ), hourly AS (
              SELECT s.id, u.value::double precision AS average, u.value::double precision AS growth
                FROM series s JOIN metric_day d ON d.series_id = s.id
                     AND d.day > :from::timestamptz - interval '1 day' AND d.day < :seam
               CROSS JOIN LATERAL unnest(d.hours) WITH ORDINALITY AS u(value, at)
               WHERE u.value IS NOT NULL
                 AND d.day + (u.at - 1) * interval '1 hour' >= :from AND d.day + (u.at - 1) * interval '1 hour' < :seam
              UNION ALL
              SELECT s.id, c.average, c.growth
                FROM series s JOIN metric_chunk c ON c.series_id = s.id
               WHERE c.hour > :seam::timestamptz - interval '1 hour' AND c.hour < :to
              UNION ALL
              SELECT id, avg(value), coalesce(sum(greatest(value - previous, 0)) FILTER (WHERE previous IS NOT NULL), 0)
                FROM (SELECT s.id, r.ts, r.value, lag(r.value) OVER (PARTITION BY s.id ORDER BY r.ts) AS previous
                        FROM series s JOIN metric_recent r ON r.series_id = s.id
                       WHERE r.ts >= :seam AND r.ts < :to
                         AND r.ts >= (SELECT packed_until FROM metric_packing)) recent
               GROUP BY id, date_trunc('hour', ts)
            )
            SELECT s.cluster_id, s.subject_path, sum(h.weight) AS weight
              FROM series s
              JOIN (SELECT id, CASE WHEN :gauge THEN avg(average) ELSE sum(growth) END AS weight
                      FROM hourly GROUP BY id) h ON h.id = s.id
             GROUP BY s.cluster_id, s.subject_path
            """;

    private static final String GAUGE = "WITH " + CHOSEN + """
            , samples AS (
              SELECT cluster_id, subject_path, ts, value,
                     lead(ts) OVER w AS next_ts,
                     ts - lag(ts) OVER w AS gap
                FROM """ + MetricSamples.SAMPLES_LOOKING_BACK + """
               WHERE cluster_id IN (:clusterIds) AND subject_kind = 'QUEUE' AND metric = :metric
                 AND subject_path = ANY(:names::text[]) AND ts >= :lookbackFrom AND ts < :to
              WINDOW w AS (PARTITION BY cluster_id, subject_path, node_id ORDER BY ts)
            ), held AS (
              SELECT cluster_id, subject_path, ts, value,
                     LEAST(COALESCE(next_ts, 'infinity'),
                           ts + COALESCE(gap, make_interval(secs => :fallbackSeconds)) * 1.5) AS fresh_until
                FROM samples JOIN chosen USING (cluster_id, subject_path)
            ), spans AS (
              SELECT cluster_id, subject_path, value,
                     date_bin(make_interval(secs => :stepSeconds), ts, TIMESTAMPTZ '2000-01-01 00:00+00')
                         + make_interval(secs => :stepSeconds) AS first_end,
                     -- What is fresh when the window ends is the newest there is of the bucket still open then.
                     CASE WHEN fresh_until >= :to THEN CAST(:to AS timestamptz) + make_interval(secs => :stepSeconds)
                          ELSE fresh_until END AS last_end
                FROM held
            )
            SELECT cluster_id, %1$s AS name, bucket_end - make_interval(secs => :stepSeconds) AS bucket, sum(value) AS v
              FROM spans, generate_series(first_end, last_end, make_interval(secs => :stepSeconds)) AS bucket_end
             WHERE bucket_end - make_interval(secs => :stepSeconds)
                       >= date_bin(make_interval(secs => :stepSeconds), CAST(:from AS timestamptz), TIMESTAMPTZ '2000-01-01 00:00+00')
               AND bucket_end - make_interval(secs => :stepSeconds) < :to
             GROUP BY cluster_id, 2, bucket_end ORDER BY cluster_id, 2, bucket_end
            """;

    /** What each subscription's counter moved by on each node in a bucket. */
    private static final String MOVED = "WITH " + CHOSEN + """
            , deltas AS (
              SELECT cluster_id, subject_path, node_id, bucket, GREATEST(value - previous, 0) AS delta
                FROM (SELECT cluster_id, subject_path, node_id, ts, value,
                             date_bin(make_interval(secs => :stepSeconds), ts, TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket,
                             lag(value) OVER (PARTITION BY cluster_id, subject_path, node_id ORDER BY ts) AS previous
                        FROM """ + MetricSamples.SAMPLES_LOOKING_BACK + """
                       WHERE cluster_id IN (:clusterIds) AND subject_kind = 'QUEUE' AND metric = :metric
                         AND subject_path = ANY(:names::text[]) AND ts >= :lookbackFrom AND ts < :to) samples
                JOIN chosen USING (cluster_id, subject_path)
               -- Tested before the clamp: GREATEST skips NULLs, so it would read "no predecessor" as 0.
               WHERE ts >= :from AND previous IS NOT NULL
            )""";

    /** The hours that are kept of folded days, one row for each subscription and node. */
    private static final String HOURS = "WITH " + CHOSEN + """
            , hours AS (
              SELECT s.cluster_id, s.subject_path, s.node_id, d.day + (u.at - 1) * interval '1 hour' AS hour, u.value
                FROM metric_series s
                JOIN chosen USING (cluster_id, subject_path)
                JOIN metric_day d ON d.series_id = s.id
                     AND d.day > :from::timestamptz - interval '1 day' AND d.day < :to
               CROSS JOIN LATERAL unnest(d.hours) WITH ORDINALITY AS u(value, at)
               WHERE s.subject_kind = 'QUEUE' AND s.metric = :metric AND u.value IS NOT NULL
                 AND d.day + (u.at - 1) * interval '1 hour' >= :from AND d.day + (u.at - 1) * interval '1 hour' < :to
            )""";

    /** Added up in every hour before it is averaged, so that one that lived for an hour counts for an hour. */
    private static final String FOLDED_GAUGE = HOURS + """
            , held AS (
              SELECT cluster_id, %1$s AS name, hour, sum(value) AS value FROM hours GROUP BY cluster_id, 2, hour
            )
            SELECT cluster_id, name,
                   date_bin(make_interval(secs => :stepSeconds), hour, TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket,
                   avg(value) AS v
              FROM held GROUP BY cluster_id, name, bucket ORDER BY cluster_id, name, bucket
            """;

    private static final String FOLDED_MOVED = HOURS + """
            , deltas AS (
              SELECT cluster_id, subject_path, node_id, value AS delta,
                     date_bin(make_interval(secs => :stepSeconds), hour, TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket
                FROM hours
            )""";

    private static final String RATE_OF_EACH = """

            SELECT cluster_id, subject_path AS name, bucket, sum(delta) / :stepSeconds AS v
              FROM deltas GROUP BY cluster_id, subject_path, bucket ORDER BY cluster_id, subject_path, bucket
            """;

    private static final String RATE_TOGETHER = """
            , moved AS (
              SELECT cluster_id, subject_path, node_id, bucket, sum(delta) AS delta
                FROM deltas GROUP BY cluster_id, subject_path, node_id, bucket
            )
            SELECT cluster_id, NULL::text AS name, bucket, sum(delta) / :stepSeconds AS v
              FROM (SELECT cluster_id, bucket, delta FROM moved
                     WHERE NOT (:arrivals AND cluster_id IN (:logs))
                    UNION ALL
                    -- Every group on a topic counts the same arrivals, so a topic's are counted once.
                    SELECT cluster_id, bucket, max(delta) FROM moved
                     WHERE :arrivals AND cluster_id IN (:logs)
                     GROUP BY cluster_id, bucket, node_id, split_part(subject_path, '/', 2)) counted
             GROUP BY cluster_id, bucket ORDER BY cluster_id, bucket
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final MetricSamples samples;
    private final SeriesHistory history;
    private final ClusterKinds kinds;

    /** Every subscription of these clusters that the metric was ever stored for, present or gone. */
    public Set<Subject> known(Collection<UUID> clusterIds, String metric, Duration timeout) {
        if (clusterIds.isEmpty()) {
            return Set.of();
        }
        MapSqlParameterSource p =
                new MapSqlParameterSource().addValue("clusterIds", clusterIds).addValue("metric", metric);
        return new HashSet<>(template(timeout).query(KNOWN, p, (rs, _) -> subject(rs, "subject_path")));
    }

    /**
     * How much of the metric each subscription had in the window, for choosing the largest: a gauge's average, or what a
     * counter counted. To the hour, and without what a release before ADR-0287 stored; one with no value is left out.
     */
    public Map<Subject, Double> weights(Reading reading) {
        if (reading.subjects().isEmpty()) {
            return Map.of();
        }
        Instant seam = history.seam(reading.from(), reading.to(), reading.step());
        MapSqlParameterSource p = params(reading, reading.from(), reading.to()).addValue("seam", Timestamp.from(seam));
        Map<Subject, Double> out = new HashMap<>();
        template(reading.timeout()).query(WEIGH, p, rs -> {
            out.put(subject(rs, "subject_path"), rs.getDouble("weight"));
        });
        return out;
    }

    /** The buckets of each subscription. */
    public List<SubjectBucket> each(Reading reading) {
        return read(reading, true);
    }

    /** The buckets of the subscriptions of each cluster, added up. */
    public List<SubjectBucket> together(Reading reading) {
        return read(reading, false);
    }

    private List<SubjectBucket> read(Reading reading, boolean each) {
        if (reading.subjects().isEmpty()) {
            return List.of();
        }
        String name = each ? "subject_path" : "NULL::text";
        String rate = each ? RATE_OF_EACH : RATE_TOGETHER;
        Instant seam = history.seam(reading.from(), reading.to(), reading.step());
        List<SubjectBucket> out = new ArrayList<>();
        if (seam.isAfter(reading.from())) {
            String sql = reading.gauge() ? FOLDED_GAUGE.formatted(name) : FOLDED_MOVED + rate;
            out.addAll(buckets(sql, reading, reading.from(), seam));
        }
        if (seam.isBefore(reading.to())) {
            String sql = reading.gauge() ? GAUGE.formatted(name) : MOVED + rate;
            out.addAll(buckets(sql, reading, seam, reading.to()));
        }
        return out;
    }

    private List<SubjectBucket> buckets(String sql, Reading reading, Instant from, Instant to) {
        return template(reading.timeout())
                .query(
                        sql,
                        params(reading, from, to),
                        (rs, _) -> new SubjectBucket(
                                subject(rs, "name"), rs.getTimestamp("bucket").toInstant(), rs.getDouble("v")));
    }

    private MapSqlParameterSource params(Reading reading, Instant from, Instant to) {
        List<Subject> subjects = List.copyOf(reading.subjects());
        List<UUID> clusterIds =
                subjects.stream().map(Subject::clusterId).distinct().toList();
        List<UUID> logs = clusterIds.stream().filter(kinds::sharesLogs).toList();
        Duration lookback = samples.lookback();
        return new MapSqlParameterSource()
                .addValue("clusterIds", clusterIds)
                .addValue("clusters", subjects.stream().map(Subject::clusterId).toArray(UUID[]::new))
                .addValue("names", subjects.stream().map(Subject::name).toArray(String[]::new))
                .addValue("metric", reading.metric())
                .addValue("gauge", reading.gauge())
                .addValue("arrivals", MetricKeys.ENQUEUED.name().equals(reading.metric()))
                // An empty list is not valid SQL; no cluster has this id.
                .addValue("logs", logs.isEmpty() ? List.of(new UUID(0, 0)) : logs)
                .addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(to))
                .addValue("lookbackFrom", Timestamp.from(from.minus(lookback)))
                .addValue("fallbackSeconds", (double) lookback.toSeconds())
                .addValue("stepSeconds", (double) reading.step().toSeconds());
    }

    private NamedParameterJdbcTemplate template(Duration timeout) {
        JdbcTemplate bounded = new JdbcTemplate(jdbc.getJdbcTemplate().getDataSource());
        bounded.setQueryTimeout((int) Math.max(1, timeout.toSeconds()));
        return new NamedParameterJdbcTemplate(bounded);
    }

    private static Subject subject(ResultSet rs, String name) throws SQLException {
        return new Subject(rs.getObject("cluster_id", UUID.class), rs.getString(name));
    }
}
