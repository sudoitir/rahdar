package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.Attributes;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The latest load a node reported in a scrape (its memory, store and temporary store against their limits), kept in
 * memory: the scrape and the alert evaluation run on the cluster's duty owner, and a restart refills it on the next
 * scrape. A node that did not answer is removed, so an alert never judges a reading the node no longer gives.
 */
@Component
public class NodeLoads {

    private final Map<UUID, Map<UUID, Attributes>> byCluster = new ConcurrentHashMap<>();

    /** Keeps what the node's description carried in this scrape. */
    public void record(UUID clusterId, UUID nodeId, Attributes attributes) {
        byCluster.computeIfAbsent(clusterId, id -> new ConcurrentHashMap<>()).put(nodeId, attributes);
    }

    /** Forgets the node's reading: it did not answer. */
    public void remove(UUID clusterId, UUID nodeId) {
        Map<UUID, Attributes> nodes = byCluster.get(clusterId);
        if (nodes != null) {
            nodes.remove(nodeId);
        }
    }

    /** The latest reading of each node of the cluster that gave one. */
    public Map<UUID, Attributes> latest(UUID clusterId) {
        return Map.copyOf(byCluster.getOrDefault(clusterId, Map.of()));
    }

    /** Drops everything held of a cluster that is removed. */
    public void forget(UUID clusterId) {
        byCluster.remove(clusterId);
    }
}
