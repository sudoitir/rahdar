package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.replica.BusResumed;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.ClusterSource;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentRepository;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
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
    private final ObjectProvider<ClusterSource> others;
    private final AtomicLong changes = new AtomicLong();
    private volatile Map<UUID, UUID> index;

    /** Cluster id -> environment id (absent if the cluster has none, or does not exist). */
    @Override
    public UUID environmentOf(UUID clusterId) {
        return current().get(clusterId);
    }

    @Override
    public String clusterName(UUID clusterId) {
        return clusters.findById(clusterId)
                .map(ClusterEntity::getName)
                .or(() -> others.stream()
                        .map(source -> source.name(clusterId))
                        .filter(Objects::nonNull)
                        .findFirst())
                .orElse(null);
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
        forget();
        bus.publish(new ReplicaSignal("env-index", ""));
    }

    @EventListener(condition = "#signal.kind() == 'env-index'")
    void onSignal(ReplicaSignal signal) {
        forget();
    }

    /** The bus was down: a cluster may have moved environment in the gap. */
    @EventListener
    void onBusResumed(BusResumed resumed) {
        forget();
    }

    private synchronized void forget() {
        changes.incrementAndGet();
        index = null;
    }

    private Map<UUID, UUID> current() {
        Map<UUID, UUID> snapshot = index;
        if (snapshot != null) {
            return snapshot;
        }
        long before = changes.get();
        snapshot = read();
        keep(snapshot, before);
        return snapshot;
    }

    /** Not when something changed while it was read: it may hold what was before, and nothing would replace it. */
    private synchronized void keep(Map<UUID, UUID> snapshot, long before) {
        if (changes.get() == before) {
            index = snapshot;
        }
    }

    private Map<UUID, UUID> read() {
        Map<UUID, UUID> snapshot = new HashMap<>();
        for (ClusterEntity c : clusters.findAllByOrderByNameAsc()) {
            if (c.getEnvironmentId() != null) {
                snapshot.put(c.getId(), c.getEnvironmentId());
            }
        }
        for (ClusterSource.Known known :
                others.stream().flatMap(source -> source.clusters().stream()).toList()) {
            if (known.environmentId() != null) {
                snapshot.put(known.id(), known.environmentId());
            }
        }
        return Collections.unmodifiableMap(snapshot);
    }
}
