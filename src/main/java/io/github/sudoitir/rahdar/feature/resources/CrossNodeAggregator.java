package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.resources.ResourceViewMapper.SubscriptionKey;
import io.github.sudoitir.rahdar.feature.resources.ResourceViewMapper.SubscriptionKinds;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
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
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    public PagedView<SubscriptionView> subscriptions(UUID clusterId, ResourceQuery query) {
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.SUBSCRIPTION);
        List<SubscriptionView> rows = accessibleQueues(clusterId, readable).stream()
                .filter(v -> query.matches(v.name()) || query.matches(v.destinationName()))
                .toList();
        DeadLetterLookup deadLetterQueues = deadLetterLookup.getIfAvailable();
        DeadLetterLookup.Lookup deadLetters = deadLetterQueues == null ? null : deadLetterQueues.of(clusterId);
        return query.paginate(rows, comparatorFor(query.sortField()))
                .map(v -> v.withAccess(
                        readable.allowedActions(v.name()),
                        teams.ownerTeamOf(clusterId, ResourceRef.subscription(v.name()))
                                .orElse(null),
                        deadLetters == null
                                ? null
                                : deadLetters
                                        .deadLetter(v.name(), v.destinationName())
                                        .orElse(null)));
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
        Map<SubscriptionKey, List<QueueSnapshot>> byKey = snapshots.forCluster(clusterId).stream()
                .collect(Collectors.groupingBy(
                        s -> new SubscriptionKey(s.address(), s.queueName(), s.routingType()),
                        LinkedHashMap::new,
                        Collectors.toList()));

        return byKey.entrySet().stream()
                .map(e -> mapper.subscription(
                        e.getKey(),
                        kinds,
                        new SubscriptionKinds(subscriptionKind, destinationKind),
                        e.getValue(),
                        nodeNames,
                        nodesTotal,
                        clusterWide,
                        staleBefore))
                .toList();
    }

    private static String logicalKey(ClusterNode n) {
        return n.getNativeNodeId() != null ? n.getNativeNodeId() : "id:" + n.getId();
    }

    private static Comparator<SubscriptionView> comparatorFor(String field) {
        if (field == null) {
            return null;
        }
        return switch (field) {
            case "name" -> Comparator.comparing(SubscriptionView::name, String.CASE_INSENSITIVE_ORDER);
            case "destination", "address" ->
                Comparator.comparing(SubscriptionView::destinationName, String.CASE_INSENSITIVE_ORDER);
            case "depth", "backlog" -> Comparator.comparing(SubscriptionView::backlog, Backlog.SHORTEST_FIRST);
            case "consumers", "consumerCount" -> Comparator.comparingLong(SubscriptionView::totalConsumerCount);
            case "delivering" -> Comparator.comparingLong(SubscriptionView::totalDeliveringCount);
            case "scheduled" -> Comparator.comparingLong(SubscriptionView::totalScheduledCount);
            default -> null;
        };
    }
}
