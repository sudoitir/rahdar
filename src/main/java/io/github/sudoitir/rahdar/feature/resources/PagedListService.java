package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.feature.resources.ResourceViewMapper.NodeRef;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.ChannelView;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.ConnectionView;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.ConsumerView;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DestinationView;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.ProducerView;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Outcome;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Live-through fan-out for the five point-in-time resource views (destinations,
 * consumers, channels, connections, producers) — ADR-0017.
 *
 * <p>One list per serving node (the whole list, never a page), read side by side and shared ({@link SharedLists}), rows tagged
 * with their logical node, then merged / filtered / sorted / paged in memory. A
 * node that errors contributes nothing and the page says so (ADR-0301) —
 * it is not an error unless <em>every</em> node failed, in which case the first
 * classified failure is rethrown for the UI to render (capability ledger +
 * {@code broker.xml} advice, non-negotiable #5).
 *
 * <p>A row the caller may not read is dropped before the text filter, the sort, the page and the count,
 * so a total never includes a hidden row. A consumer is read through its subscription and a producer through its
 * destination; a channel or connection is read by a caller who holds {@code connection:read} on the cluster,
 * and otherwise only through the consumers and producers they may read, and shows only those.
 */
@Service
@RequiredArgsConstructor
public class PagedListService {

    private final ClusterDirectory nodes;
    private final ResourceViewMapper mapper;
    private final ClusterAccessGuard clusterAccess;
    private final PermissionResolver permissions;
    private final TeamIndex teams;
    private final BrokerGateway gateway;
    private final ClusterKinds kinds;
    private final SharedLists shared;
    private final ListGaps gaps;

    /** How many nodes of a cluster are read at once for one list. */
    private static final int NODES_AT_ONCE = 8;

    public PagedView<DestinationView> destinations(UUID clusterId, ResourceQuery query) {
        clusterAccess.requireVisible(clusterId);
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.DESTINATION);
        Gathered<DestinationView> read = gather(clusterId, ResourceClass.DESTINATION, mapper::destination)
                .only(a -> readable.readable(a.name()));
        return page(clusterId, ResourceClass.DESTINATION, read, query, List.of(DestinationView::name), nameComparator())
                .map(a -> a.withAccess(
                        readable.allowedActions(a.name()),
                        teams.ownerTeamOf(clusterId, ResourceRef.destination(a.name()))
                                .orElse(null)));
    }

    public PagedView<ConsumerView> consumers(UUID clusterId, ResourceQuery query) {
        clusterAccess.requireVisible(clusterId);
        List<String> actions = connectionActions(clusterId);
        return page(
                        clusterId,
                        ResourceClass.CONSUMER,
                        readableConsumers(clusterId),
                        query,
                        // The fields other views link a consumer by: its subscription, and the channel it runs in.
                        List.of(ConsumerView::subscription, ConsumerView::channel),
                        Comparator.comparing(ConsumerView::subscription, nullSafe()))
                .map(c -> c.withAllowedActions(actions));
    }

    public PagedView<ChannelView> channels(UUID clusterId, ResourceQuery query) {
        clusterAccess.requireVisible(clusterId);
        List<String> actions = connectionActions(clusterId);
        return page(
                        clusterId,
                        ResourceClass.CHANNEL,
                        visibleChannels(clusterId),
                        query,
                        List.of(ChannelView::id, ChannelView::connection, ChannelView::user),
                        Comparator.comparing(ChannelView::id, nullSafe()))
                .map(s -> s.withAllowedActions(actions));
    }

    public PagedView<ConnectionView> connections(UUID clusterId, ResourceQuery query) {
        clusterAccess.requireVisible(clusterId);
        List<String> actions = connectionActions(clusterId);
        return page(
                        clusterId,
                        ResourceClass.CONNECTION,
                        visibleConnections(clusterId),
                        query,
                        // A flow client is named by its client id; a channel names its connection by id.
                        List.of(ConnectionView::remoteAddress, ConnectionView::clientId, ConnectionView::id),
                        Comparator.comparing(ConnectionView::remoteAddress, nullSafe()))
                .map(c -> c.withAllowedActions(actions));
    }

    public PagedView<ProducerView> producers(UUID clusterId, ResourceQuery query) {
        clusterAccess.requireVisible(clusterId);
        return page(
                clusterId,
                ResourceClass.PRODUCER,
                readableProducers(clusterId),
                query,
                List.of(ProducerView::destination, ProducerView::clientId, ProducerView::channel),
                Comparator.comparing(ProducerView::destination, nullSafe()));
    }

    // ---- what the caller may see ---------------------------------------------------------

    /** A consumer is seen through its subscription. */
    private Gathered<ConsumerView> readableConsumers(UUID clusterId) {
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.SUBSCRIPTION);
        return gather(clusterId, ResourceClass.CONSUMER, mapper::consumer)
                .only(c -> readable.readable(c.subscriptionName()));
    }

    /** A producer is seen through its destination. */
    private Gathered<ProducerView> readableProducers(UUID clusterId) {
        // A system with no producers (RabbitMQ) has none to see, which is not an error for a caller that lists
        // channels.
        if (!offers(gateway.cluster(clusterId), ResourceClass.PRODUCER)) {
            return new Gathered<>(List.of(), List.of());
        }
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.DESTINATION);
        return gather(clusterId, ResourceClass.PRODUCER, mapper::producer)
                .only(p -> readable.readable(p.destinationName()));
    }

    /**
     * A channel is seen by a caller who reads connections of the cluster, and otherwise only through the
     * consumers and producers of it that they may read, counting no others. A node that did not list those hides its
     * channels too.
     */
    private Gathered<ChannelView> visibleChannels(UUID clusterId) {
        Gathered<ChannelView> all = gather(clusterId, ResourceClass.CHANNEL, mapper::channel);
        if (permissions.can(clusterId, ResourcePermissions.CONNECTION_READ)) {
            return all;
        }
        Gathered<ConsumerView> readableConsumers = readableConsumers(clusterId);
        Gathered<ProducerView> readableProducers = readableProducers(clusterId);
        Map<ChannelKey, Long> consumers = readableConsumers.rows().stream()
                .collect(Collectors.groupingBy(c -> new ChannelKey(c.nodeId(), c.channel()), Collectors.counting()));
        Map<ChannelKey, Long> producers = readableProducers.rows().stream()
                .collect(Collectors.groupingBy(p -> new ChannelKey(p.nodeId(), p.channel()), Collectors.counting()));
        List<ChannelView> visible = all.rows().stream()
                .map(s -> {
                    ChannelKey key = new ChannelKey(s.nodeId(), s.id());
                    return s.trimmedTo(consumers.getOrDefault(key, 0L), producers.getOrDefault(key, 0L));
                })
                .filter(s -> s.consumerCount() + s.producerCount() > 0)
                .toList();
        return new Gathered<>(visible, all.gaps())
                .alsoShortOf(readableConsumers.gaps())
                .alsoShortOf(readableProducers.gaps());
    }

    /** A connection is seen by a caller who reads connections, and otherwise through the channels they see. */
    private Gathered<ConnectionView> visibleConnections(UUID clusterId) {
        Gathered<ConnectionView> all = gather(clusterId, ResourceClass.CONNECTION, mapper::connection);
        if (permissions.can(clusterId, ResourcePermissions.CONNECTION_READ)) {
            return all;
        }
        Gathered<ChannelView> visibleChannels = visibleChannels(clusterId);
        Map<ConnectionKey, Long> channels = visibleChannels.rows().stream()
                .collect(Collectors.groupingBy(
                        s -> new ConnectionKey(s.nodeId(), s.connection()), Collectors.counting()));
        List<ConnectionView> visible = all.rows().stream()
                .map(c -> c.trimmedTo(channels.getOrDefault(new ConnectionKey(c.nodeId(), c.id()), 0L)))
                .filter(c -> c.channelCount() > 0)
                .toList();
        return new Gathered<>(visible, all.gaps()).alsoShortOf(visibleChannels.gaps());
    }

    /** What a caller may do to a connection, a channel or a consumer's connection: it is a cluster-wide right. */
    private List<String> connectionActions(UUID clusterId) {
        return permissions.can(clusterId, ResourcePermissions.CONNECTION_CLOSE)
                ? List.of(ResourcePermissions.CONNECTION_CLOSE)
                : List.of();
    }

    private record ChannelKey(UUID nodeId, String channel) {}

    private record ConnectionKey(UUID nodeId, String connection) {}

    // ---- fan-out ---------------------------------------------------------------------------

    /** What the nodes that answered listed, and which did not. */
    private record Gathered<T>(List<T> rows, List<ListGap> gaps) {

        Gathered<T> only(Predicate<T> seen) {
            return new Gathered<>(rows.stream().filter(seen).toList(), gaps);
        }

        Gathered<T> alsoShortOf(List<ListGap> others) {
            return new Gathered<>(
                    rows, Stream.concat(gaps.stream(), others.stream()).toList());
        }
    }

    /**
     * The text filter, then sort, page and count, on rows the caller may already see, with why there may be more of
     * them, whatever the filter.
     */
    private <T> PagedView<T> page(
            UUID clusterId,
            ResourceClass kind,
            Gathered<T> visible,
            ResourceQuery query,
            List<Function<T, String>> filterFields,
            Comparator<T> comparator) {
        List<T> filtered = visible.rows().stream()
                .filter(row -> filterFields.stream().anyMatch(field -> query.matches(field.apply(row))))
                .toList();
        return query.paginate(filtered, comparator).withGaps(gaps.of(clusterId, kind.name(), visible.gaps()));
    }

    /** One listed resource of a node → its view. */
    @FunctionalInterface
    private interface RowMapper<T> {
        T map(Resource resource, NodeRef node, ClusterConnection connection);
    }

    /** Every node's rows of one kind, merged and tagged with their node; unfiltered, so never returned as is. */
    private <T> Gathered<T> gather(UUID clusterId, ResourceClass kind, RowMapper<T> rowMapper) {
        List<ClusterNode> servingNodes = servingManageableNodes(clusterId);
        boolean whole = false;
        if (servingNodes.isEmpty()) {
            // A system whose brokers have no management URL is read as one cluster, by the first of its stored
            // nodes; a system whose nodes have one and none answers is unreachable.
            List<ClusterNode> stored = nodes.nodes(clusterId);
            if (!kinds.readAsOne(clusterId)) {
                throw new BrokerConnectionException(
                        BrokerConnectionException.Kind.UNREACHABLE,
                        "This cluster has no reachable node with a management URL.");
            }
            servingNodes = List.of(stored.stream()
                    .min(Comparator.comparing(ClusterNode::getName))
                    .orElseThrow());
            whole = true;
        }
        ClusterConnection connection = gateway.cluster(clusterId);
        requireKind(connection, kind);
        List<T> merged = new ArrayList<>();
        String words = ListGaps.words(kinds.registered(clusterId), kind);
        List<ListGap> missing = new ArrayList<>(ListGaps.unmanaged(nodes.nodes(clusterId), words));
        boolean answered = false;
        BrokerConnectionException firstError = null;
        boolean wholeCluster = whole;
        for (Outcome<ClusterNode, List<Resource>> read : BoundedFanOut.run(
                servingNodes,
                NODES_AT_ONCE,
                null,
                new Token(),
                (node, _) -> shared.get(
                        new SharedLists.Key(clusterId, node.getId(), kind),
                        () -> list(clusterId, node, kind, wholeCluster)))) {
            if (read.done()) {
                NodeRef ref = new NodeRef(read.item().getId(), read.item().getName());
                read.value().forEach(resource -> merged.add(rowMapper.map(resource, ref, connection)));
                answered = true;
            } else if (read.failure() instanceof BrokerConnectionException e) {
                firstError = firstError == null ? e : firstError;
                missing.add(ListGaps.unread(read.item().getName(), e, words));
            } else if (read.failure() instanceof RuntimeException e) {
                throw e;
            } else if (read.failure() instanceof Error e) {
                throw e;
            } else {
                // Stopped halfway: what is there would look like the whole list.
                throw new IllegalStateException("The list of this cluster was interrupted.");
            }
        }
        if (!answered && firstError != null) {
            throw firstError;
        }
        return new Gathered<>(merged, missing);
    }

    /**
     * One node's whole list of one class, or the whole cluster's when the system is read as one, every page of it and
     * failing as Rahdar's broker exceptions.
     */
    private List<Resource> list(UUID clusterId, ClusterNode node, ResourceClass kind, boolean whole) {
        try {
            List<Resource> items = new ArrayList<>();
            Optional<String> next = Optional.empty();
            do {
                io.github.sudoitir.openbroker.model.ResourceQuery query =
                        io.github.sudoitir.openbroker.model.ResourceQuery.of(kind);
                if (!whole) {
                    query = query.in(Scope.node(BrokerGateway.idOf(node.getId())));
                }
                var page = gateway.cluster(clusterId)
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                items.addAll(page.items());
                next = page.continueToken();
            } while (next.isPresent());
            return items;
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    private static boolean offers(ClusterConnection connection, ResourceClass kind) {
        return connection.resources().kinds().stream().anyMatch(k -> k.resourceClass() == kind);
    }

    /** A system that has no kind of this class says so, as a conflict with its reason, never as an unreachable node. */
    private static void requireKind(ClusterConnection connection, ResourceClass kind) {
        if (!offers(connection, kind)) {
            throw new ConflictException(
                    BrokerProblems.UNAVAILABLE_ON_SYSTEM,
                    "This cluster's system has no " + kind.name().toLowerCase(Locale.ROOT) + " resources to list.");
        }
    }

    /** One manageable endpoint per NodeID — the active one when the pair reports one. */
    private List<ClusterNode> servingManageableNodes(UUID clusterId) {
        Map<String, ClusterNode> perNodeId = new LinkedHashMap<>();
        for (ClusterNode n : nodes.nodes(clusterId)) {
            if (n.getManagementUrl() == null) {
                continue;
            }
            String key = n.getNativeNodeId() != null ? n.getNativeNodeId() : "id:" + n.getId();
            perNodeId.merge(key, n, (kept, candidate) -> Boolean.TRUE.equals(candidate.getActive()) ? candidate : kept);
        }
        return List.copyOf(perNodeId.values());
    }

    private static Comparator<DestinationView> nameComparator() {
        return Comparator.comparing(DestinationView::name, nullSafe());
    }

    private static Comparator<String> nullSafe() {
        return Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER);
    }
}
