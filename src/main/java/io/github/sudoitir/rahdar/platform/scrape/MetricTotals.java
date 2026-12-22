package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.ClusterBucket;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Stores each owned cluster's totals for every minute that has passed: a gauge's sum over its queues at the end of the
 * minute, and what a counter grew by in it (ADR-0287). A day of a cluster is then 1,440 values to read, not that many
 * for each of its queues.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class MetricTotals {

    static final Duration EVERY = Duration.ofMinutes(1);

    /** A sample is stored with the time its transaction began, a moment before it can be read. */
    private static final Duration SETTLED = Duration.ofSeconds(10);

    /** How far back a total that was missed is made up; {@link MetricPacker} may have packed what is older. */
    private static final Duration CATCH_UP = Duration.ofHours(1);

    private static final Duration SLICE = Duration.ofMinutes(10);

    private static final List<String> GAUGES =
            List.of(MetricKeys.BACKLOG.name(), MetricKeys.CONSUMER_COUNT.name(), MetricKeys.IN_FLIGHT.name());
    private static final List<String> COUNTERS =
            List.of(MetricKeys.ENQUEUED.name(), MetricKeys.ACKNOWLEDGED.name(), MetricKeys.EXPIRED.name());

    private static final String LAST = """
            SELECT max(r.ts) FROM metric_series s JOIN metric_recent r ON r.series_id = s.id
             WHERE s.cluster_id = ? AND s.subject_kind = 'CLUSTER' AND r.ts <= ?
            """;

    private static final String INSERT = """
            INSERT INTO metric_recent (ts, value, series_id, slot)
            SELECT ts, v, id, (floor(extract(epoch FROM ts) / 3600)::bigint % 4)::smallint
              FROM unnest(?::timestamptz[], ?::double precision[], ?::bigint[]) AS t(ts, v, id)
             WHERE ts >= (SELECT packed_until FROM metric_packing)
            ON CONFLICT DO NOTHING
            """;

    private final ClusterDirectory clusters;
    private final MetricSamples samples;
    private final MetricSeriesIds series;
    private final JdbcTemplate jdbc;

    /** The clusters whose last run failed, so that each is logged once. */
    private final Set<UUID> failing = ConcurrentHashMap.newKeySet();

    void store() {
        store(clusters.owned().stream().map(RegisteredCluster::getId).toList());
    }

    void store(List<UUID> clusterIds) {
        Instant now = jdbc.queryForObject("SELECT now()", Timestamp.class).toInstant();
        Instant until = now.minus(SETTLED).truncatedTo(ChronoUnit.MINUTES);
        Instant packed = jdbc.queryForObject("SELECT packed_until FROM metric_packing", Timestamp.class)
                .toInstant();
        Instant earliest = until.minus(CATCH_UP).isBefore(packed) ? packed : until.minus(CATCH_UP);
        for (UUID id : clusterIds) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                store(id, earliest, until, now);
                failing.remove(id);
            } catch (RuntimeException e) {
                if (failing.add(id)) {
                    log.warn("The totals of cluster {} were not stored; its charts add up its queues", id, e);
                }
            }
        }
    }

    /** A few minutes at a time, so that what is made up after a pause is kept as far as it got. */
    private void store(UUID id, Instant earliest, Instant until, Instant now) {
        Timestamp last = jdbc.queryForObject(LAST, Timestamp.class, id, Timestamp.from(now));
        Instant from = last == null ? earliest : last.toInstant().plus(EVERY);
        if (from.isBefore(earliest)) {
            from = earliest;
        }
        while (from.isBefore(until)) {
            Instant end = from.plus(SLICE).isBefore(until) ? from.plus(SLICE) : until;
            List<ClusterBucket> totals =
                    new ArrayList<>(samples.addedUpGauge(List.of(id), GAUGES, from, end, EVERY, null));
            samples.addedUpRate(List.of(id), COUNTERS, from, end, EVERY, null)
                    .forEach(b -> totals.add(
                            new ClusterBucket(b.clusterId(), b.metric(), b.ts(), b.value() * EVERY.toSeconds())));
            insert(totals, now);
            from = end;
        }
    }

    private void insert(List<ClusterBucket> totals, Instant now) {
        if (totals.isEmpty()) {
            return;
        }
        List<MetricSeriesIds.Key> keys = totals.stream().map(MetricTotals::key).toList();
        Map<MetricSeriesIds.Key, Long> ids = series.of(keys, now);
        jdbc.update(
                INSERT,
                totals.stream().map(b -> b.ts().toString()).toArray(String[]::new),
                totals.stream().mapToDouble(ClusterBucket::value).toArray(),
                keys.stream().mapToLong(ids::get).toArray());
    }

    private static MetricSeriesIds.Key key(ClusterBucket total) {
        return new MetricSeriesIds.Key(MetricSamples.TOTAL, "", total.metric(), total.clusterId(), null);
    }
}
