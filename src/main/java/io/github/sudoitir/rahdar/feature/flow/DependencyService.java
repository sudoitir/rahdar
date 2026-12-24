package io.github.sudoitir.rahdar.feature.flow;

import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import io.github.sudoitir.rahdar.feature.flow.FarEnds.Address;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Client;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownClient;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownRoute;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Read;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Known;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Link;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Node;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Type;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.platform.broker.FlowSampler;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * What stops when something goes, and what something needs, across the clusters the caller may see. The map is made
 * from what the caller may read and nothing else, so a hidden name is never on it, nor counted, nor passed through.
 */
@Service
@RequiredArgsConstructor
public class DependencyService {

    /** The most clusters one answer reads; each may hold tens of thousands of connections. */
    static final int MAX_CLUSTERS = 25;

    /** The most things one answer lists. */
    static final int MAX_NODES = 500;

    public enum Direction {
        /** What gets its messages from the start. */
        AFTER,
        /** What the start gets its messages from. */
        BEFORE
    }

    /**
     * @param nodes nearest first, the start left out
     * @param links between the start and the nodes listed
     * @param cut whether there is more than was read or listed
     * @param hidden whether there is anything in the estate the caller may not read, so that there may be more
     * @param writersUnknown the clusters on the way whose system does not tell who writes
     * @param unread the clusters on the way with a node whose last read failed, was cut short or never took place
     */
    record Answer(
            Set<Node> start,
            List<Node> nodes,
            List<Link> links,
            boolean cut,
            boolean hidden,
            Set<UUID> writersUnknown,
            Set<UUID> unread) {}

    private final KnownLinks links;
    private final ClusterDirectory directory;
    private final PermissionResolver permissions;
    private final SystemExtensions extensions;
    private final TeamIndex teams;

    /** The answer for one application, destination or subscription; not found when the caller cannot read it. */
    Answer of(Node start, Direction direction) {
        return new Trail(direction).follow(start);
    }

    /** The answer for a whole cluster: everything on it, as far as the caller may read it, and who uses it. */
    Answer ofCluster(UUID clusterId, Direction direction) {
        return new Trail(direction).follow(clusterId);
    }

    /** One caller's one question. */
    private final class Trail {

        private final Direction direction;
        private final Set<UUID> visible = new LinkedHashSet<>();
        private final Map<UUID, Known> read = new LinkedHashMap<>();
        private final Map<UUID, List<KnownRoute>> between;
        private final FarEnds ends;
        private boolean cut;
        private final boolean hidden;

