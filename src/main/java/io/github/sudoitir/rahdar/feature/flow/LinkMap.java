package io.github.sudoitir.rahdar.feature.flow;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Kind;
import io.github.sudoitir.rahdar.feature.flow.FarEnds.FarEnd;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.RouteKind;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Client;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownClient;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownRoute;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.web.util.UriUtils;

/**
 * Who depends on whom, following messages from the application that writes them to the one that reads them, through
 * destinations, subscriptions and links to other clusters. It holds only what it is given: a caller adds what the user
 * may read, so nothing hidden is in it to be counted or passed through.
 */
final class LinkMap {

    enum Type {
        APPLICATION,
        DESTINATION,
        SUBSCRIPTION,
        /** The far end of a link that is not known to be anything on a registered cluster. */
        ELSEWHERE
    }

    /**
     * One thing on the map.
     *
     * @param clusterId where it is; null for an application known on every cluster; for what is elsewhere,
     *     the cluster whose link leads there
     * @param namedBy what an application's name was taken from; null for anything else
     */
    record Node(Type type, UUID clusterId, String name, By namedBy) {

        Node(Type type, UUID clusterId, String name) {
            this(type, clusterId, name, null);
        }
    }

    /**
     * Messages go from {@code from} to {@code to}.
     *
     * @param via the kind of route that takes them there, or null for a client's own use
     */
    record Link(Node from, Node to, String via) {}

    /** An id needs a kind to be written; it is taken off again. */
    private static final KindId ANY_KIND = KindId.of("any.any");

    private final Map<Node, Set<Link>> out = new LinkedHashMap<>();
    private final Map<Node, Set<Link>> in = new LinkedHashMap<>();
    private final Set<Node> subscriptions = new HashSet<>();

    /** How the link from an address to a wildcard that covers it is called. */
    static final String WILDCARD = "WILDCARD";

    /** Names that client libraries give when the application gives none: sharing one says nothing. */
    private static final Set<String> LIBRARY_NAMES = Set.of("rabbitConnectionFactory", "rdkafka", "sarama");

    /**
     * What is known of one cluster.
     *
     * @param lastRead when it was last read, or null when that is not known: a route not seen since may be gone
     * @param wildcards from each address to the wildcards, such as {@code orders.#}, whose consumers get what is sent to it
     */
    record Known(
            UUID clusterId,
            Collection<KnownClient> clients,
            Collection<KnownRoute> routes,
            Instant lastRead,
            List<Link> wildcards) {}

    /** Whether the reader may read a destination or subscription of a cluster. */
    @FunctionalInterface
    interface Readable {
        boolean test(Type type, UUID clusterId, String name);
    }

    private static final String FEDERATION_NAME = "federation: ";

    /** A name on a cluster, whether a queue's or an exchange's. */
    private record At(UUID clusterId, String name) {}

    private final Set<At> federatedExchanges = new HashSet<>();
    private final Set<Node> destinations = new LinkedHashSet<>();
    private final FarEnds ends;
    private final Readable readable;

    private LinkMap(FarEnds ends, Readable readable) {
        this.ends = ends;
        this.readable = readable;
    }

    /**
     * The map of these clusters.
     *
     * @param ends finds the clusters their links lead to
     * @param readable what may be named on the cluster a link leads to; the clusters' own content is taken as given
     */
    static LinkMap of(Collection<Known> clusters, FarEnds ends, Readable readable) {
        LinkMap map = new LinkMap(ends, readable);
        // Queues first, on every cluster: a link names a queue and an exchange alike.
        for (Known k : clusters) {
            k.clients().forEach(c -> map.addQueue(k.clusterId(), c.client().subscription()));
            k.routes().stream()
                    .filter(r -> r.kind() == RouteKind.BINDING)
                    .forEach(r -> map.addQueue(k.clusterId(), r.target()));
        }
        for (Known k : clusters) {
            k.clients()
                    .forEach(c -> map.addDestination(k.clusterId(), c.client().destination()));
            k.routes().stream()
                    .filter(r -> r.kind() == RouteKind.BINDING || r.kind() == RouteKind.EXCHANGE_BINDING)
                    .forEach(r -> map.addDestination(k.clusterId(), r.source()));
        }
        map.findPlumbing(clusters);
        for (Known k : clusters) {
            k.clients().stream()
                    .map(KnownClient::client)
                    .filter(c -> !map.isPlumbing(k.clusterId(), c.subscription()))
                    .forEach(c -> map.addClient(k.clusterId(), c));
            k.routes().stream()
                    .filter(r ->
                            !map.isPlumbing(k.clusterId(), r.source()) && !map.isPlumbing(k.clusterId(), r.target()))
                    .forEach(r -> map.addRoute(k.clusterId(), r));
        }
        clusters.forEach(k -> k.wildcards().forEach(l -> map.link(l.from(), l.to(), l.via())));
        return map;
    }

