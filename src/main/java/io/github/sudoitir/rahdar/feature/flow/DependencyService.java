package io.github.sudoitir.rahdar.feature.flow;

import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import io.github.sudoitir.rahdar.feature.flow.FarEnds.Address;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownClient;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownRoute;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Read;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Known;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Link;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Node;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Type;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.platform.broker.FlowSampler;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    /** The most things one answer lists, and as many again of a cluster that it starts from. */
    static final int MAX_NODES = 500;

    /** The most clusters read only to find that the caller may read no use of an application there. */
    static final int MAX_LOOKS = 100;

    /** The most links from addresses to the wildcards that cover them, per cluster. */
    static final int MAX_WILDCARDS = 50_000;

    /** The most links one answer lists. */
    static final int MAX_LINKS = 2_000;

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
     * @param hidden whether the caller's rights leave anything out, so that there may be more; not whether there is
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
    private final List<FlowSampler> samplers;
    private final TeamIndex teams;

    /** The answer for one application, destination or subscription; not found when the caller cannot read it. */
    Answer of(Node start, Direction direction, HeavyRequests.Run run) {
        return new Trail(direction, run).follow(start);
    }

    /** The answer for a whole cluster: everything on it, as far as the caller may read it. */
    Answer ofCluster(UUID clusterId, Direction direction, HeavyRequests.Run run) {
        return new Trail(direction, run).follow(clusterId);
    }

    /** One caller's one question. */
    private final class Trail {

        private final Direction direction;
        private final Set<UUID> visible = new LinkedHashSet<>();
        private final Map<UUID, Known> read = new LinkedHashMap<>();
        private final Map<UUID, List<KnownRoute>> between;
        private final Map<UUID, Boolean> readWhole = new HashMap<>();
        private final HeavyRequests.Run run;
        private final Set<String> asked = new HashSet<>();
        private int looks;
        private final FarEnds ends;
        private boolean cut;
        private final boolean hidden;

        Trail(Direction direction, HeavyRequests.Run run) {
            this.direction = direction;
            this.run = run;
            directory.clusters().stream()
                    .map(RegisteredCluster::getId)
                    .filter(permissions::canSeeCluster)
                    .forEach(visible::add);
            visible.forEach(id -> readWhole.put(id, readsAll(id)));
            // Told from the caller's rights alone, so that it never tells whether something hidden is there.
            hidden = !permissions.can(Permissions.SUBSCRIPTION_READ)
                    || !permissions.can(Permissions.DESTINATION_READ)
                    || readWhole.containsValue(false);
            // Every cluster's addresses, seen or not: one that two clusters share is certain for nobody. A match the
            // caller may not see ends as an unknown far end, because nothing on that cluster is readable.
            ends = new FarEnds(Stream.concat(directory.allNodes().stream().flatMap(Trail::addresses), registered())
                    .toList());
            // A link between clusters is shown only to who reads the whole cluster it is on.
            between = links.linksBetweenClusters(
                    visible.stream().filter(readWhole::get).toList());
            cut = between.values().stream().mapToInt(List::size).sum() == KnownLinks.MAX_LINKS_BETWEEN;
        }

        private Stream<Address> registered() {
            return samplers.stream()
                    .flatMap(s -> s.registeredAddresses().entrySet().stream())
                    .flatMap(e -> e.getValue().stream().map(url -> new Address(e.getKey(), url)));
        }

        private static Stream<Address> addresses(ClusterNode node) {
            return node.getEndpoints().stream()
                    .filter(e -> e.plane() == Plane.DATA)
                    .map(e -> e.address().contains("://") ? e.address() : e.protocol() + "://" + e.address())
                    .map(url -> new Address(node.getClusterId(), url));
        }

        Answer follow(Node asked) {
            if (asked.clusterId() == null) {
                readMore(Set.of(asked));
            } else {
                requireVisible(asked.clusterId());
                readIfRoom(asked.clusterId(), Set.of());
            }
            LinkMap map = map();
            return follow(
                    Set.of(Stream.of(asked, otherKind(asked))
                            .filter(map::has)
                            .findFirst()
                            .or(() -> Optional.of(asked).filter(this::readable))
                            .orElseThrow(() -> new NotFoundException("dependency", asked.name()))),
                    asked.clusterId());
        }

        /**
         * Whether a name that no client or route was seen to use may still be asked about: a queue nobody uses is an
         * answer too. Told from the caller's rights alone, never from whether the name exists.
         */
        private boolean readable(Node node) {
            return switch (node.type()) {
                case DESTINATION, SUBSCRIPTION ->
                    !FlowGraphService.captureOwned(node.name())
                            && permissions
                                    .filter(node.clusterId(), resourceType(node.type()))
                                    .readable(node.name());
                case APPLICATION, ELSEWHERE -> false;
            };
        }

        private static ResourceType resourceType(Type type) {
            return type == Type.SUBSCRIPTION ? ResourceType.SUBSCRIPTION : ResourceType.DESTINATION;
        }

        /** The far end of a link does not always tell a queue from an exchange, so either name finds it. */
        private static Node otherKind(Node node) {
            return switch (node.type()) {
                case DESTINATION -> new Node(Type.SUBSCRIPTION, node.clusterId(), node.name());
                case SUBSCRIPTION -> new Node(Type.DESTINATION, node.clusterId(), node.name());
                case APPLICATION, ELSEWHERE -> node;
            };
        }

        Answer follow(UUID clusterId) {
            requireVisible(clusterId);
            readIfRoom(clusterId, Set.of());
            return follow(map().of(clusterId), clusterId);
        }

        private Answer follow(Set<Node> start, UUID asked) {
            LinkMap map = map();
            Set<Node> reached = reach(map, start);
            // Each round reads the clusters the last one led to, until it leads to no new one.
            while (readMore(Stream.concat(start.stream(), reached.stream()).toList())) {
                map = map();
                reached = reach(map, start);
            }
            cut |= start.size() > MAX_NODES || reached.size() > MAX_NODES;
            Set<Node> from = start.stream().limit(MAX_NODES).collect(Collectors.toCollection(LinkedHashSet::new));
            List<Node> listed = reached.stream().limit(MAX_NODES).toList();
            Set<Node> drawn = new LinkedHashSet<>(from);
            drawn.addAll(listed);
            List<Link> drawnLinks = map.links().stream()
                    .filter(l -> drawn.contains(l.from()) && drawn.contains(l.to()))
                    .limit(MAX_LINKS + 1L)
                    .toList();
            cut |= drawnLinks.size() > MAX_LINKS;
            // Only what is listed is spoken of: a cluster that was read for nothing would tell of a hidden use.
            Set<UUID> onTheWay = drawn.stream()
                    .map(Node::clusterId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            // The one asked about was named by the caller, and is told of when nothing on it was read.
            if (asked != null) {
                onTheWay.add(asked);
            }
            return new Answer(
                    from,
                    listed,
                    drawnLinks.stream().limit(MAX_LINKS).toList(),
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
                    .filter(asked::add)
                    .collect(Collectors.toSet());
            boolean more = false;
            for (Node n : nodes) {
                if (n.clusterId() != null) {
                    more |= readIfRoom(n.clusterId(), Set.of());
                }
            }
            for (UUID clusterId : links.clustersOf(applications, visible)) {
                more |= readIfRoom(clusterId, applications);
            }
            return more;
        }

        /**
         * Reads a cluster once, while there is time and room.
         *
         * @param applications why it is read; empty when the trail is on it already. One where the caller may read none
         *     of their uses is dropped again and never makes the answer {@code cut}, which would tell of it.
         */
        private boolean readIfRoom(UUID clusterId, Set<String> applications) {
            if (read.containsKey(clusterId)) {
                return false;
            }
            if (!run.timeLeft().isPositive()) {
                cut = true;
                return false;
            }
            boolean full = read.size() == MAX_CLUSTERS;
            if (applications.isEmpty() ? full : looks == MAX_LOOKS) {
                cut |= full;
                return false;
            }
            ReadableClients readable = ReadableClients.on(clusterId, permissions);
            List<KnownClient> clients = links.clients(clusterId).stream()
                    .flatMap(k -> readable.read(k.client()).stream()
                            .map(c -> new KnownClient(c, k.firstSeen(), k.lastSeen())))
                    .toList();
            if (!applications.isEmpty()
                    && clients.stream()
                            .noneMatch(k -> applications.contains(
                                    k.client().application().name()))) {
                looks++;
                return false;
            }
            if (full) {
                cut = true;
                return false;
            }
            List<KnownRoute> routes = readableRoutes(clusterId, links.routes(clusterId));
            read.put(
                    clusterId,
                    new Known(clusterId, clients, routes, lastRead(clusterId), wildcards(clusterId, clients, routes)));
            return true;
        }

        private List<Link> wildcards(UUID clusterId, List<KnownClient> clients, List<KnownRoute> routes) {
            if (!extensions
                    .forCluster(clusterId, FlowSampler.class)
                    .map(FlowSampler::wildcardAddresses)
                    .orElse(false)) {
                return List.of();
            }
            List<Link> found = LinkMap.wildcards(
                    clusterId,
                    clients,
                    routes,
                    MAX_WILDCARDS,
                    () -> run.timeLeft().isPositive());
            cut |= found.size() == MAX_WILDCARDS || !run.timeLeft().isPositive();
            return found;
        }

        /** The time of the last good read. A cluster with links to others answers as one, whichever node is asked. */
        private Instant lastRead(UUID clusterId) {
            return links.reads(clusterId).stream()
                    .filter(r -> r.errorKind() == null)
                    .map(Read::at)
                    .max(Comparator.naturalOrder())
                    .orElse(null);
        }

        private LinkMap map() {
            Map<UUID, Known> all = new LinkedHashMap<>();
            between.forEach((id, routes) -> all.put(id, new Known(id, List.of(), routes, lastRead(id), List.of())));
            all.putAll(read);
            return LinkMap.of(
                    all.values(),
                    ends,
                    (type, clusterId, name) -> visible.contains(clusterId)
                            && permissions.filter(clusterId, resourceType(type)).readable(name));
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
                .filter(r -> !FlowGraphService.captureOwned(r.name())
                        && !FlowGraphService.captureOwned(r.source())
                        && !FlowGraphService.captureOwned(r.target()))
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
    public DependencyView view(
            StartType type, UUID clusterId, String name, NamedBy namedBy, Direction direction, HeavyRequests.Run run) {
        if (type == null) {
            if (clusterId == null) {
                throw new IllegalArgumentException("A cluster is needed when nothing on it is named.");
            }
            return view(ofCluster(clusterId, direction, run));
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("A name is needed.");
        }
        if (type != StartType.APPLICATION && clusterId == null) {
            throw new IllegalArgumentException("A cluster is needed for a destination or a subscription.");
        }
        By by = namedBy == null ? By.CLIENT_ID : By.valueOf(namedBy.name());
        if (type == StartType.APPLICATION && clusterId == null && !LinkMap.everywhere(new ApplicationName(name, by))) {
            throw new IllegalArgumentException(
                    "A cluster is needed for an application without a client id of its own.");
        }
        Node start = type == StartType.APPLICATION
                ? LinkMap.application(clusterId, new ApplicationName(name, by))
                : new Node(Type.valueOf(type.name()), clusterId, name);
        return view(of(start, direction, run));
    }

    private DependencyView view(Answer answer) {
        Map<Node, Integer> ids = new LinkedHashMap<>();
        Stream.concat(answer.start().stream(), answer.nodes().stream()).forEach(n -> ids.putIfAbsent(n, ids.size()));
        Set<UUID> clusters = ids.keySet().stream()
                .map(Node::clusterId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        clusters.addAll(answer.writersUnknown());
        clusters.addAll(answer.unread());
        return new DependencyView(
                ids.entrySet().stream()
                        .map(e -> thing(e.getValue(), e.getKey(), answer.start().contains(e.getKey())))
                        .toList(),
                answer.links().stream()
                        .map(l -> new DependencyView.DependencyLink(ids.get(l.from()), ids.get(l.to()), l.via()))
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
