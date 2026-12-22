package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionDrops;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Bucket;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.ClusterBucket;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.NodeBucket;
import io.github.sudoitir.rahdar.platform.scrape.MetricWindow.Window;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The series behind the charts, however far back they reach (ADR-0288). A window the samples cover is read from them by
 * {@link MetricSamples}. One that begins earlier takes the days that are folded from the hourly values, in steps of an
 * hour to a day, and what came after them from the samples.
 */
@Component
@RequiredArgsConstructor
public class SeriesHistory {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration DAY = Duration.ofDays(1);

    /** The steps of a long window, in hours: each divides a day, so every folded day ends where a bucket does. */
    private static final int[] STEPS = {1, 2, 3, 4, 6, 8, 12, 24};

    /** A store that keeps everything is read as far back as this. */
    private static final Duration FOREVER = Duration.ofDays(3650);

    private static final String HOURLY = """
            SELECT s.cluster_id, %1$s AS node_id, s.metric,
                   date_bin(make_interval(secs => :stepSeconds), d.day + (u.at - 1) * interval '1 hour',
                            TIMESTAMPTZ '2000-01-01 00:00+00') AS bucket,
                   avg(u.value) AS average, max(u.peak) AS peak, sum(u.value) / :stepSeconds AS rate,
                   (array_agg(u.value ORDER BY u.at DESC))[1] AS at_end
              FROM metric_series s
              JOIN metric_day d ON d.series_id = s.id AND d.day > :from::timestamptz - interval '1 day' AND d.day < :to
             CROSS JOIN LATERAL unnest(d.hours, d.peaks) WITH ORDINALITY AS u(value, peak, at)
             WHERE s.cluster_id IN (:clusterIds) AND s.subject_kind = :kind AND s.metric IN (:metrics)
               AND (:subject::text IS NULL OR s.subject_path = :subject)
               AND d.day + (u.at - 1) * interval '1 hour' >= :from AND d.day + (u.at - 1) * interval '1 hour' < :to
               AND u.value IS NOT NULL
             GROUP BY s.cluster_id, s.metric, 2, bucket
             ORDER BY s.cluster_id, s.metric, 2, bucket
            """;

    private static final String TOGETHER = HOURLY.formatted("NULL::uuid");
    private static final String BY_NODE = HOURLY.formatted("s.node_id");

    private final MetricSamples samples;

    /** Asked for when a window is worked out: the data lifecycle is not there in every module's test. */
    private final ObjectProvider<LifecycleRegistry> lifecycle;

    private final PartitionDrops partitions;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    /** The window and step a read is allowed: as {@link MetricWindow} while the samples reach that far, else hourly. */
    public Window window(Instant from, Instant to, Duration requested) {
        return window(from, to, requested, MetricWindow.MAX_POINTS);
    }

    /** As {@link #window(Instant, Instant, Duration)} with wider buckets, so that a series has about {@code maxPoints}. */
    public Window window(Instant from, Instant to, Duration requested, int maxPoints) {
        Instant now = clock.instant();
        // A fine window that begins just before the samples do is cut to them rather than drawn in hours.
        boolean fine = requested == null || requested.compareTo(HOUR) < 0;
        if (!readsHours(from, fine ? HOUR : Duration.ZERO, now)) {
            Window window = MetricWindow.clamp(from, to, requested, sampleRetention(), now);
            long widest = Duration.between(window.from(), to)
                    .dividedBy(maxPoints)
                    .plusSeconds(1)
                    .toSeconds();
            return maxPoints >= MetricWindow.MAX_POINTS || window.step().toSeconds() >= widest
                    ? window
                    : new Window(window.from(), Duration.ofSeconds(widest), true);
        }
        Instant start = latest(from, now.minus(retention()), to.minus(DAY.multipliedBy(MetricWindow.MAX_POINTS)));
        Duration range = Duration.between(start, to);
        Duration step = IntStream.of(STEPS)
                .mapToObj(Duration::ofHours)
                .filter(s -> requested == null || s.compareTo(requested) >= 0)
                .filter(s -> range.compareTo(s.multipliedBy(maxPoints)) <= 0)
                .findFirst()
                .orElse(DAY);
        return new Window(start, step, start.isAfter(from) || !step.equals(requested));
    }

