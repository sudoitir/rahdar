package io.github.sudoitir.rahdar.feature.flow;

import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Member;
import io.github.sudoitir.rahdar.feature.flow.ClientSampler.NodeResult;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.Route;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.RouteKind;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Client;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Read;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOwnership;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

/**
 * Reads who uses what on every cluster now and then, watched or not, so the estate map knows more than what is
 * connected at this moment. It asks the brokers what the flow view asks, once per node, far less often.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class KnownLinksReader {

    /** How many clusters are read at once. The map is in no hurry, and the database pool serves everyone. */
    private static final int AT_ONCE = 4;

    private static final String UUID_FORM = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern MADE_UP = Pattern.compile(
            "(?i)" + UUID_FORM + "|(amq|spring)\\.gen-.+|(.+\\.)?anonymous\\.(" + UUID_FORM + "|[\\w-]{22})");

    /** What says something about one queue, and the hops between the nodes of one cluster. */
    private static final Set<RouteKind> NOT_A_LINK =
            EnumSet.of(RouteKind.TEMPORARY_QUEUE, RouteKind.QUEUE_FILTER, RouteKind.STORE_AND_FORWARD);

    private final ClientSampler sampler;
    private final KnownLinks links;
    private final ClusterOwnership ownership;
    private final SettingsService settings;

    /** Reads each cluster this replica owns. One that hangs or fails holds up no more than its own place. */
    void readOwned() {
        Semaphore places = new Semaphore(AT_ONCE);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (UUID clusterId : ownership.owned()) {
                pool.submit(() -> {
                    places.acquire();
                    try {
                        read(clusterId);
                    } finally {
                        places.release();
                    }
                    return null;
                });
            }
        }
    }

    /** Reads each node in turn while this replica owns the cluster. A node that fails does not stop the next one. */
    void read(UUID clusterId) {
        int cap = Math.max(1, settings.intValue(FlowSettings.MAX_ROWS_PER_NODE));
        for (ClusterNode node : sampler.sampledNodes(clusterId)) {
            if (stopped(clusterId)) {
                return;
            }
            NodeResult result = sampler.sampleNode(clusterId, node, cap);
            if (stopped(clusterId)) {
                // A read cut off by a shutdown looks like a broker that did not answer.
                return;
            }
            try {
                record(clusterId, node, result);
            } catch (RuntimeException e) {
                // The type alone: a database error quotes the values it refused.
                log.warn(
                        "Connections of node {} of cluster {} were not recorded: {}",
                        node.getId(),
                        clusterId,
                        e.getClass().getSimpleName());
            }
        }
    }

    private boolean stopped(UUID clusterId) {
        return Thread.currentThread().isInterrupted() || !ownership.owns(clusterId);
    }

    private void record(UUID clusterId, ClusterNode node, NodeResult result) {
        String errorKind = result.sample().errorKind();
        boolean usable = errorKind == null || result.partial();
        links.record(
                clusterId,
                new Read(node.getId(), result.sample().sampledAt(), errorKind, result.truncated()),
                usable ? clients(result.members(), result.routes()) : List.of(),
                usable ? lasting(result.routes()) : List.of());
    }

    /**
     * The applications' uses that last. A queue made for one connection has a name that never returns: its client is
     * remembered by the address behind it, or not at all when the system names none.
     */
    static Set<Client> clients(List<Member> members, List<Route> routes) {
        Set<String> temporary = routes.stream()
                .filter(r -> r.kind() == RouteKind.TEMPORARY_QUEUE)
                .map(Route::target)
                .collect(Collectors.toSet());
        // A shovel reads its queue over a connection of its own, and is on the map as the link it is. Another broker's
        // shovel can have the same name, so the queue must be the one this shovel reads.
        Set<List<String>> shovels = routes.stream()
                .filter(r -> r.kind() == RouteKind.SHOVEL)
                .map(r -> List.of("Shovel " + lastPart(r.name()), shovelled(r.source())))
                .collect(Collectors.toSet());
        Set<Client> out = new LinkedHashSet<>();
        for (Member m : members) {
            if (m.clientId() != null
                    && m.subscription() != null
                    && shovels.contains(List.of(m.clientId(), lastPart(m.subscription())))) {
                continue;
            }
            String destination = passing(m.destination(), temporary) ? "" : m.destination();
            String subscription = passing(m.subscription(), temporary) ? "" : m.subscription();
            if (destination.isEmpty() && subscription.isEmpty()) {
                continue;
            }
            out.add(new Client(
                    m.kind(),
                    ApplicationName.of(m.clientId(), m.user(), ClientEdges.host(m.remoteAddress())),
                    destination,
                    subscription));
        }
        return out;
    }

    private static String lastPart(String path) {
        return UriUtils.decode(path.substring(path.lastIndexOf('/') + 1), StandardCharsets.UTF_8);
    }

    /** The queue a shovel reads, by its bare name, whether its source is given with an address or not. */
    private static String shovelled(String source) {
        return FarEnds.read(source, "/").map(FarEnds.FarEnd::name).orElseGet(() -> lastPart(source));
    }

    /** The routes that last and lead from one destination to another, or to another broker. */
    static List<Route> lasting(List<Route> routes) {
        List<Route> out = new ArrayList<>();
        for (Route r : routes) {
            if (!NOT_A_LINK.contains(r.kind())
                    && !madeUp(r.source())
                    && !(r.kind() == RouteKind.BINDING && madeUp(r.target()))) {
                out.add(r);
            }
        }
        return out;
    }

    private static boolean passing(String name, Set<String> temporary) {
        return name == null || name.isBlank() || temporary.contains(name) || madeUp(name);
    }

    /**
     * Whether a name was made for one connection: a bare UUID, RabbitMQ's {@code amq.gen-…}, or what Spring gives a
     * queue or group without a name. A name can be a path (a virtual host and a queue, a group and a topic).
     */
    private static boolean madeUp(String name) {
        return name != null
                && Arrays.stream(name.split("/"))
                        .anyMatch(part -> MADE_UP.matcher(part).matches());
    }
}
