package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Why a cluster's lists may be shorter than the truth (ADR-0303): what its brokers leave out for the account, as the
 * owning replica last found it, and the nodes that the list itself could not read. Reading it calls no broker.
 */
@Component
@RequiredArgsConstructor
public class ListGaps {

    /** Told to an approver of a destructive change to a destination that readers the account cannot see may lose by. */
    public static final String READERS_NOTE =
            "The cluster's account may not see every group, so others than those named may be affected.";

    private static final String BACKUP = "BACKUP";

    private static final String REDACTED =
            "This list may be incomplete. Someone who may read this cluster's settings can see why.";

    private final ClusterFeatureStore store;
    private final ClusterAccessGuard access;

    /** The gaps of a list, by its resource class or kind id, as the caller may see them. */
    public List<ListGap> of(UUID clusterId, String list) {
        return of(clusterId, list, List.of());
    }

    /** As {@link #of(UUID, String)}, with what the read itself {@code seen}. */
    public List<ListGap> of(UUID clusterId, String list, List<ListGap> seen) {
        return shown(clusterId, store.gaps(clusterId), list, seen);
    }

    /** As {@link #of(UUID, String, List)} for the clusters that {@code seen} is of, in one read. */
    public Map<UUID, List<ListGap>> of(Map<UUID, List<ListGap>> seen, String list) {
        Map<UUID, List<Hidden>> stored = store.gaps(seen.keySet());
        Map<UUID, List<ListGap>> out = new HashMap<>();
        seen.forEach((id, gaps) -> out.put(id, shown(id, stored.getOrDefault(id, List.of()), list, gaps)));
        return out;
    }

    private List<ListGap> shown(UUID clusterId, List<Hidden> stored, String list, List<ListGap> seen) {
        List<ListGap> all =
                Stream.concat(seen.stream(), about(stored, list)).distinct().toList();
        if (all.isEmpty() || access.holds(clusterId, Permissions.CLUSTER_READ)) {
            return all;
        }
        // Hosts, names and commands describe the cluster's inside.
        return List.of(new ListGap(all.stream().anyMatch(ListGap::certain), REDACTED, null, null));
    }

    /** Whether the brokers were ever asked, with the account used now, what they leave out: without it, no gap is no proof. */
    public boolean known(UUID clusterId) {
        return store.gapsKnown(clusterId);
    }

    /** Whether the brokers may leave something out of the list, for a sentence that names nothing of the cluster. */
    public boolean any(UUID clusterId, String list) {
        return about(store.gaps(clusterId), list).findAny().isPresent();
    }

    private static Stream<ListGap> about(List<Hidden> stored, String list) {
        return stored.stream().filter(h -> h.lists().contains(list)).map(Hidden::gap);
    }

    /** The gap of a node that failed while others answered; {@code rows} is what it would have listed. */
    public static ListGap unread(String node, BrokerConnectionException failure, String rows) {
        return unread(node, failure.kind(), true, " Its " + rows + " are missing.");
    }

    private static ListGap unread(String node, BrokerConnectionException.Kind kind, boolean certain, String missing) {
        return switch (kind) {
            case CREDENTIALS_REJECTED, NOT_AUTHORIZED ->
                new ListGap(
                        certain,
                        node + " refused this account." + missing,
                        "The same rights on " + node + " as on the other nodes",
                        null);
            case UNREACHABLE -> new ListGap(certain, node + " did not answer." + missing, null, null);
            case THROTTLED ->
                new ListGap(certain, node + " was not asked, because its call limit is used up." + missing, null, null);
            case null, default -> new ListGap(certain, node + " could not be read." + missing, null, null);
        };
    }

    /** The gaps of every node that was not read, for a list that is made of what was last read of each. */
    public static List<ListGap> notRead(List<ClusterNode> nodes, String rows) {
        List<ListGap> gaps = new ArrayList<>(unmanaged(nodes, rows));
        gaps.addAll(unanswered(nodes, rows));
        return gaps;
    }

    /**
     * The gaps of the nodes whose last probe failed, for a list that shows what was last read of each. One that never
     * answered has no rows in it; one that did keeps its old rows, without what was created since. A backup that stands
     * by, a node known not to serve and one whose partner serves in its place leave nothing out.
     */
    public static List<ListGap> unanswered(List<ClusterNode> nodes, String rows) {
        List<ListGap> gaps = new ArrayList<>();
        for (ClusterNode node : nodes) {
            boolean read = node.getActive() != null;
            if (node.getManagementUrl() != null
                    && node.getLastError() != null
                    && !Boolean.FALSE.equals(node.getActive())
                    && (read || !BACKUP.equals(node.getHaDesignation()))
                    && !partnerServes(node, nodes)) {
                String missing = read
                        ? " Its " + rows + " created since then may be missing."
                        : " Its " + rows + " are missing.";
                gaps.add(unread(node.getName(), node.getLastErrorKind(), !read, missing));
            }
        }
        return gaps;
    }

    private static boolean partnerServes(ClusterNode node, List<ClusterNode> nodes) {
        return node.getNativeNodeId() != null
                && nodes.stream()
                        .anyMatch(n -> n != node
                                && n.getManagementUrl() != null
                                && n.getLastError() == null
                                && Boolean.TRUE.equals(n.getActive())
                                && node.getNativeNodeId().equals(n.getNativeNodeId()));
    }

    /**
     * The gaps of the nodes that cannot be asked, because an attempt found no management address for them. A backup, a
     * node known not to serve and one whose partner answers in its place leave nothing out, and a system whose nodes
     * have no such address is read as one.
     */
    public static List<ListGap> unmanaged(List<ClusterNode> nodes, String rows) {
        if (ClusterKinds.readAsOne(nodes)) {
            return List.of();
        }
        List<ListGap> gaps = new ArrayList<>();
        for (ClusterNode node : nodes) {
            if (node.getManagementUrl() == null
                    && node.getUrlProblem() != null
                    && !BACKUP.equals(node.getHaDesignation())
                    && !Boolean.FALSE.equals(node.getActive())
                    && !partnerAnswers(node, nodes)) {
                gaps.add(ListGap.missing(node.getName() + " has no management address. Its " + rows + " are missing."));
            }
        }
        return gaps;
    }

    private static boolean partnerAnswers(ClusterNode node, List<ClusterNode> nodes) {
        return node.getNativeNodeId() != null
                && nodes.stream()
                        .anyMatch(n -> n.getManagementUrl() != null
                                && !Boolean.FALSE.equals(n.getActive())
                                && node.getNativeNodeId().equals(n.getNativeNodeId()));
    }

    /** What the cluster calls the resources of a class, in the middle of a sentence: "queues", "topics". */
    public static String words(List<KindInfo> kinds, ResourceClass kind) {
        return kinds.stream()
                .filter(k -> k.resourceClass() == kind)
                .findFirst()
                .map(k -> k.label().plural())
                .orElse(kind.name() + "s")
                .toLowerCase(Locale.ROOT);
    }
}
