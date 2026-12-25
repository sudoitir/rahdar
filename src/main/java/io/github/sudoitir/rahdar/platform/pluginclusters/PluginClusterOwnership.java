package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.core.ShutdownPhases;
import io.github.sudoitir.rahdar.kernel.replica.DrainStarted;
import io.github.sudoitir.rahdar.kernel.replica.HaProperties;
import io.github.sudoitir.rahdar.kernel.replica.LeaseRing;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterStore.Registration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Which replica looks after a plugin's cluster: one of those on which the plugin runs. When it runs on none, as when it is
 * turned off, nobody does.
 */
@Component
class PluginClusterOwnership implements SmartLifecycle {

    private static final LeaseRing.Table CLUSTERS =
            new LeaseRing.Table("plugin_cluster", "plugin_cluster_lease", "plugin-cluster-leases");

    private final PluginClusterStore store;
    private final ServedKinds kinds;
    private final ReplicaRegistry replicas;
    private final LeaseRing ring;

    PluginClusterOwnership(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions,
            ReplicaRegistry replicas,
            RahdarBus bus,
            HaProperties ha,
            PluginClusterStore store,
            ServedKinds kinds) {
        this.store = store;
        this.kinds = kinds;
        this.replicas = replicas;
        this.ring = new LeaseRing(
                CLUSTERS,
                jdbc,
                transactions,
                replicas,
                bus,
                ha,
                this::serving,
                PluginClusterOwnership::ignore,
                PluginClusterOwnership::ignore);
    }

    /** The poller asks {@link #owned} every second, so nothing waits for the change. */
    private static void ignore(UUID clusterId) {}

    private Function<UUID, Set<UUID>> serving(Set<UUID> ready) {
        Map<UUID, Registration> registrations = store.registrations();
        Map<String, Set<UUID>> byKind = new HashMap<>();
        return id -> {
            Registration known = registrations.get(id);
            return known == null ? Set.of() : byKind.computeIfAbsent(known.kind(), k -> serving(k, ready));
        };
    }

    private Set<UUID> serving(String kind, Set<UUID> ready) {
        Set<UUID> able = new HashSet<>(replicas.having(ServedKinds.capability(kind)));
        able.retainAll(ready);
        // Of itself this replica knows, whatever it last recorded.
        if (kinds.current(kind).isPresent()) {
            able.add(replicas.id());
        } else {
            able.remove(replicas.id());
        }
        return able;
    }

    boolean owns(UUID clusterId) {
        return ring.owns(clusterId);
    }

    Set<UUID> owned() {
        return ring.owned();
    }

    void tick() {
        ring.tick();
    }

    /** A cluster was registered, and wants an owner soon. */
    void announce() {
        ring.announce();
    }

    @EventListener
    void onKindsChanged(ServedKinds.Changed changed) {
        ring.announce();
    }

    @EventListener
    void onDrain(DrainStarted drain) {
        ring.release();
    }

    @EventListener
    void onSignal(ReplicaSignal signal) {
        ring.onSignal(signal);
    }

    @Override
    public void start() {
        ring.start();
    }

    @Override
    public void stop() {
        ring.stop();
    }

    @Override
    public boolean isRunning() {
        return ring.isRunning();
    }

    /** With the jobs: no tick after shutdown has stopped the work it would hand out. */
    @Override
    public int getPhase() {
        return ShutdownPhases.JOBS;
    }
}
