package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.replica.BusResumed;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentRepository;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * A small in-memory {@code clusterId -> environmentId} map, so
 * {@link PermissionResolver} can walk cluster -> environment scope without a
 * query per permission check (design.md decision 3). The cluster set is tiny
 * and already fully resident in memory for the scrape scheduler; this mirrors
 * that assumption. Invalidated on any cluster write, on every replica.
 */
@Component
@RequiredArgsConstructor
public class ClusterEnvironmentIndex implements ScopeHierarchy {

    private final ClusterRepository clusters;
    private final EnvironmentRepository environments;
    private final RahdarBus bus;
    private volatile Map<UUID, UUID> index;

    /** Cluster id -> environment id (absent if the cluster has none, or does not exist). */
    @Override
    public UUID environmentOf(UUID clusterId) {
        return current().get(clusterId);
    }

    @Override
    public String clusterName(UUID clusterId) {
        return clusters.findById(clusterId).map(ClusterEntity::getName).orElse(null);
    }

    @Override
    public String environmentName(UUID environmentId) {
        return environments
                .findById(environmentId)
                .map(EnvironmentEntity::getName)
                .orElse(null);
    }

    /** The names of the given environments, by id; an id that is not registered has no entry. */
    public Map<UUID, String> environmentNames(Set<UUID> environmentIds) {
        if (environmentIds.isEmpty()) {
            return Map.of();
        }
        return environments.findAllById(environmentIds).stream()
                .collect(Collectors.toMap(EnvironmentEntity::getId, EnvironmentEntity::getName));
    }

    /** The cluster's name for a sentence an operator reads, or its id when it is not registered. */
    public String labelOf(UUID clusterId) {
        String name = clusterName(clusterId);
        return name != null ? name : String.valueOf(clusterId);
    }

    /**
     * Call after any create/update/delete that could change a cluster's environment. Drops the map
     * here at once, and on every replica (this one again) when the writing transaction commits.
     */
    public void invalidate() {
        index = null;
        bus.publish(new ReplicaSignal("env-index", ""));
    }

    @EventListener(condition = "#signal.kind() == 'env-index'")
    void onSignal(ReplicaSignal signal) {
        index = null;
    }

    /** The bus was down: a cluster may have moved environment in the gap. */
    @EventListener
    void onBusResumed(BusResumed resumed) {
        index = null;
    }

    private Map<UUID, UUID> current() {
        Map<UUID, UUID> snapshot = index;
        if (snapshot == null) {
            snapshot = new ConcurrentHashMap<>();
            for (ClusterEntity c : clusters.findAllByOrderByNameAsc()) {
                if (c.getEnvironmentId() != null) {
                    snapshot.put(c.getId(), c.getEnvironmentId());
                }
            }
            index = snapshot;
        }
        return snapshot;
    }
}
