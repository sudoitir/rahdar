package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.kernel.core.PartitionProvisioner;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.ClusterBucket;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Folds each day whose hours are packed into one row per series with a value for each hour, which is kept long after
 * the samples are gone (ADR-0288). What a release before ADR-0287 stored is folded the same way, day by day, so the
 * history begins with what the installation already has.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class MetricFolder {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration DAY = Duration.ofDays(1);

    private static final String COUNTERS = MetricTotals.COUNTERS.stream()
            .map(metric -> "'" + metric + "'")
            .collect(Collectors.joining(", ", "(", ")"));

    /**
     * Every hour of the day: packed, and added up from single rows an earlier release stored. The hour of the upgrade has
     * a part of each, which are put together.
     */
    private static final String HOURS = """
            SELECT series_id, hour, sum(average * n) / sum(n) AS average, max(peak) AS peak, sum(growth) AS growth,
                   sum(added) AS added, max(at_end) AS at_end
              FROM (SELECT c.series_id, c.hour, c.average, c.peak, c.growth, cardinality(c.samples)::bigint AS n,
                           c.average * cardinality(c.samples) AS added, c.samples[cardinality(c.samples)] AS at_end
                      FROM metric_chunk c WHERE c.hour >= :day AND c.hour < :next
                    UNION ALL
                    SELECT s.id, m.hour, avg(m.value), max(m.value),
                           coalesce(sum(greatest(m.value - m.previous, 0)) FILTER (WHERE m.previous IS NOT NULL), 0),
                           count(*), NULL, NULL
                      FROM (SELECT cluster_id, subject_kind, subject_path, metric, node_id, value,
                                   date_trunc('hour', ts, 'UTC') AS hour,
                                   lag(value) OVER (PARTITION BY cluster_id, subject_kind, subject_path, metric, node_id
                                                        ORDER BY ts) AS previous
                              FROM metric_sample WHERE ts >= :day - interval '1 hour' AND ts < :next) m
                      JOIN metric_series s ON s.cluster_id = m.cluster_id AND s.subject_kind = m.subject_kind
                                          AND s.metric = m.metric AND s.subject_path = m.subject_path
                                          AND s.node_id IS NOT DISTINCT FROM m.node_id
                     -- The hour before is read for the first sample's predecessor only.
                     WHERE m.hour >= :day
                     GROUP BY s.id, m.hour) parts
             GROUP BY series_id, hour
            """;

    private static final String FOLD = """
            INSERT INTO metric_day (day, series_id, hours, peaks)
            SELECT :day, series_id, ARRAY[%s]::real[], CASE WHEN bool_or(peaked) THEN ARRAY[%s]::real[] END
              FROM (SELECT h.series_id, extract(hour FROM h.hour AT TIME ZONE 'UTC') AS at, h.peak,
                           s.subject_kind <> 'CLUSTER' AND s.metric NOT IN %s AS peaked,
                           CASE WHEN s.metric IN %s THEN CASE s.subject_kind WHEN 'CLUSTER' THEN h.added ELSE h.growth END
                                ELSE CASE s.subject_kind WHEN 'CLUSTER' THEN h.at_end ELSE h.average END END AS value
                      FROM (%s) h JOIN metric_series s ON s.id = h.series_id) v
             GROUP BY series_id
            ON CONFLICT (series_id, day) DO NOTHING
            """.formatted(each("value"), each("peak"), COUNTERS, COUNTERS, HOURS)
            .replace(":day", "?::timestamptz")
            .replace(":next", "?::timestamptz");

    private static final String NAME_OLD_SERIES = """
            INSERT INTO metric_series (subject_kind, subject_path, metric, cluster_id, node_id)
            SELECT DISTINCT subject_kind, subject_path, metric, cluster_id, node_id
              FROM metric_sample WHERE ts >= ? AND ts < ?
             ORDER BY cluster_id, subject_kind, metric, subject_path, node_id
            ON CONFLICT DO NOTHING
            """;

    /** The first day with a sample. Each probe reads one partition and stops at its first row. */
    private static final String OLDEST = """
            SELECT day FROM generate_series(date_trunc('day', now(), 'UTC') - interval '400 days', now(), '1 day') AS day
             WHERE EXISTS (SELECT 1 FROM metric_sample WHERE ts >= day AND ts < day + interval '1 day')
                OR EXISTS (SELECT 1 FROM metric_chunk WHERE hour >= day AND hour < day + interval '1 day')
             ORDER BY day LIMIT 1
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final PartitionProvisioner partitions;
    private final MetricSamples samples;
    private final MetricSeriesIds series;

    private static String each(String column) {
        return IntStream.range(0, 24)
                .mapToObj(hour -> "max(" + column + ") FILTER (WHERE at = " + hour + ")")
                .collect(Collectors.joining(", "));
    }

    /** Folds every day that has passed and is packed to its end, oldest first, one transaction each. */
    void fold() {
        while (!Thread.currentThread().isInterrupted()) {
            Optional<Instant> day = transactions.execute(status -> nextDay());
            if (day.isEmpty()) {
                return;
            }
            partitions.ensureFor(MetricHistoryStore.DAYS.table(), day.get());
            foldTotals(day.get());
            transactions.executeWithoutResult(status -> fold(day.get()));
        }
    }

    private Optional<Instant> nextDay() {
        jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
        Map<String, Object> mark = jdbc.queryForMap("SELECT packed_until, folded_until FROM metric_packing FOR UPDATE");
        Instant packed = ((Timestamp) mark.get("packed_until")).toInstant();
        Timestamp folded = (Timestamp) mark.get("folded_until");
        List<Timestamp> from = folded == null ? jdbc.queryForList(OLDEST, Timestamp.class) : List.of(folded);
        if (from.isEmpty()) {
            return Optional.empty();
        }
        Instant day = from.getFirst().toInstant().truncatedTo(ChronoUnit.DAYS);
        return day.plus(DAY).isAfter(packed) ? Optional.empty() : Optional.of(day);
    }

    private void fold(Instant day) {
        jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
        Timestamp folded = jdbc.queryForObject("SELECT folded_until FROM metric_packing FOR UPDATE", Timestamp.class);
        if (folded != null && folded.toInstant().isAfter(day)) {
            return; // another replica was here in between
        }
        Timestamp from = Timestamp.from(day);
        Timestamp to = Timestamp.from(day.plus(DAY));
        jdbc.update(NAME_OLD_SERIES, from, to);
        int rows = jdbc.update(FOLD, from, from, to, from, to, from);
        jdbc.update("UPDATE metric_packing SET folded_until = ?, folded_from = coalesce(folded_from, ?)", to, from);
        log.info("Folded {} series of {} into hourly values", rows, day);
    }

    /**
     * Each cluster's totals of the day are folded first, for each cluster in a transaction of its own: a minute without a
     * total is added up from the queues, as a chart does, and an earlier release stored none. One that fails leaves that
     * cluster with the totals it has and holds up nothing.
     */
    private void foldTotals(Instant day) {
        List<UUID> clusterIds = transactions.execute(status -> {
            jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
            return jdbc.queryForList("""
                    SELECT cluster_id FROM metric_series WHERE subject_kind = 'QUEUE'
                    UNION
                    SELECT cluster_id FROM metric_sample WHERE ts >= ? AND ts < ? AND subject_kind = 'QUEUE'
                    """, UUID.class, Timestamp.from(day), Timestamp.from(day.plus(DAY)));
        });
        for (UUID clusterId : clusterIds) {
            try {
                transactions.executeWithoutResult(status -> foldTotals(clusterId, day));
            } catch (RuntimeException e) {
                log.warn("The totals of cluster {} on {} may have gaps", clusterId, day, e);
            }
        }
    }

    private void foldTotals(UUID clusterId, Instant day) {
        jdbc.execute(StatementTimeout.setLocal(StatementTimeout.LONG));
        Instant to = day.plus(DAY);
        List<UUID> cluster = List.of(clusterId);
        List<ClusterBucket> totals = new ArrayList<>();
        MetricTotals.GAUGES.forEach(
                metric -> totals.addAll(samples.gaugeTotalByCluster(cluster, metric, day, to, HOUR, null)));
        samples.rateSeriesByCluster(cluster, MetricTotals.COUNTERS, day, to, HOUR, null)
                .forEach(b ->
                        totals.add(new ClusterBucket(b.clusterId(), b.metric(), b.ts(), b.value() * HOUR.toSeconds())));
        Map<MetricSeriesIds.Key, Float[]> days = new HashMap<>();
        for (ClusterBucket total : totals) {
            int hour = (int) Duration.between(day, total.ts()).toHours();
            if (hour >= 0 && hour < 24) {
                days.computeIfAbsent(MetricTotals.key(total), k -> new Float[24])[hour] = (float) total.value();
            }
        }
        Map<MetricSeriesIds.Key, Long> ids = series.of(days.keySet(), Instant.now());
        days.forEach((key, hours) -> jdbc.update(
                "INSERT INTO metric_day (day, series_id, hours) VALUES (?, ?, ?) ON CONFLICT (series_id, day) DO NOTHING",
                Timestamp.from(day),
                ids.get(key),
                hours));
    }
}
