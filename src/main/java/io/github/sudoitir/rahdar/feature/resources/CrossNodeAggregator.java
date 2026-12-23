package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.resources.ResourceViewMapper.SubscriptionKey;
import io.github.sudoitir.rahdar.feature.resources.ResourceViewMapper.SubscriptionKinds;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkView;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterLookup;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots.Totals;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks.Mark;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Builds the cross-node queue grid from {@code subscription_snapshot} (ADR-0017). A
 * primary and its synced backup share a NodeID and are one logical node; the
 * scrape only ever writes the live endpoint's rows, so there is no double count.
 * A node whose last sweep is stale keeps its last numbers, flagged — never
 * dropped.
 */
@Service
@RequiredArgsConstructor
public class CrossNodeAggregator {

    private final QueueSnapshots snapshots;
    private final ClusterDirectory nodes;
    private final ResourceViewMapper mapper;
    private final ScrapeCadence cadence;
    private final ClusterAccessGuard clusterAccess;
    private final PermissionResolver permissions;
    private final TeamIndex teams;
    private final ClusterKinds clusterKinds;
    private final ObjectProvider<DeadLetterLookup> deadLetterLookup;
    private final ListGaps gaps;
    private final QuietMarks quietMarks;

    /** One subscription the caller may read, with what a list is filtered and sorted by. */
    record Listed(String name, Totals totals) {

        boolean matches(ResourceQuery query) {
            return query.matches(name) || query.matches(totals.destination());
        }

        /** Whether it is among the marked, or among the others; null asks for all. */
        boolean marked(Boolean marked, Map<String, Mark> marks) {
            return marked == null || marked == marks.containsKey(totals.subscription());
        }

        QuietMarkView markOf(Map<String, Mark> marks) {
            return QuietMarkView.of(marks.get(totals.subscription()));
        }
    }

