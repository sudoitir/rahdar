package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.scrape.internal.persistence.QueueSnapshotEntity;
import io.github.sudoitir.rahdar.platform.scrape.internal.persistence.QueueSnapshotRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads of the scraped queue state. Other modules read snapshots through this, never
 * through the scrape module's entity or repository.
 */
@Component
@RequiredArgsConstructor
public class QueueSnapshots {

    private static final String TOTALS = """
            SELECT cluster_id, destination, subscription, native_attributes ->> '%s' AS routing, min(kind) AS kind,
                   min(native_attributes ->> '%s') AS path, sum(backlog)::bigint AS backlog,
                   sum(consumer_count)::bigint AS consumers, sum(in_flight)::bigint AS in_flight,
                   sum(scheduled)::bigint AS scheduled
              FROM subscription_snapshot
             WHERE cluster_id = ANY (?)
             GROUP BY cluster_id, destination, subscription, routing
             ORDER BY cluster_id, subscription, destination, routing
            """.formatted(QueueRow.ROUTING_TYPE, QueueRow.PATH);

    private static final String ROWS = """
            SELECT ts, backlog, consumer_count, in_flight, scheduled, enqueued, acknowledged, expired, destination,
                   subscription, kind, native_attributes, cluster_id, node_id, durable, paused
              FROM subscription_snapshot
            """;

    private static final String OF_CLUSTER = ROWS + "WHERE cluster_id = ?";

    private static final String OF_NODE = ROWS + "WHERE node_id = ?";

    private static final String COUNTED = """
            SELECT q.subscription, coalesce(max((q.native_attributes ->> '%1$s')::integer), 1) AS partitions,
                   bool_and(coalesce(q.native_attributes ->> '%2$s', '') LIKE '%%' || ? || '%%')
                   AND NOT EXISTS (SELECT 1 FROM metric_series s
                                    WHERE s.cluster_id = ? AND s.subject_kind = 'QUEUE' AND s.metric = ?
                                      AND s.subject_path = q.subscription) AS never
              FROM subscription_snapshot q
             WHERE q.cluster_id = ?
               AND (q.native_attributes ->> '%1$s' IS NOT NULL OR q.native_attributes ->> '%2$s' IS NOT NULL)
             GROUP BY q.subscription
            """.formatted(QueueRow.PARTITIONS, QueueRow.UNCOUNTED);

    private static final TypeReference<Map<String, String>> ATTRIBUTES = new TypeReference<>() {};

    private final QueueSnapshotRepository repository;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    /**
     * What stands behind a subscription's counters.
     *
     * @param partitions how many partitions they add up
     * @param counted false when the system never gave the counter asked about. One that it left out of a read, such as after a
     *     broker restarted, may come back
     */
    public record Counted(int partitions, boolean counted) {}

    /** What stands behind a counter of each subscription, for those with several partitions or without a counter. */
    public Map<String, Counted> counted(UUID clusterId, String counter) {
        Map<String, Counted> out = new HashMap<>();
        jdbc.query(
                COUNTED,
                rs -> {
                    out.put(
                            rs.getString("subscription"),
                            new Counted(rs.getInt("partitions"), !rs.getBoolean("never")));
                },
                counter,
                clusterId,
                counter,
                clusterId);
        return out;
    }

    /** The reads in progress, by the clusters they are of. */
    private final ConcurrentMap<Set<UUID>, CompletableFuture<List<Totals>>> reading = new ConcurrentHashMap<>();

    /**
     * One subscription of a cluster, added up over its nodes: what a list is filtered and sorted by.
     *
     * @param path its path in the system's own terms, or null
     * @param backlog null when no node reported one
     */
    public record Totals(
            UUID clusterId,
            String destination,
            String subscription,
            String routingType,
            String kind,
            String path,
            Long backlog,
            long consumers,
            long inFlight,
            long scheduled) {}

