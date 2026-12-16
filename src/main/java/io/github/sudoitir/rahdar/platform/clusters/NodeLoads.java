package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricValue;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * The latest load a node reported in a scrape (its memory, store and temporary store against their limits), kept on the
 * node's own row so every replica reads the same figures, whichever one scraped and whichever one evaluates an alert.
 * A node that stops answering keeps its last load, flagged as not answering, so an alert on it is never judged on a
 * reading the node no longer gives and never resolved for want of one.
 */
@Component
@RequiredArgsConstructor
public class NodeLoads {

    private static final TypeReference<Map<String, Double>> FIGURES = new TypeReference<>() {};

    /**
     * What a node last reported.
     *
     * @param attributes the figures, empty when the node never reported any
     * @param answering whether the node's last scrape got an answer
     * @param observedAt when the figures were read, or null when they never were
     */
    public record NodeLoad(Attributes attributes, boolean answering, Instant observedAt) {}

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    /** Keeps the numeric measures this scrape read from the node. */
    public void record(UUID nodeId, Attributes attributes) {
        Map<String, Double> figures = new LinkedHashMap<>();
        attributes.asMap().forEach((name, value) -> {
            if (value instanceof MetricValue metric) {
                figures.put(name, metric.value());
            }
        });
        jdbc.sql("UPDATE broker_node SET load = ?::jsonb, load_observed_at = ? WHERE id = ?")
                .params(mapper.writeValueAsString(figures), Timestamp.from(Instant.now()), nodeId)
                .update();
    }

    /** The last reading of each node of the cluster, whether or not the node answers now. */
    public Map<UUID, NodeLoad> latest(UUID clusterId) {
        Map<UUID, NodeLoad> out = new HashMap<>();
        jdbc.sql("SELECT id, load, load_observed_at, last_error IS NULL AS answering FROM broker_node"
                        + " WHERE cluster_id = ?")
                .param(clusterId)
                .query(rs -> {
                    String json = rs.getString("load");
                    Attributes.Builder attributes = Attributes.builder();
                    if (json != null) {
                        mapper.readValue(json, FIGURES)
                                .forEach((name, value) -> attributes.putRaw(name, MetricValue.estimate(value)));
                    }
                    Timestamp at = rs.getTimestamp("load_observed_at");
                    out.put(
                            rs.getObject("id", UUID.class),
                            new NodeLoad(
                                    attributes.build(),
                                    rs.getBoolean("answering"),
                                    at == null ? null : at.toInstant()));
                });
        return out;
    }
}
