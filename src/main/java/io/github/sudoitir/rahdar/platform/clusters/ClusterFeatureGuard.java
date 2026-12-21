package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Refuses, for the current user, what a cluster cannot do. A request to a cluster's own address is checked before it
 * reaches its controller; an operation run by its type names its cluster in its input, and is checked with this.
 */
@Component
@RequiredArgsConstructor
public class ClusterFeatureGuard {

    private final ClusterFeatureService features;
    private final ClusterAccessGuard access;
    private final BrokerSystems systems;

    /**
     * Refuses when the cluster's ledger says {@code feature} is unavailable. The cluster is first hidden from a caller
     * who may not see it, and one who may see it but not read its details is not given the reason.
     */
    public void require(UUID clusterId, String feature) {
        access.requireVisible(clusterId);
        features.require(clusterId, feature, access.holds(clusterId, Permissions.CLUSTER_READ));
    }

    /** Refuses a cluster that does not run {@code system}, as the addresses under that system's name do. */
    public void requireSystem(UUID clusterId, String system) {
        access.requireVisible(clusterId);
        if (!system.equals(systems.idOf(clusterId))) {
            throw new NotFoundException("Cluster " + clusterId + " does not run " + system + ".");
        }
    }
}
