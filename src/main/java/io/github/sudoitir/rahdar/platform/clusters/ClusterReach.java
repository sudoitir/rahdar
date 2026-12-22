package io.github.sudoitir.rahdar.platform.clusters;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Whether Rahdar reaches a cluster's brokers, read from the stored node rows and never from a broker (ADR-0238). A
 * node answers when its last probe succeeded; it has been contacted once any probe of it succeeded.
 *
 * @param state which of the four states the nodes add up to
 * @param lastSeenAt the latest time an answering node was read; null when no node answers now, because a failed probe
 *     replaces the stored time with its own
 * @param nodes how many nodes are registered
 * @param reachable how many of them answer now
 */
public record ClusterReach(ReachState state, Instant lastSeenAt, int nodes, int reachable) {

    /** What a cluster's nodes add up to. */
    public enum ReachState {
        /** No node was ever seen. */
        NEVER_CONTACTED,
        /** Nodes were seen, and none answers now. */
        UNREACHABLE,
        /** Some nodes do not answer. */
        PARTIAL,
        /** Every node answers. */
        REACHABLE
    }

    /** The state of a cluster of these nodes. A cluster with no node row was never contacted. */
    public static ClusterReach of(List<? extends ClusterNode> nodes) {
        boolean contacted = nodes.stream().anyMatch(n -> n.getObservedCycle() != null);
        if (!contacted) {
            return new ClusterReach(ReachState.NEVER_CONTACTED, null, nodes.size(), 0);
        }
        List<? extends ClusterNode> answering =
                nodes.stream().filter(ClusterReach::answers).toList();
        Instant seen = answering.stream()
                .map(ClusterNode::getLastSeenAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        ReachState state = answering.isEmpty()
                ? ReachState.UNREACHABLE
                : answering.size() < nodes.size() ? ReachState.PARTIAL : ReachState.REACHABLE;
        return new ClusterReach(state, seen, nodes.size(), answering.size());
    }

    /** Whether the node answered the last probe of it. */
    public static boolean answers(ClusterNode node) {
        return node.getObservedCycle() != null && node.getLastError() == null;
    }
}
