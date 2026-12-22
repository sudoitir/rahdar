package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodePeer;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNode;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNodeState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Which nodes do not answer, and since when. A failed probe overwrites the time a node was last read, so the start of a
 * silence is what this replica saw: exact when it had just seen the node answer, a lower bound otherwise. In memory
 * only, like the start of a health level, and reset by a restart.
 */
final class NodeWatch {

    static final int MAX_SILENT = 20;

    /** A silence found this soon after an answer began, for an operator, when it was found. */
    static final Duration CLOSE = Duration.ofMinutes(1);

    /** Either the last time a node answered, or since when it has not. */
    private record Seen(Instant answered, Instant silent, SinceKind kind) {}

    private final ConcurrentMap<UUID, Map<UUID, Seen>> clusters = new ConcurrentHashMap<>();

    /** The cluster's silent nodes at {@code now}, by name, at most {@link #MAX_SILENT}. */
    List<SilentNode> observe(UUID clusterId, List<? extends ClusterNode> nodes, Instant now) {
        Map<UUID, Seen> seen = clusters.compute(clusterId, (_, before) -> {
            Map<UUID, Seen> after = new HashMap<>();
            for (ClusterNode node : nodes) {
                after.put(node.getId(), next(before == null ? null : before.get(node.getId()), node, now));
            }
            return Map.copyOf(after);
        });
        return nodes.stream()
                .filter(n -> !ClusterReach.answers(n))
                .sorted((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()))
                .limit(MAX_SILENT)
                .map(n -> silent(n, nodes, seen.get(n.getId())))
                .toList();
    }

    void retainOnly(Collection<UUID> registered) {
        clusters.keySet().retainAll(registered);
    }

    private static Seen next(Seen before, ClusterNode node, Instant now) {
        if (ClusterReach.answers(node)) {
            return new Seen(now, null, null);
        }
        if (before != null && before.silent() != null) {
            return before;
        }
        boolean witnessed = before != null && !before.answered().plus(CLOSE).isBefore(now);
        return new Seen(null, now, witnessed ? SinceKind.EXACT : SinceKind.FIRST_SEEN);
    }

    private static SilentNode silent(ClusterNode node, List<? extends ClusterNode> all, Seen seen) {
        SilentNodeState state = stateOf(node);
        boolean never = state == SilentNodeState.NEVER_ANSWERED;
        BrokerConnectionException.Kind kind = node.getLastErrorKind();
        // "Nothing answered" is the state itself, and is not said twice.
        String reason =
                kind == null || kind == BrokerConnectionException.Kind.UNREACHABLE ? null : kind.defaultMessage();
        List<NodePeer> peers = node.getNativeNodeId() == null
                ? List.of()
                : all.stream()
                        .filter(n -> !n.getId().equals(node.getId()))
                        .filter(n -> node.getNativeNodeId().equals(n.getNativeNodeId()))
                        .map(n -> new NodePeer(
                                n.getName(), ClusterReach.answers(n) && Boolean.TRUE.equals(n.getActive())))
                        .toList();
        return new SilentNode(
                node.getId(),
                node.getName(),
                state,
                never ? null : seen.silent(),
                never ? null : seen.kind(),
                reason,
                peers);
    }

    private static SilentNodeState stateOf(ClusterNode node) {
        BrokerConnectionException.Kind kind = node.getLastErrorKind();
        if (kind == BrokerConnectionException.Kind.CREDENTIALS_REJECTED
                || kind == BrokerConnectionException.Kind.NOT_AUTHORIZED) {
            return SilentNodeState.REFUSED;
        }
        return node.getObservedCycle() == null ? SilentNodeState.NEVER_ANSWERED : SilentNodeState.NO_ANSWER;
    }
}