    /**
     * Every subscription of the clusters, one small row each, however many nodes it is on. A list reads these, and
     * {@link #named} for the rows it shows: reading {@link #forCluster} for that costs what the whole cluster holds.
     */
    public List<Totals> totals(Collection<UUID> clusterIds) {
        if (clusterIds.isEmpty()) {
            return List.of();
        }
        // Whoever asks while the same clusters are being read gets that read: the rows are the same for everybody.
        CompletableFuture<List<Totals>> mine = new CompletableFuture<>();
        Set<UUID> key = Set.copyOf(clusterIds);
        CompletableFuture<List<Totals>> running = reading.putIfAbsent(key, mine);
        if (running != null) {
            try {
                return running.join();
            } catch (CompletionException e) {
                return readTotals(clusterIds); // the other reader's failure may be its own, such as an interrupt
            }
        }
        try {
            List<Totals> totals = readTotals(clusterIds);
            mine.complete(totals);
            return totals;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            reading.remove(key, mine);
        }
    }

    private List<Totals> readTotals(Collection<UUID> clusterIds) {
        return jdbc.query(
                TOTALS,
                (rs, _) -> new Totals(
                        rs.getObject("cluster_id", UUID.class),
                        rs.getString("destination"),
                        rs.getString("subscription"),
                        rs.getString("routing"),
                        rs.getString("kind"),
                        rs.getString("path"),
                        rs.getObject("backlog", Long.class),
                        rs.getLong("consumers"),
                        rs.getLong("in_flight"),
                        rs.getLong("scheduled")),
                (Object) clusterIds.toArray(UUID[]::new));
    }

    /** The named queues on every one of the cluster's nodes given. */
    @Transactional(readOnly = true)
    public List<QueueSnapshot> named(Collection<UUID> nodeIds, Collection<String> names) {
        return nodeIds.isEmpty() || names.isEmpty()
                ? List.of()
                : repository.findByNodeIdInAndQueueNameIn(nodeIds, names).stream()
                        .map(QueueSnapshots::toSnapshot)
                        .toList();
    }

    /** Every queue on every node of a cluster. */
    @Transactional(readOnly = true)
    public List<QueueSnapshot> forCluster(UUID clusterId) {
        return rows(OF_CLUSTER, clusterId);
    }

    /** Every queue on one node. */
    @Transactional(readOnly = true)
    public List<QueueSnapshot> forNode(UUID nodeId) {
        return rows(OF_NODE, nodeId);
    }

    /**
     * Read as plain rows: a large cluster has tens of thousands, and as entities each costs a managed copy and a parse of
     * its attributes, which most of them share.
     */
    private List<QueueSnapshot> rows(String statement, UUID id) {
        Map<String, Map<String, String>> parsed = new HashMap<>();
        return jdbc.query(
                statement,
                (rs, _) -> {
                    Map<String, String> attributes = parsed.computeIfAbsent(
                            rs.getString("native_attributes"), json -> Map.copyOf(mapper.readValue(json, ATTRIBUTES)));
                    return new QueueSnapshot(
                            rs.getObject("cluster_id", UUID.class),
                            rs.getObject("node_id", UUID.class),
                            rs.getString("subscription"),
                            rs.getString("destination"),
                            attributes.get(QueueRow.ROUTING_TYPE),
                            rs.getBoolean("durable"),
                            rs.getBoolean("paused"),
                            rs.getTimestamp("ts").toInstant(),
                            rs.getObject("backlog", Long.class),
                            rs.getLong("consumer_count"),
                            rs.getLong("in_flight"),
                            rs.getLong("scheduled"),
                            rs.getLong("enqueued"),
                            rs.getLong("acknowledged"),
                            rs.getLong("expired"),
                            rs.getString("kind"),
                            attributes);
                },
                id);
    }

    /** The distinct addresses the cluster's queues are bound to. */
    @Transactional(readOnly = true)
    public List<String> addresses(UUID clusterId) {
        return repository.findDistinctAddressesByClusterId(clusterId);
    }

    private static QueueSnapshot toSnapshot(QueueSnapshotEntity e) {
        return new QueueSnapshot(
                e.getClusterId(),
                e.getNodeId(),
                e.getQueueName(),
                e.getAddress(),
                e.getRoutingType(),
                e.isDurable(),
                e.isPaused(),
                e.getTs(),
                e.getMessageCount(),
                e.getConsumerCount(),
                e.getDeliveringCount(),
                e.getScheduledCount(),
                e.getMessagesAdded(),
                e.getMessagesAcked(),
                e.getMessagesExpired(),
                e.getKind(),
                e.getNativeAttributes());
    }
}
