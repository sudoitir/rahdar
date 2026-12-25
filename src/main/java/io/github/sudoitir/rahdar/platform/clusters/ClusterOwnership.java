package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ShutdownPhases;
import io.github.sudoitir.rahdar.kernel.replica.DrainStarted;
import io.github.sudoitir.rahdar.kernel.replica.HaProperties;
import io.github.sudoitir.rahdar.kernel.replica.LeaseRing;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Which replica runs a cluster's broker duties (ADR-0152, design D2): every cluster has one owner, which holds a row of
 * {@code cluster_lease}. How an owner is chosen, kept and fenced is {@link LeaseRing}.
 *
 * <p>{@link ClusterDutyAcquired} and {@link ClusterDutyReleased} are published locally, on the ownership thread, when
 * the set changes; a listener that blocks must hand its work off.
 */
@Component
public class ClusterOwnership implements SmartLifecycle {

    private static final LeaseRing.Table CLUSTERS = new LeaseRing.Table("cluster", "cluster_lease", "leases");

    private final LeaseRing ring;

    public ClusterOwnership(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions,
            ReplicaRegistry replicas,
            RahdarBus bus,
            HaProperties ha,
            ApplicationEventPublisher events) {
        this.ring = new LeaseRing(
                CLUSTERS,
                jdbc,
                transactions,
                replicas,
                bus,
                ha,
                ready -> _ -> ready,
                id -> events.publishEvent(new ClusterDutyAcquired(id)),
                id -> events.publishEvent(new ClusterDutyReleased(id)));
    }

    /** Whether this replica runs the cluster's duties now: it holds the lease and renewed it recently. */
    public boolean owns(UUID clusterId) {
        return ring.owns(clusterId);
    }

    /** The clusters {@link #owns} is true for. */
    public Set<UUID> owned() {
        return ring.owned();
    }

    void tick() {
        ring.tick();
    }

    @EventListener
    void onDrain(DrainStarted drain) {
        ring.release();
    }

    @EventListener
    void onSignal(ReplicaSignal signal) {
        ring.onSignal(signal);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onRegistered(ClusterRegistered registered) {
        ring.announce();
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