    /**
     * Finds the exchange and the queue that RabbitMQ sets up by itself where an exchange is federated. The link is on
     * the map already, so these would tell of it twice. There is one such queue for each broker that takes the
     * exchange's messages, so they are left out only where as many clusters are known to take them now. Otherwise one
     * leads to a broker that is not registered, and they all stay as the only sign of it. A link's own reader of a
     * queue stays always: the readers of several brokers can have one name, so they cannot be counted.
     */
    private void findPlumbing(Collection<Known> clusters) {
        Map<At, Set<UUID>> takers = new HashMap<>();
        for (Known k : clusters) {
            for (KnownRoute r : k.routes()) {
                boolean gone = k.lastRead() != null && r.lastSeen().isBefore(k.lastRead());
                if (r.kind() == RouteKind.FEDERATION && !gone) {
                    end(k.clusterId(), r, r.source()).stream()
                            .filter(n -> n.type() == Type.DESTINATION)
                            .forEach(n -> takers.computeIfAbsent(new At(n.clusterId(), n.name()), x -> new HashSet<>())
                                    .add(k.clusterId()));
                }
            }
        }
        Map<At, Long> queues = subscriptions.stream()
                .filter(n -> federated(n.name()).isPresent())
                .collect(Collectors.groupingBy(
                        n -> new At(n.clusterId(), federated(n.name()).orElseThrow()), Collectors.counting()));
        queues.forEach((exchange, own) -> {
            if (takers.getOrDefault(exchange, Set.of()).size() >= own) {
                federatedExchanges.add(exchange);
            }
        });
    }

    private boolean isPlumbing(UUID clusterId, String name) {
        return federated(name)
                .filter(exchange -> federatedExchanges.contains(new At(clusterId, exchange)))
                .isPresent();
    }

    /** The exchange that a queue or exchange named {@code federation: orders -> rabbit@eu} serves, by its path. */
    static Optional<String> federated(String path) {
        int slash = path == null ? -1 : path.indexOf('/');
        if (slash < 0 || !path.startsWith("federation%3A", slash + 1)) {
            return Optional.empty();
        }
        String name = UriUtils.decode(path.substring(slash + 1), StandardCharsets.UTF_8);
        int arrow = name.lastIndexOf(" -> ");
        return arrow < FEDERATION_NAME.length() || !name.startsWith(FEDERATION_NAME)
                ? Optional.empty()
                : Optional.of(path(vhostOf(path), name.substring(FEDERATION_NAME.length(), arrow)));
    }

    private void addQueue(UUID clusterId, String name) {
        Node queue = node(Type.SUBSCRIPTION, clusterId, name);
        if (queue != null) {
            subscriptions.add(queue);
        }
    }

    private void addDestination(UUID clusterId, String name) {
        Node destination = node(Type.DESTINATION, clusterId, name);
        if (destination != null) {
            destinations.add(destination);
        }
    }