    /**
     * Whether a window that begins at {@code from} needs the hourly values: it begins before the samples do. That is
     * their retention, or later while a longer retention has yet to fill or a quota has taken the oldest.
     */
    private boolean readsHours(Instant from, Duration slack, Instant now) {
        Duration sampled = sampleRetention();
        if (hourlyRetention().compareTo(sampled) <= 0) {
            return false;
        }
        if (from.isBefore(now.minus(sampled).minus(slack))) {
            return true;
        }
        Optional<Instant> held = Stream.of(MetricSampleStore.PARTITIONS, MetricSampleStore.CHUNKS)
                .flatMap(spec -> partitions.heldSince(spec).stream())
                .min(Comparator.naturalOrder());
        if (held.isEmpty() || !from.isBefore(held.get().minus(slack))) {
            return false;
        }
        Instant folded = folded().from();
        return folded != null && folded.isBefore(held.get());
    }

    /** The days that are folded: from the first one to the end of the last, both null while there is none. */
    private record Folded(Instant from, Instant until) {}

    private Folded folded() {
        return jdbc
                .getJdbcTemplate()
                .query(
                        "SELECT folded_from, folded_until FROM metric_packing",
                        (rs, _) -> new Folded(instant(rs, "folded_from"), instant(rs, "folded_until")))
                .stream()
                .findFirst()
                .orElse(new Folded(null, null));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }

    /** How far back a chart can reach: as long as the hourly values are kept, or the samples if that is longer. */
    public Duration retention() {
        Duration hourly = hourlyRetention();
        Duration sampled = sampleRetention();
        return hourly.compareTo(sampled) > 0 ? hourly : sampled;
    }

    private Duration hourlyRetention() {
        return lifecycle.getObject().retention(MetricHistoryStore.ID).orElse(FOREVER);
    }

    private Duration sampleRetention() {
        return lifecycle.getObject().retention(MetricSampleStore.ID).orElse(FOREVER);
    }

    private static Instant latest(Instant a, Instant b, Instant c) {
        Instant later = a.isAfter(b) ? a : b;
        return later.isAfter(c) ? later : c;
    }

    /** One queue's buckets, or the cluster's total when {@code subject} is null. */
    public List<Bucket> series(
            boolean gauge, UUID clusterId, String metric, String subject, Instant from, Instant to, Duration step) {
        if (subject == null) {
            return byCluster(gauge, List.of(clusterId), List.of(metric), from, to, step, null).stream()
                    .map(b -> new Bucket(b.ts(), b.value(), null))
                    .toList();
        }
        Instant seam = seam(from, to, step);
        List<Bucket> out = new ArrayList<>();
        if (seam.isAfter(from)) {
            out.addAll(hourly(gauge, "QUEUE", clusterId, metric, subject, from, seam, step));
        }
        if (seam.isBefore(to)) {
            out.addAll(
                    gauge
                            ? samples.gaugeSeries(clusterId, metric, subject, seam, to, step)
                            : samples.rateSeries(clusterId, metric, subject, seam, to, step));
        }
        return out;
    }

    /** A plugin metric's buckets for one of its subjects. */
    public List<Bucket> pluginSeries(
            UUID clusterId, String metric, String subject, Instant from, Instant to, Duration step) {
        Instant seam = seam(from, to, step);
        List<Bucket> out = new ArrayList<>();
        if (seam.isAfter(from)) {
            out.addAll(hourly(true, MetricSamples.PLUGIN_SUBJECT, clusterId, metric, subject, from, seam, step));
        }
        if (seam.isBefore(to)) {
            out.addAll(samples.pluginSeries(clusterId, metric, subject, seam, to, step));
        }
        return out;
    }

    private List<Bucket> hourly(
            boolean gauge,
            String kind,
            UUID clusterId,
            String metric,
            String subject,
            Instant from,
            Instant to,
            Duration step) {
        return jdbc.query(
                TOGETHER,
                params(kind, List.of(clusterId), List.of(metric), subject, from, to, step),
                (rs, i) -> new Bucket(bucket(rs), rs.getDouble(gauge ? "average" : "rate"), peak(rs)));
    }