        Trail(Direction direction) {
            this.direction = direction;
            directory.clusters().stream()
                    .map(RegisteredCluster::getId)
                    .filter(permissions::canSeeCluster)
                    .forEach(visible::add);
            // Told from the caller's rights alone, so that it never tells whether something hidden is there.
            hidden = directory.clusters().size() > visible.size()
                    || visible.stream().anyMatch(id -> !readsAll(id));
            // Only the clusters the caller sees can be recognised: the far end of a link never tells of another one.
            ends = new FarEnds(directory.allNodes().stream()
                    .filter(n -> visible.contains(n.getClusterId()))
                    .flatMap(Trail::addresses)
                    .toList());
            between = links.linksBetweenClusters(visible).entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, e -> readableRoutes(e.getKey(), e.getValue())));
        }

        private static Stream<Address> addresses(ClusterNode node) {
            return node.getEndpoints().stream()
                    .filter(e -> e.plane() == Plane.DATA)
                    .map(e -> e.address().contains("://") ? e.address() : e.protocol() + "://" + e.address())
                    .map(url -> new Address(node.getClusterId(), url));
        }

        Answer follow(Node start) {
            if (start.clusterId() == null) {
                links.clustersOf(List.of(start.name()), visible).forEach(this::readIfRoom);
            } else {
                requireVisible(start.clusterId());
                readIfRoom(start.clusterId());
            }
            LinkMap map = map();
            if (map.linksFrom(start).isEmpty() && map.linksTo(start).isEmpty()) {
                throw new NotFoundException("dependency", start.name());
            }
            return follow(Set.of(start));
        }

        Answer follow(UUID clusterId) {
            requireVisible(clusterId);
            readIfRoom(clusterId);
            return follow(map().of(clusterId));
        }

        private Answer follow(Set<Node> start) {
            LinkMap map = map();
            Set<Node> reached = reach(map, start);
            // Each round reads the clusters the last one led to, until it leads to no new one.
            while (readMore(Stream.concat(start.stream(), reached.stream()).toList())) {
                map = map();
                reached = reach(map, start);
            }
            cut |= reached.size() > MAX_NODES;
            List<Node> listed = reached.stream().limit(MAX_NODES).toList();
            Set<Node> drawn = new HashSet<>(listed);
            drawn.addAll(start);
            List<Link> between = map.links().stream()
                    .filter(l -> drawn.contains(l.from()) && drawn.contains(l.to()))
                    .toList();
            Set<UUID> onTheWay = Stream.concat(drawn.stream().map(Node::clusterId), read.keySet().stream())
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            return new Answer(
                    start,
                    listed,
                    between,
                    cut,
                    hidden,
                    onTheWay.stream()
                            .filter(DependencyService.this::writersUnknown)
                            .collect(Collectors.toSet()),
                    onTheWay.stream().filter(DependencyService.this::unread).collect(Collectors.toSet()));
        }

        private Set<Node> reach(LinkMap map, Set<Node> start) {
            return direction == Direction.AFTER ? map.after(start) : map.before(start);
        }

        private boolean readMore(Collection<Node> nodes) {
            Set<String> applications = nodes.stream()
                    .filter(n -> n.type() == Type.APPLICATION && n.clusterId() == null)
                    .map(Node::name)
                    .collect(Collectors.toSet());
            Set<UUID> next = new LinkedHashSet<>(links.clustersOf(applications, visible));
            nodes.stream().map(Node::clusterId).filter(Objects::nonNull).forEach(next::add);
            next.removeAll(read.keySet());
            boolean more = false;
            for (UUID clusterId : next) {
                more |= readIfRoom(clusterId);
            }
            return more;
        }

        private boolean readIfRoom(UUID clusterId) {
            if (read.containsKey(clusterId)) {
                return false;
            }
            if (read.size() == MAX_CLUSTERS) {
                cut = true;
                return false;
            }
            ResourceFilter subscriptions = permissions.filter(clusterId, ResourceType.SUBSCRIPTION);
            ResourceFilter destinations = permissions.filter(clusterId, ResourceType.DESTINATION);
            List<KnownClient> clients = new ArrayList<>();
            for (KnownClient known : links.clients(clusterId)) {
                Client c = known.client();
                boolean subscription = subscriptions.readable(c.subscription());
                boolean destination = destinations.readable(c.destination());
                // A log's subscription carries the log's name, so it is shown only to a caller who may read both.
                boolean named = !destination && c.subscription().endsWith("/" + c.destination());
                if (c.subscription().isEmpty() ? destination : subscription && !named) {
                    clients.add(
                            destination || c.destination().isEmpty()
                                    ? known
                                    : new KnownClient(
                                            new Client(c.kind(), c.application(), "", c.subscription()),
                                            known.firstSeen(),
                                            known.lastSeen()));
                }
            }
            read.put(clusterId, new Known(clusterId, clients, readableRoutes(clusterId, links.routes(clusterId))));
            return true;
        }

        private LinkMap map() {
            Map<UUID, Known> all = new LinkedHashMap<>();
            between.forEach((id, routes) -> all.put(id, new Known(id, List.of(), routes)));
            all.putAll(read);
            return LinkMap.of(all.values(), ends);
        }

        private void requireVisible(UUID clusterId) {
            if (!visible.contains(clusterId)) {
                throw new NotFoundException("cluster", clusterId);
            }
        }
    }

    /** The routes whose both ends the caller may read; a link to another cluster only for who reads the whole one. */
    private List<KnownRoute> readableRoutes(UUID clusterId, Collection<KnownRoute> routes) {
        ResourceFilter subscriptions = permissions.filter(clusterId, ResourceType.SUBSCRIPTION);
        ResourceFilter destinations = permissions.filter(clusterId, ResourceType.DESTINATION);
        return routes.stream()
                .filter(r -> switch (r.kind()) {
                    case BINDING -> destinations.readable(r.source()) && subscriptions.readable(r.target());
                    case DIVERT, EXCHANGE_BINDING, DEAD_LETTER, EXPIRY ->
                        destinations.readable(r.source()) && destinations.readable(r.target());
                    case BRIDGE -> subscriptions.readable(r.source()) || destinations.readable(r.source());
                    case SHOVEL, FEDERATION, STORE_AND_FORWARD, TEMPORARY_QUEUE, QUEUE_FILTER ->
                        subscriptions.everything() && destinations.everything();
                })
                .toList();
    }

    private boolean readsAll(UUID clusterId) {
        return permissions.filter(clusterId, ResourceType.SUBSCRIPTION).everything()
                && permissions.filter(clusterId, ResourceType.DESTINATION).everything();
    }

    private boolean writersUnknown(UUID clusterId) {
        return extensions
                .forCluster(clusterId, FlowSampler.class)
                .map(s -> s.producersNote() != null)
                .orElse(true);
    }

    private boolean unread(UUID clusterId) {
        List<Read> reads = links.reads(clusterId);
        return reads.isEmpty() || reads.stream().anyMatch(r -> r.errorKind() != null || r.clientsCut());
    }

    /**
     * The answer as the API gives it.
     *
     * @param type what the question starts from; null asks for the whole cluster
     * @param namedBy what an application's name was taken from
     */
    public DependencyView view(StartType type, UUID clusterId, String name, NamedBy namedBy, Direction direction) {
        if (type == null) {
            if (clusterId == null) {
                throw new IllegalArgumentException("A cluster is needed when nothing on it is named.");
            }
            return view(ofCluster(clusterId, direction));
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("A name is needed.");
        }
        if (type != StartType.APPLICATION && clusterId == null) {
            throw new IllegalArgumentException("A cluster is needed for a destination or a subscription.");
        }
        By by = namedBy == null ? By.CLIENT_ID : By.valueOf(namedBy.name());
        if (type == StartType.APPLICATION && clusterId == null && by != By.CLIENT_ID && by != By.USER) {
            throw new IllegalArgumentException("A cluster is needed for an application known only by its host.");
        }
        Node start = type == StartType.APPLICATION
                ? LinkMap.application(clusterId, new ApplicationName(name, by))
                : new Node(Type.valueOf(type.name()), clusterId, name);
        return view(of(start, direction));
    }

    private DependencyView view(Answer answer) {
        Map<Node, Integer> ids = new LinkedHashMap<>();
        Stream.concat(answer.start().stream(), answer.nodes().stream()).forEach(n -> ids.putIfAbsent(n, ids.size()));
        Set<UUID> clusters = Stream.of(
                        ids.keySet().stream().map(Node::clusterId).filter(Objects::nonNull),
                        answer.writersUnknown().stream(),
                        answer.unread().stream())
                .flatMap(s -> s)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return new DependencyView(
                ids.entrySet().stream()
                        .map(e -> thing(e.getValue(), e.getKey(), answer.start().contains(e.getKey())))
                        .toList(),
                answer.links().stream()
                        .map(l -> new DependencyView.DependencyLink(
                                ids.get(l.from()),
                                ids.get(l.to()),
                                l.via() == null ? null : l.via().name()))
                        .toList(),
                directory.clusters().stream()
                        .filter(c -> clusters.contains(c.getId()))
                        .map(c -> new DependencyView.DependencyCluster(
                                c.getId(),
                                c.getName(),
                                answer.writersUnknown().contains(c.getId()),
                                answer.unread().contains(c.getId())))
                        .toList(),
                answer.cut(),
                answer.hidden());
    }

    private DependencyView.DependencyThing thing(int id, Node node, boolean start) {
        TeamRef owner =
                switch (node.type()) {
                    case DESTINATION ->
                        teams.ownerTeamOf(node.clusterId(), ResourceRef.destination(node.name()))
                                .orElse(null);
                    case SUBSCRIPTION ->
                        teams.ownerTeamOf(node.clusterId(), ResourceRef.subscription(node.name()))
                                .orElse(null);
                    case APPLICATION, ELSEWHERE -> null;
                };
        return new DependencyView.DependencyThing(
                id,
                node.type().name(),
                node.name(),
                node.namedBy() == null ? null : NamedBy.valueOf(node.namedBy().name()),
                node.clusterId(),
                owner,
                start);
    }

    /** What a question may start from. */
    public enum StartType {
        APPLICATION,
        DESTINATION,
        SUBSCRIPTION
    }

    /** What an application's name was taken from. */
    public enum NamedBy {
        CLIENT_ID,
        USER,
        HOST,
        NOTHING
    }
}
