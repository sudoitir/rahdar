package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.broker.SystemExtension;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import java.util.UUID;

/**
 * Draws one cluster of a system as the neutral topology picture. One bean per system module, found by the system it
 * serves like {@link ClusterRegistrar}; {@link TopologyGraphService} checks access, bounds the read and withholds what
 * the caller may not see.
 */
public interface TopologyGraphSource extends SystemExtension {

    /** What the caller who asked may see. */
    record Viewer(boolean topicNames) {}

    /** The cluster as it stands, read once. */
    TopologyGraphView graph(UUID clusterId, Viewer viewer);
}