    /** One queue's buckets on each node. */
    public List<NodeBucket> seriesByNode(
            boolean gauge, UUID clusterId, String metric, String subject, Instant from, Instant to, Duration step) {
        Instant seam = seam(from, to, step);
        List<NodeBucket> out = new ArrayList<>();
        if (seam.isAfter(from)) {
            out.addAll(jdbc.query(
                    BY_NODE,
                    params("QUEUE", List.of(clusterId), List.of(metric), subject, from, seam, step),
                    (rs, i) -> new NodeBucket(
                            rs.getObject("node_id", UUID.class),
                            bucket(rs),
                            rs.getDouble(gauge ? "average" : "rate"),
                            peak(rs))));
        }
        if (seam.isBefore(to)) {
            out.addAll(
                    gauge
                            ? samples.gaugeSeriesByNode(clusterId, metric, subject, seam, to, step)
                            : samples.rateSeriesByNode(clusterId, metric, subject, seam, to, step));
        }
        return out;
    }

    /** Each cluster's totals; a statement gives up after {@code timeout}, when there is one. */
    public List<ClusterBucket> byCluster(
            boolean gauge,
            Collection<UUID> clusterIds,
            Collection<String> metrics,
            Instant from,
            Instant to,
            Duration step,
            Duration timeout) {
        if (clusterIds.isEmpty()) {
            return List.of();
        }
        Instant seam = seam(from, to, step);
        List<ClusterBucket> out = new ArrayList<>();
        if (seam.isAfter(from)) {
            RowMapper<ClusterBucket> row = (rs, i) -> new ClusterBucket(
                    rs.getObject("cluster_id", UUID.class),
                    rs.getString("metric"),
                    bucket(rs),
                    rs.getDouble(gauge ? "at_end" : "rate"));
            out.addAll(within(timeout)
                    .query(TOGETHER, params(MetricSamples.TOTAL, clusterIds, metrics, null, from, seam, step), row));
        }
        if (seam.isBefore(to)) {
            if (gauge) {
                metrics.forEach(m -> out.addAll(samples.gaugeTotalByCluster(clusterIds, m, seam, to, step, timeout)));
            } else {
                out.addAll(samples.rateSeriesByCluster(clusterIds, metrics, seam, to, step, timeout));
            }
        }
        return out;
    }

    /** Where the hourly values end and the samples take over; {@code from} when the samples cover the window. */
    private Instant seam(Instant from, Instant to, Duration step) {
        boolean dividesADay = step.toSeconds() % HOUR.toSeconds() == 0 && DAY.toSeconds() % step.toSeconds() == 0;
        if (!dividesADay || !readsHours(from, Duration.ZERO, clock.instant())) {
            return from;
        }
        Instant folded = folded().until();
        if (folded == null || !folded.isAfter(from)) {
            return from;
        }
        return folded.isBefore(to) ? folded : to;
    }

    private static MapSqlParameterSource params(
            String kind,
            Collection<UUID> clusterIds,
            Collection<String> metrics,
            String subject,
            Instant from,
            Instant to,
            Duration step) {
        return new MapSqlParameterSource()
                .addValue("kind", kind)
                .addValue("clusterIds", clusterIds)
                .addValue("metrics", metrics)
                .addValue("subject", subject)
                .addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(to))
                .addValue("stepSeconds", (double) step.toSeconds());
    }

    private static Instant bucket(ResultSet rs) throws SQLException {
        return rs.getTimestamp("bucket").toInstant();
    }

    private static Double peak(ResultSet rs) throws SQLException {
        float peak = rs.getFloat("peak");
        return rs.wasNull() ? null : (double) peak;
    }

    private NamedParameterJdbcTemplate within(Duration timeout) {
        if (timeout == null) {
            return jdbc;
        }
        JdbcTemplate bounded = new JdbcTemplate(jdbc.getJdbcTemplate().getDataSource());
        bounded.setQueryTimeout((int) Math.max(1, timeout.toSeconds()));
        return new NamedParameterJdbcTemplate(bounded);
    }
}
