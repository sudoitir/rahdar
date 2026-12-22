package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.broker.SystemExtension;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Checks a cluster's configuration for the mistakes that are known to cost data or uptime on its system. It reads, in as
 * few requests as it can, and never writes.
 *
 * <p>Only what was read is judged. What could not be read is {@link SetupNotAssessed}, so that a missing finding is never
 * taken for a pass.
 */
public interface SetupChecks extends SystemExtension {

    /** The subject of a finding about the cluster as a whole; one about a node is {@code node:<id>}. */
    String CLUSTER = "cluster";

    /** Every code this system's checks can find, so that a reader can say how much was checked. */
    List<String> codes();

    /** Reads the cluster's nodes and judges them. A node that does not answer is reported, never thrown. */
    Reviewed review(UUID clusterId, List<ClusterNode> nodes);

    /**
     * What one review found.
     *
     * @param clusterEvaluated whether the checks that need the whole cluster could run
     * @param evaluated the subjects that were judged; a finding on one of them that is not repeated is fixed
     * @param skipped the codes that could not be judged this time, so that an earlier finding of theirs still stands
     * @param unread the nodes, topics or partitions that could not be read this time, by the name that evidence gives
     *     them. An earlier finding that names one of them still stands
     */
    record Reviewed(
            List<Node> nodes,
            List<SetupFinding> findings,
            List<SetupNotAssessed> notAssessed,
            boolean clusterEvaluated,
            Set<String> evaluated,
            Set<String> skipped,
            Set<String> unread) {}

    /** @param unread why the node was not reviewed, or null when it was */
    record Node(
            UUID id, String name, boolean live, @Nullable String unread) {

        public String subject() {
            return "node:" + id;
        }

        public boolean reviewed() {
            return unread == null;
        }
    }
}
