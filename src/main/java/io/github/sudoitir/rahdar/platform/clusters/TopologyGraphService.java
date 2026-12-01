package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource.Viewer;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * The topology of any cluster, for the screen and the MCP tool alike: access to the cluster, one heavy-read permit,
 * the cluster's system's source, and the names the caller may not read held back (ADR-0233 superseded by the
 * neutral topology).
 */
@Service
@RequiredArgsConstructor
public class TopologyGraphService {

    /** A system's read may walk every partition, so a few at once per user, the database's 30 s. */
    static final HeavyRequests.Endpoint TOPOLOGY_GRAPH =
            new HeavyRequests.Endpoint("topology graph reads", 4, Duration.ofSeconds(30), Integer.MAX_VALUE);

    private final ClusterAccessGuard access;
    private final ActorResolver actors;
    private final HeavyRequests heavy;
    /** Looked up when asked, so a module slice that never draws a topology boots without the broker extensions. */
    private final ObjectProvider<SystemExtensions> extensions;

    /**
     * @throws ConflictException when the cluster's system draws no topology
     */
    public TopologyGraphView graph(UUID clusterId) {
        access.requireCluster(clusterId, Permissions.CLUSTER_READ);
        TopologyGraphSource source = extensions.getObject().require(clusterId, TopologyGraphSource.class);
        Viewer viewer = new Viewer(access.holds(clusterId, Permissions.DESTINATION_READ));
        return heavy.run(TOPOLOGY_GRAPH, actors.resolve().displayName(), _ -> source.graph(clusterId, viewer));
    }
}
