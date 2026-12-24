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
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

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
     * @param clusterId where it is; null for an application, which may use several clusters, and for what is elsewhere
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
     * @param via the route that takes them there, or null for a client's own use
     */
    record Link(Node from, Node to, RouteKind via) {}

    /** An id needs a kind to be written; it is taken off again. */
    private static final KindId ANY_KIND = KindId.of("any.any");

    private final Map<Node, Set<Link>> out = new LinkedHashMap<>();
    private final Map<Node, Set<Link>> in = new LinkedHashMap<>();
    private final Set<Node> subscriptions = new HashSet<>();

    /** What is known of one cluster. */
    record Known(UUID clusterId, Collection<KnownClient> clients, Collection<KnownRoute> routes) {}

    /** The map of these clusters; {@code ends} finds the ones their links lead to. */
    static LinkMap of(Collection<Known> clusters, FarEnds ends) {
        LinkMap map = new LinkMap();
        // Queues first, on every cluster: a link names a queue and an exchange alike.
        for (Known k : clusters) {
            k.clients().forEach(c -> map.addQueue(k.clusterId(), c.client().subscription()));
            k.routes().stream()
                    .filter(r -> r.kind() == RouteKind.BINDING)
                    .forEach(r -> map.addQueue(k.clusterId(), r.target()));
        }
        for (Known k : clusters) {
            k.clients().forEach(c -> map.addClient(k.clusterId(), c.client()));
            k.routes().forEach(r -> map.addRoute(k.clusterId(), r, ends));
        }
        return map;
    }

    private void addQueue(UUID clusterId, String name) {
        Node queue = node(Type.SUBSCRIPTION, clusterId, name);
        if (queue != null) {
            subscriptions.add(queue);
        }
    }

    private void addClient(UUID clusterId, Client c) {
        Node application = application(clusterId, c.application());
        Node destination = node(Type.DESTINATION, clusterId, c.destination());
        Node subscription = node(Type.SUBSCRIPTION, clusterId, c.subscription());
        if (c.kind() == Kind.PRODUCE) {
            link(application, destination, null);
            return;
        }
        link(destination, subscription, null);
        link(subscription == null ? destination : subscription, application, null);
    }

    private void addRoute(UUID clusterId, KnownRoute r, FarEnds ends) {
        switch (r.kind()) {
            case DIVERT, EXCHANGE_BINDING ->
                link(
                        node(Type.DESTINATION, clusterId, r.source()),
                        node(Type.DESTINATION, clusterId, r.target()),
                        r.kind());
            case BINDING ->
                link(
                        node(Type.DESTINATION, clusterId, r.source()),
                        node(Type.SUBSCRIPTION, clusterId, r.target()),
                        r.kind());
            // The broker names a bridge's connector, not the broker behind it.
            case BRIDGE -> link(local(clusterId, r.source()), new Node(Type.ELSEWHERE, null, label(r)), r.kind());
            case SHOVEL, FEDERATION ->
                link(end(clusterId, r.source(), ends), end(clusterId, r.target(), ends), r.kind());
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

    Set<Link> linksFrom(Node node) {
        return out.getOrDefault(node, Set.of());
    }

    Set<Link> linksTo(Node node) {
        return in.getOrDefault(node, Set.of());
    }

    /** Everything on the map that is on this cluster, and the applications that use it. */
    Set<Node> of(UUID clusterId) {
        Set<Node> found = new LinkedHashSet<>();
        for (Set<Link> links : out.values()) {
            for (Link l : links) {
                if (clusterId.equals(l.from().clusterId()) || clusterId.equals(l.to().clusterId())) {
                    found.add(l.from());
                    found.add(l.to());
                }
            }
        }
        found.removeIf(n -> n.type() != Type.APPLICATION && !clusterId.equals(n.clusterId()));
        return found;
    }

    private static Set<Node> reach(Collection<Node> start, Map<Node, Set<Link>> links, boolean forward) {
        Set<Node> seen = new LinkedHashSet<>();
        Set<Node> origin = Set.copyOf(start);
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
     * An application known by its client id or user is one application wherever it connects. One known only by its host,
     * or by nothing, is kept apart per cluster: the same address in two networks is not the same machine.
     */
    static Node application(UUID clusterId, ApplicationName name) {
        boolean everywhere = name.by() == By.CLIENT_ID || name.by() == By.USER;
        return new Node(Type.APPLICATION, everywhere ? null : clusterId, name.name(), name.by());
    }

    private Node end(UUID clusterId, String end, FarEnds ends) {
        Optional<FarEnd> far = FarEnds.read(end);
        if (far.isEmpty()) {
            return local(clusterId, end);
        }
        Optional<UUID> other = ends.cluster(far.get());
        if (other.isEmpty() || far.get().name().isEmpty()) {
            return new Node(Type.ELSEWHERE, other.orElse(null), end);
        }
        return local(other.get(), path(far.get().vhost(), far.get().name()));
    }

    /** A queue or exchange as its own cluster's listing names it: the virtual host and the name, as an id writes them. */
    private static String path(String vhost, String name) {
        ResourceId id = new ResourceId(ANY_KIND, ResourcePath.of(vhost, name));
        return id.format().substring(ANY_KIND.value().length() + 1);
    }

    /** A name on the cluster itself: a queue when something reads it as one, else an address. */
    private Node local(UUID clusterId, String name) {
        Node queue = node(Type.SUBSCRIPTION, clusterId, name);
        return queue != null && subscriptions.contains(queue) ? queue : node(Type.DESTINATION, clusterId, name);
    }

    private static String label(KnownRoute r) {
        return r.target().isEmpty() ? r.name() : r.name() + " " + r.target();
    }

    private static Node node(Type type, UUID clusterId, String name) {
        return name == null || name.isEmpty() ? null : new Node(type, clusterId, name);
    }

    private void link(Node from, Node to, RouteKind via) {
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