    /** @param marked true for the subscriptions an operator marked, false for the others, null for all */
    public PagedView<SubscriptionView> subscriptions(UUID clusterId, ResourceQuery query, Boolean marked) {
        List<Listed> readableRows = listed(List.of(clusterId));
        Map<String, Mark> marks = quietMarks.of(clusterId);
        List<Listed> rows = readableRows.stream()
                .filter(row -> row.matches(query) && row.marked(marked, marks))
                .toList();
        PagedView<Listed> page = query.paginate(rows, comparatorFor(query.sortField()));
        List<SubscriptionView> views = new ArrayList<>();
        views(clusterId, page.data()).forEach((row, view) -> views.add(view.withQuietMark(row.markOf(marks))));
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.SUBSCRIPTION);
        DeadLetterLookup deadLetterQueues = deadLetterLookup.getIfAvailable();
        DeadLetterLookup.Lookup deadLetters = deadLetterQueues == null ? null : deadLetterQueues.of(clusterId);
        return new PagedView<>(
                views.stream()
                        .map(v -> v.withAccess(
                                readable.allowedActions(v.name()),
                                teams.ownerTeamOf(clusterId, ResourceRef.subscription(v.name()))
                                        .orElse(null),
                                deadLetters == null
                                        ? null
                                        : deadLetters
                                                .deadLetter(v.name(), v.destinationName())
                                                .orElse(null)))
                        .toList(),
                page.page(),
                page.pageSize(),
                page.count(),
                page.hasNext(),
                gaps(clusterId));
    }

    /** Why the cluster's subscriptions may be more than are listed, for every list that is made of them. */
    public List<ListGap> gaps(UUID clusterId) {
        return gaps.of(clusterId, ResourceClass.SUBSCRIPTION.name(), missing(clusterId, nodes.nodes(clusterId)));
    }

    /** {@link #gaps(UUID)} of each of the clusters, for as many reads as one takes. */
    Map<UUID, List<ListGap>> gaps(Collection<UUID> clusterIds) {
        Map<UUID, List<ClusterNode>> byCluster =
                nodes.allNodes().stream().collect(Collectors.groupingBy(ClusterNode::getClusterId));
        Map<UUID, List<ListGap>> missing = new HashMap<>();
        clusterIds.forEach(id -> missing.put(id, missing(id, byCluster.getOrDefault(id, List.of()))));
        return gaps.of(missing, ResourceClass.SUBSCRIPTION.name());
    }

    /** The gaps of the nodes that were not read. */
    private List<ListGap> missing(UUID clusterId, List<ClusterNode> of) {
        return ListGaps.notRead(of, ListGaps.words(clusterKinds.registered(clusterId), ResourceClass.SUBSCRIPTION));
    }

    /**
     * Every subscription of the clusters that the caller may read, as small rows. A list filters, sorts and cuts these,
     * and builds the {@link #views} of the page alone, so that a page costs a page and not the cluster.
     */
    List<Listed> listed(Collection<UUID> clusterIds) {
        clusterIds.forEach(clusterAccess::requireVisible);
        Map<UUID, ResourceFilter> readable = new HashMap<>();
        Map<UUID, List<KindInfo>> kinds = new HashMap<>();
        Map<UUID, Optional<KindId>> subscriptionKinds = new HashMap<>();
        for (UUID id : clusterIds) {
            readable.put(id, permissions.filter(id, ResourceType.SUBSCRIPTION));
            kinds.put(id, clusterKinds.registered(id));
            subscriptionKinds.put(id, ResourceIds.firstKind(kinds.get(id), ResourceClass.SUBSCRIPTION));
        }
        return snapshots.totals(clusterIds).stream()
                .map(t -> new Listed(
                        ResourceViewMapper.nameOf(
                                kinds.get(t.clusterId()),
                                subscriptionKinds.get(t.clusterId()).orElse(null),
                                t),
                        t))
                .filter(row -> readable.get(row.totals().clusterId()).readable(row.name()))
                .toList();
    }

    /** The views of some of a cluster's subscriptions, in their order; one that has gone since is left out. */
    Map<Listed, SubscriptionView> views(UUID clusterId, List<Listed> page) {
        List<UUID> nodeIds =
                nodes.nodes(clusterId).stream().map(ClusterNode::getId).toList();
        List<String> names =
                page.stream().map(row -> row.totals().subscription()).distinct().toList();
        Map<SubscriptionKey, SubscriptionView> views = rolledUp(clusterId, snapshots.named(nodeIds, names));
        Map<Listed, SubscriptionView> out = new LinkedHashMap<>();
        for (Listed row : page) {
            Totals t = row.totals();
            SubscriptionView view = views.get(new SubscriptionKey(t.destination(), t.subscription(), t.routingType()));
            if (view != null) {
                out.put(row, view);
            }
        }
        return out;
    }

    /**
     * Every queue in the cluster that the caller may read, rolled up across nodes and unpaged, for a
     * caller acting on behalf of a user.
     *
     * <p>Exists because {@link ResourceQuery} caps a page at 500 rows, which is right for
     * a grid and wrong for a caller that must consider every queue before it can rank
     * them — a consumer-health verdict that skipped the 501st queue could omit the worst
     * one in the cluster and still look complete (ADR-0089).
     */
    public List<SubscriptionView> allQueues(UUID clusterId) {
        return accessibleQueues(clusterId, permissions.filter(clusterId, ResourceType.SUBSCRIPTION));
    }

    /** The cluster's queues that the caller may read, so a total never counts a hidden one. */
    private List<SubscriptionView> accessibleQueues(UUID clusterId, ResourceFilter readable) {
        clusterAccess.requireVisible(clusterId);
        return rolledUp(clusterId).stream()
                .filter(v -> readable.readable(v.name()))
                .toList();
    }

    /**
     * The same roll-up with no access check, for scheduled evaluation.
     *
     * <p>A scrape-driven job runs on its own thread with no authenticated principal, so a
     * permission check there does not protect anything — it simply fails, and
     * {@link ClusterAccessGuard} fails as a 404, which surfaces as "cluster does not
     * exist" about a cluster that plainly does. The alert conditions already read
     * {@code subscription_snapshot} unguarded for exactly this reason; this keeps the guard at
     * the request boundary, where there is a user to check, and off the scheduler path.
     *
     * <p><b>Never call this from a request path.</b> {@link #allQueues} is that entry point.
     */
    public List<SubscriptionView> rollUp(UUID clusterId) {
        return rolledUp(clusterId);
    }

    private List<SubscriptionView> rolledUp(UUID clusterId) {
        return List.copyOf(rolledUp(clusterId, snapshots.forCluster(clusterId)).values());
    }

    private Map<SubscriptionKey, SubscriptionView> rolledUp(UUID clusterId, List<QueueSnapshot> rows) {
        List<ClusterNode> nodeRows = nodes.nodes(clusterId);
        Map<UUID, String> nodeNames =
                nodeRows.stream().collect(Collectors.toMap(ClusterNode::getId, ClusterNode::getName));
        int nodesTotal = (int) nodeRows.stream()
                .map(CrossNodeAggregator::logicalKey)
                .distinct()
                .count();
        boolean clusterWide = ClusterKinds.readAsOne(nodeRows);
        Instant staleBefore = Instant.now().minus(cadence.staleAfter());

        // The kinds come from what the cluster registered, never from a broker connection, so this works for a reader
        // that has no caller and for a cluster nobody can reach.
        List<KindInfo> kinds = clusterKinds.registered(clusterId);
        KindId subscriptionKind =
                ResourceIds.firstKind(kinds, ResourceClass.SUBSCRIPTION).orElse(null);
        KindId destinationKind =
                ResourceIds.firstKind(kinds, ResourceClass.DESTINATION).orElse(null);
        Map<SubscriptionKey, List<QueueSnapshot>> byKey = rows.stream()
                .collect(Collectors.groupingBy(
                        s -> new SubscriptionKey(s.address(), s.queueName(), s.routingType()),
                        LinkedHashMap::new,
                        Collectors.toList()));

        Map<SubscriptionKey, SubscriptionView> views = new LinkedHashMap<>();
        byKey.forEach((key, onNodes) -> views.put(
                key,
                mapper.subscription(
                        key,
                        kinds,
                        new SubscriptionKinds(subscriptionKind, destinationKind),
                        onNodes,
                        nodeNames,
                        nodesTotal,
                        clusterWide,
                        staleBefore)));
        return views;
    }

    private static String logicalKey(ClusterNode n) {
        return n.getNativeNodeId() != null ? n.getNativeNodeId() : "id:" + n.getId();
    }

    /** A subscription without a destination sorts first. */
    static Comparator<Listed> comparatorFor(String field) {
        if (field == null) {
            return null;
        }
        return switch (field) {
            case "name" -> Comparator.comparing(Listed::name, String.CASE_INSENSITIVE_ORDER);
            case "destination", "address" ->
                Comparator.comparing(
                        row -> row.totals().destination(), Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER));
            // One the system did not give is below an empty one, as in Backlog.SHORTEST_FIRST.
            case "backlog", "depth" ->
                Comparator.comparing(row -> row.totals().backlog(), Comparator.nullsFirst(Comparator.naturalOrder()));
            case "consumers", "consumerCount" ->
                Comparator.comparingLong(row -> row.totals().consumers());
            case "delivering" -> Comparator.comparingLong(row -> row.totals().inFlight());
            case "scheduled" -> Comparator.comparingLong(row -> row.totals().scheduled());
            default -> null;
        };
    }
}