    /**
     * The links from a cluster's addresses to the wildcards that cover them. A broad wildcard is held against
     * every address, so this is asked once per cluster.
     *
     * @param limit the most links to give
     * @param go asked before each wildcard; false ends it
     */
    static List<Link> wildcards(
            UUID clusterId,
            Collection<KnownClient> clients,
            Collection<KnownRoute> routes,
            int limit,
            BooleanSupplier go) {
        NavigableMap<String, String[]> addresses = new TreeMap<>();
        Map<String, String[]> patterns = new LinkedHashMap<>();
        Stream.concat(
                        clients.stream().map(k -> k.client().destination()),
                        routes.stream()
                                .filter(r -> r.kind() == RouteKind.DIVERT || r.kind() == RouteKind.BRIDGE)
                                .flatMap(r -> r.kind() == RouteKind.DIVERT
                                        ? Stream.of(r.source(), r.target())
                                        : Stream.of(r.source())))
                .filter(name -> name != null && !name.isEmpty())
                .forEach(name -> (WildcardMatcher.isWildcard(name) ? patterns : addresses)
                        .computeIfAbsent(name, WildcardMatcher::words));
        List<Link> found = new ArrayList<>();
        match(clusterId, Type.DESTINATION, addresses, patterns, limit, go, found);
        // A queue that is read or written with no address before it (ActiveMQ Classic) takes wildcards itself.
        addresses.clear();
        patterns.clear();
        clients.stream()
                .map(KnownClient::client)
                .filter(c -> !c.subscription().isEmpty() && (c.destination().isEmpty() || c.kind() == Kind.PRODUCE))
                .map(Client::subscription)
                .forEach(name -> (WildcardMatcher.isWildcard(name) ? patterns : addresses)
                        .computeIfAbsent(name, WildcardMatcher::words));
        match(clusterId, Type.SUBSCRIPTION, addresses, patterns, limit, go, found);
        return found;
    }

    private static void match(
            UUID clusterId,
            Type type,
            NavigableMap<String, String[]> addresses,
            Map<String, String[]> patterns,
            int limit,
            BooleanSupplier go,
            List<Link> found) {
        for (var pattern : patterns.entrySet()) {
            if (!go.getAsBoolean()) {
                return;
            }
            Node wildcard = new Node(type, clusterId, pattern.getKey());
            String start = WildcardMatcher.fixedStart(pattern.getValue());
            // Only the addresses that begin as the wildcard does can match it.
            for (var address : addresses
                    .subMap(start, true, start + Character.MAX_VALUE, true)
                    .entrySet()) {
                if (WildcardMatcher.matches(pattern.getValue(), address.getValue())) {
                    if (found.size() == limit) {
                        return;
                    }
                    found.add(new Link(new Node(type, clusterId, address.getKey()), wildcard, WILDCARD));
                }
            }
        }
    }

    private void addClient(UUID clusterId, Client c) {
        Node application = application(clusterId, c.application());
        Node destination = node(Type.DESTINATION, clusterId, c.destination());
        Node subscription = node(Type.SUBSCRIPTION, clusterId, c.subscription());
        if (c.kind() == Kind.PRODUCE) {
            // Where a writer sends to a queue itself (ActiveMQ Classic), there is no destination before it.
            link(application, subscription == null ? destination : subscription, null);
            return;
        }
        link(destination, subscription, null);
        link(subscription == null ? destination : subscription, application, null);
    }

    private void addRoute(UUID clusterId, KnownRoute r) {
        switch (r.kind()) {
            case DIVERT, EXCHANGE_BINDING ->
                link(
                        node(Type.DESTINATION, clusterId, r.source()),
                        node(Type.DESTINATION, clusterId, r.target()),
                        r.kind().name());
            case BINDING ->
                link(
                        node(Type.DESTINATION, clusterId, r.source()),
                        node(Type.SUBSCRIPTION, clusterId, r.target()),
                        r.kind().name());
            // The broker names a bridge's connector, not the broker behind it.
            case BRIDGE -> {
                Node elsewhere = new Node(Type.ELSEWHERE, clusterId, label(r));
                local(clusterId, r.source())
                        .forEach(n -> link(n, elsewhere, r.kind().name()));
            }
            case SHOVEL, FEDERATION -> {
                List<Node> targets = end(clusterId, r, r.target());
                for (Node source : end(clusterId, r, r.source())) {
                    targets.forEach(target -> link(source, target, r.kind().name()));
                }
            }
            // A message that failed or expired is not what anyone waits for.
            case DEAD_LETTER, EXPIRY, STORE_AND_FORWARD, TEMPORARY_QUEUE, QUEUE_FILTER -> {}
        }
    }

    /** What stops getting messages from {@code start}, nearest first, without {@code start} itself. */
    Set<Node> after(Collection<Node> start) {
        return reach(start, out, true);
    }

    /** What {@code start} gets its messages from, nearest first, without {@code start} itself. */
    Set<Node> before(Collection<Node> start) {
        return reach(start, in, false);
    }

