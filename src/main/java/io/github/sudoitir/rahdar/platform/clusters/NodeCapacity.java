package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * How full each node's storage was, day by day, from the descriptions a scrape reads anyway. Memory is not among it: it goes
 * up and down with the load, so it has no day on which it runs out.
 */
@Component
@RequiredArgsConstructor
public class NodeCapacity {

    /** What fills up, and whether its value rises or falls to the broker's bound. */
    public enum Measure {
        STORE_USED(MetricKeys.NODE_STORE_USED, MetricKeys.NODE_STORE_LIMIT, true),
        DISK_USAGE(MetricKeys.NODE_DISK_USAGE, MetricKeys.NODE_DISK_USAGE_LIMIT, true),
        DISK_FREE(MetricKeys.NODE_DISK_FREE, MetricKeys.NODE_DISK_FREE_LIMIT, false);

        private final AttributeKey<MetricValue> value;
        private final AttributeKey<MetricValue> bound;
        private final boolean rises;

        Measure(AttributeKey<MetricValue> value, AttributeKey<MetricValue> bound, boolean rises) {
            this.value = value;
            this.bound = bound;
            this.rises = rises;
        }

        public boolean rises() {
            return rises;
        }
    }

    /** One day's reading that was nearest to its bound. */
    public record Day(UUID nodeId, Measure measure, LocalDate day, double value, double bound) {}

    /** A node is described every few seconds, and storage does not fill in minutes. */
    static final Duration EVERY = Duration.ofMinutes(10);

    private static final int KEPT_DAYS = 400;

    private static final String RECORD = """
            INSERT INTO node_capacity_day AS d (day, node_id, measure, value, bound)
            SELECT (now() AT TIME ZONE 'UTC')::date, id, :measure, :value, :bound FROM broker_node WHERE id = :node
            ON CONFLICT (node_id, measure, day) DO UPDATE SET value = EXCLUDED.value, bound = EXCLUDED.bound
             WHERE CASE WHEN :rises THEN EXCLUDED.value - EXCLUDED.bound > d.value - d.bound
                        ELSE EXCLUDED.value - EXCLUDED.bound < d.value - d.bound END
            """;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Map<UUID, Instant> recorded = new ConcurrentHashMap<>();

    /** Keeps what the description says of the node's storage; a measure without a bound says nothing of when it is full. */
    @Transactional
    public void record(UUID nodeId, Attributes attributes) {
        Instant now = clock.instant();
        Instant last = recorded.get(nodeId);
        if (last != null && now.isBefore(last.plus(EVERY))) {
            return;
        }
        recorded.values().removeIf(at -> at.isBefore(now.minus(Duration.ofDays(1))));
        recorded.put(nodeId, now);
        for (Measure measure : Measure.values()) {
            Optional<Double> value = attributes.get(measure.value).map(MetricValue::value);
            Optional<Double> bound = attributes.get(measure.bound).map(MetricValue::value);
            if (value.isPresent() && bound.isPresent() && bound.get() > 0) {
                jdbc.sql(RECORD)
                        .param("measure", measure.name())
                        .param("value", value.get())
                        .param("bound", bound.get())
                        .param("rises", measure.rises)
                        .param("node", nodeId)
                        .update();
            }
        }
        jdbc.sql("DELETE FROM node_capacity_day WHERE node_id = ? AND day < (now() AT TIME ZONE 'UTC')::date - ?")
                .params(nodeId, KEPT_DAYS)
                .update();
    }

    /** Every recorded day of the cluster's nodes, oldest first. */
    @Transactional(readOnly = true)
    public List<Day> ofCluster(UUID clusterId) {
        return jdbc.sql("SELECT d.node_id, d.measure, d.day, d.value, d.bound FROM node_capacity_day d"
                        + " JOIN broker_node n ON n.id = d.node_id WHERE n.cluster_id = ?"
                        + " ORDER BY d.node_id, d.measure, d.day")
                .param(clusterId)
                .query((rs, _) -> new Day(
                        rs.getObject("node_id", UUID.class),
                        Measure.valueOf(rs.getString("measure")),
                        rs.getObject("day", LocalDate.class),
                        rs.getDouble("value"),
                        rs.getDouble("bound")))
                .list();
    }
}
