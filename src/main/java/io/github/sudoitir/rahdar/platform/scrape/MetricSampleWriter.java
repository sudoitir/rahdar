package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Appends {@code metric_recent} rows for swept queues (ADR-0006 — Rahdar owns the
 * timeseries in Postgres). Six metrics per queue, stored once per {@link SampleGate#HEARTBEAT}
 * and never faster (ADR-0220), whether or not the value changed. A metric the cluster's system does not declare is
 * not stored: a counter it does not report would otherwise read as a flat zero. One statement for all of
 * them; {@link MetricPacker} packs them once their hour has passed (ADR-0287).
 *
 * <p>{@code deliveringCount} and {@code messagesExpired} are sampled for ADR-0089:
 * in-flight depth is what separates a stalled consumer from a starved one, and both
 * arrive on the {@link QueueRow} the sweep has already fetched, so recording them
 * costs no additional broker request.
 */
@Component
@RequiredArgsConstructor
public class MetricSampleWriter {

    private static final String INSERT = """
            INSERT INTO metric_recent (ts, value, series_id, slot)
            SELECT now(), v, id, (floor(extract(epoch FROM now()) / 3600)::bigint % 4)::smallint
              FROM unnest(?::double precision[], ?::bigint[]) AS s(v, series) JOIN metric_series ON id = series
            ON CONFLICT DO NOTHING
            """;

    /** One value on its way into {@code metric_recent}. */
    private record Value(MetricSeriesIds.Key series, double value) {}

    private static final String QUEUE = "QUEUE";
    private static final String PLUGIN = "rahdar.plugin";

    private final JdbcTemplate jdbc;
    private final MetricSeriesIds series;
    private final ClusterKinds kinds;
    private final Clock clock;
    private final SampleGate gate = new SampleGate();

    public void appendQueueSamples(List<QueueRow> rows) {
        Instant now = clock.instant();
        List<Value> due = new ArrayList<>(rows.size() * 6);
        for (QueueRow r : rows) {
            if (r.backlogKnown()) {
                add(due, r, MetricKeys.BACKLOG.name(), r.messageCount(), now);
            }
            add(due, r, MetricKeys.CONSUMER_COUNT.name(), r.consumerCount(), now);
            count(due, r, MetricKeys.ENQUEUED, r.messagesAdded(), now);
            count(due, r, MetricKeys.ACKNOWLEDGED, r.messagesAcked(), now);
            add(due, r, MetricKeys.IN_FLIGHT.name(), r.deliveringCount(), now);
            count(due, r, MetricKeys.EXPIRED, r.messagesExpired(), now);
        }
        Map<String, Boolean> declared = new HashMap<>();
        due.removeIf(v -> !declared.computeIfAbsent(
                v.series().clusterId() + "/" + v.series().metric(),
                key -> kinds.reports(v.series().clusterId(), v.series().metric())));
        write(due, now);
    }

    /** A plugin metric's values on one cluster (ADR-0113): subject kind {@code rahdar.plugin}, no node. */
    public void appendPluginSamples(UUID clusterId, String metric, Map<String, Double> values) {
        Instant now = clock.instant();
        List<Value> due = new ArrayList<>(values.size());
        values.forEach((subject, value) -> {
            if (gate.due(PLUGIN, clusterId, null, subject, metric, now)) {
                due.add(new Value(new MetricSeriesIds.Key(PLUGIN, subject, metric, clusterId, null), value));
            }
        });
        write(due, now);
    }

    private void count(List<Value> due, QueueRow r, AttributeKey<MetricValue> counter, long value, Instant now) {
        if (r.counted(counter)) {
            add(due, r, counter.name(), value, now);
        }
    }

    private void add(List<Value> due, QueueRow r, String metric, long value, Instant now) {
        if (gate.due(QUEUE, r.clusterId(), r.nodeId(), r.queueName(), metric, now)) {
            due.add(new Value(new MetricSeriesIds.Key(QUEUE, r.queueName(), metric, r.clusterId(), r.nodeId()), value));
        }
    }

    private void write(List<Value> values, Instant now) {
        if (values.isEmpty() || insert(values, now) == values.size()) {
            return;
        }
        // Housekeeping removes a series that has no sample left, perhaps just as it gets one again.
        Set<MetricSeriesIds.Key> removed =
                series.forgetRemoved(values.stream().map(Value::series).toList());
        List<Value> again =
                values.stream().filter(v -> removed.contains(v.series())).toList();
        if (!again.isEmpty()) {
            insert(again, now);
        }
    }

    private int insert(List<Value> values, Instant now) {
        Map<MetricSeriesIds.Key, Long> ids =
                series.of(values.stream().map(Value::series).toList(), now);
        return jdbc.update(
                INSERT,
                values.stream().mapToDouble(Value::value).toArray(),
                values.stream().mapToLong(v -> ids.get(v.series())).toArray());
    }
}