    /** The destinations and subscriptions of a cluster. */
    Set<Node> of(UUID clusterId) {
        return Stream.concat(out.keySet().stream(), in.keySet().stream())
                .filter(n -> clusterId.equals(n.clusterId())
                        && (n.type() == Type.DESTINATION || n.type() == Type.SUBSCRIPTION))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    boolean has(Node node) {
        return out.containsKey(node) || in.containsKey(node);
    }

    private static Set<Node> reach(Collection<Node> start, Map<Node, Set<Link>> links, boolean forward) {
        Set<Node> seen = new LinkedHashSet<>();
        // In the order given, so that every replica numbers and lists an answer the same way.
        Set<Node> origin = new LinkedHashSet<>(start);
        Deque<Node> next = new ArrayDeque<>(origin);
        while (!next.isEmpty()) {
            for (Link l : links.getOrDefault(next.poll(), Set.of())) {
                Node n = forward ? l.to() : l.from();
                if (!origin.contains(n) && seen.add(n)) {
                    next.add(n);
                }
            }
        }
        return seen;
    }

    /**
     * An application is one wherever it connects only when it gives a client id of its own. A user such as
     * {@code admin}, a host or a library's own name may stand for another application on another cluster.
     */
    static Node application(UUID clusterId, ApplicationName name) {
        return new Node(Type.APPLICATION, everywhere(name) ? null : clusterId, name.name(), name.by());
    }

    static boolean everywhere(ApplicationName name) {
        return name.by() == By.CLIENT_ID && !LIBRARY_NAMES.contains(name.name());
    }

    /** One end of a link between clusters; more than one when the name is both a queue and an exchange. */
    private List<Node> end(UUID clusterId, KnownRoute r, String end) {
        // Federation takes the virtual host it is set up in when the address names none, a shovel the default one.
        String defaultVhost = r.kind() == RouteKind.FEDERATION ? vhostOf(r.target()) : "/";
        Optional<FarEnd> far = FarEnds.read(end, defaultVhost);
        if (far.isEmpty()) {
            return local(clusterId, end);
        }
        String vhost = far.get().vhost();
        String name = far.get().name();
        if (!vhost.isEmpty() && !name.isEmpty()) {
            Optional<UUID> other = ends.cluster(far.get(), clusterId, r.kind() == RouteKind.FEDERATION);
            if (other.isPresent()) {
                List<Node> there = local(other.get(), path(vhost, name)).stream()
                        .filter(n -> readable.test(n.type(), n.clusterId(), n.name()))
                        .toList();
                if (!there.isEmpty()) {
                    return there;
                }
            }
        }
        // As the link's own cluster has it, whether or not something hidden stands there.
        return List.of(new Node(Type.ELSEWHERE, clusterId, end));
    }

    private static String vhostOf(String path) {
        int slash = path.indexOf('/');
        return slash < 0 ? "/" : UriUtils.decode(path.substring(0, slash), StandardCharsets.UTF_8);
    }

    /** A queue or exchange as its own cluster's listing names it: the virtual host and the name, as an id writes them. */
    private static String path(String vhost, String name) {
        ResourceId id = new ResourceId(ANY_KIND, ResourcePath.of(vhost, name));
        return id.format().substring(ANY_KIND.value().length() + 1);
    }

    /**
     * A name on the cluster itself: the queue, the address or exchange, or both, because the broker does not say which
     * of two with one name a link uses. A name nothing else mentions is taken as an address.
     */
    private List<Node> local(UUID clusterId, String name) {
        Node queue = node(Type.SUBSCRIPTION, clusterId, name);
        Node destination = node(Type.DESTINATION, clusterId, name);
        if (queue == null) {
            return List.of();
        }
        if (!subscriptions.contains(queue)) {
            return List.of(destination);
        }
        return destinations.contains(destination) ? List.of(queue, destination) : List.of(queue);
    }

    private static String label(KnownRoute r) {
        return r.target().isEmpty() ? r.name() : r.name() + " " + r.target();
    }

    private static Node node(Type type, UUID clusterId, String name) {
        return name == null || name.isEmpty() ? null : new Node(type, clusterId, name);
    }

    private void link(Node from, Node to, String via) {
        if (from == null || to == null || from.equals(to)) {
            return;
        }
        Link link = new Link(from, to, via);
        out.computeIfAbsent(from, k -> new LinkedHashSet<>()).add(link);
        in.computeIfAbsent(to, k -> new LinkedHashSet<>()).add(link);
    }

    /** For tests and size limits. */
    List<Link> links() {
        return out.values().stream().flatMap(Set::stream).toList();
    }
}
