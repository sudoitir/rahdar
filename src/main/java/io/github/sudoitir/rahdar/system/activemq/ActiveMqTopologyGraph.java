package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.RouteEndpoint;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.NodeMeasures;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSupport;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyAttention;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyColumn;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyEdge;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyEdgeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFact;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFactKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyGroup;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyGroupKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasure;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasureKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyPriority;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStrip;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStripItem;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * An ActiveMQ Classic cluster drawn as the neutral topology: one group per message store (a broker, or the nodes of a
 * shared-store pair), each node with the state it reported (serving, standby or not reached) and its store and memory
 * load. Two serving nodes in one store are a split pair, drawn as such. The brokers of a network are joined by an
 * edge for each network connector bridge they hold to each other (ADR-0275).
 */
@Component
@RequiredArgsConstructor
public class ActiveMqTopologyGraph implements TopologyGraphSource {

    static final String GROUP_PREFIX = "store:";
    static final String NODE_PREFIX = "activemq:node:";
    static final String NOT_REACHED = "Not reached";
    static final String SERVING = "Serving";
    static final String STANDBY = "Standby";
    static final String STANDBY_FIGURES = "A standby serves no client, so its figures say nothing about the pair.";

    private static final int PAGE = 200;
    private static final String KEY_NODE = "node";
    private static final String LABEL_NODE = "Node";
    private static final String KEY_STATE = "state";
    private static final String LABEL_STATE = "State";

    private final BrokerGateway gateway;
    private final ClusterDirectory clusters;

    /**
     * What asking one node found: its name and stored id, the key of the store it uses (null when it has a store of
     * its own), and its description or why it did not answer.
     */
    record Seen(String name, UUID id, String address, NodeDescription description, String failure, String store) {

        Seen(String name, UUID id, String address, NodeDescription description, String failure) {
            this(name, id, address, description, failure, null);
        }
    }

    /** One bridge a broker's network connector holds: the node that holds it and the broker it reaches. */
    record Bridge(String holder, String remote, String connector, boolean duplex) {}

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public TopologyGraphView graph(UUID clusterId, Viewer viewer) {
        ClusterConnection connection = gateway.cluster(clusterId);
        List<ClusterNode> stored = clusters.nodes(clusterId).stream()
                .sorted(Comparator.comparing(ClusterNode::getName))
                .toList();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Seen>> pending = stored.stream()
                    .map(node -> pool.submit(() -> see(connection, node)))
                    .toList();
            List<Seen> seen = new ArrayList<>();
            for (Future<Seen> future : pending) {
                seen.add(future.get());
            }
            return build(seen, bridges(connection, seen), Instant.now());
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The read was interrupted.");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    private static Seen see(ClusterConnection connection, ClusterNode node) {
        String address = node.getEndpoints().stream()
                .filter(e -> e.plane() == Plane.DATA && ActiveMqOptions.OPENWIRE.equals(e.protocol()))
                .map(e -> e.address())
                .findFirst()
                .orElse(null);
        String store = ActiveMqPairKey.isGroup(node.getNativeNodeId()) ? node.getNativeNodeId() : null;
        try {
            List<NodeDescription> described = connection
                    .nodes()
                    .describe(Scope.node(BrokerGateway.idOf(node.getId())))
                    .value();
            return described.isEmpty()
                    ? new Seen(node.getName(), node.getId(), address, null, "the broker did not describe itself", store)
                    : new Seen(node.getName(), node.getId(), address, described.getFirst(), null, store);
        } catch (BrokerException failure) {
            // The exception's own text can carry an address, and an address a credential: only fixed words are sent.
            return new Seen(
                    node.getName(), node.getId(), address, null, TopologyGraphSupport.failureWords(failure), store);
        }
    }

    /** The bridges of every broker, in one read of the whole cluster; null when they could not be read. */
    private static List<Bridge> bridges(ClusterConnection connection, List<Seen> seen) {
        Map<String, String> holders = new HashMap<>();
        seen.forEach(s -> holders.put(BrokerGateway.idOf(s.id()).value(), s.name()));
        List<Bridge> bridges = new ArrayList<>();
        Optional<String> next = Optional.empty();
        try {
            do {
                ResourceQuery query =
                        ResourceQuery.of(ActiveMqKinds.NETWORK_BRIDGE).limit(PAGE);
                ResourcePage page = connection
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                page.items().forEach(row -> bridgeOf(row, holders).ifPresent(bridges::add));
                next = page.continueToken();
            } while (next.isPresent());
        } catch (BrokerException _) {
            return null;
        }
        return bridges;
    }

    private static Optional<Bridge> bridgeOf(Resource row, Map<String, String> holders) {
        Optional<String> holder = row.placements().stream()
                .map(p -> holders.get(p.node().value()))
                .filter(Objects::nonNull)
                .findFirst();
        Optional<RouteEndpoint> target = row.attributes().get(StandardAttributes.ROUTE_TARGET);
        if (holder.isEmpty() || target.isEmpty() || !(target.get() instanceof RouteEndpoint.Remote remote)) {
            return Optional.empty();
        }
        String connector = row.attributes()
                .raw(ActiveMqKinds.NETWORK_CONNECTOR)
                .map(Object::toString)
                .orElse(null);
        boolean duplex = row.attributes()
                .raw(ActiveMqKinds.DUPLEX)
                .map(Boolean.TRUE::equals)
                .orElse(false);
        return Optional.of(new Bridge(holder.get(), remote.name(), connector, duplex));
    }

    // ---- the picture --------------------------------------------------------------------------------------------

    /** The nodes that share a store with each other, by group id; a node on its own is a group of one. */
    private static Map<String, List<Seen>> groupsOf(List<Seen> seen) {
        Map<String, List<Seen>> byStore = new LinkedHashMap<>();
        for (Seen each : seen) {
            byStore.computeIfAbsent(each.store() == null ? "node:" + each.name() : each.store(), k -> new ArrayList<>())
                    .add(each);
        }
        Map<String, List<Seen>> groups = new LinkedHashMap<>();
        byStore.values()
                .forEach(group -> groups.put(GROUP_PREFIX + group.getFirst().name(), group));
        return groups;
    }

    static TopologyGraphView build(List<Seen> seen, List<Bridge> bridges, Instant observedAt) {
        Map<String, List<Seen>> groupsById = groupsOf(seen);
        Map<String, String> groupOf = new HashMap<>();
        groupsById.forEach((id, members) -> members.forEach(m -> groupOf.put(m.name(), id)));
        long serving = seen.stream().filter(ActiveMqTopologyGraph::isServing).count();
        long answered = seen.stream().filter(s -> s.description() != null).count();
        Map<String, Long> servingIn = new HashMap<>();
        groupsById.forEach((id, members) -> servingIn.put(
                id, members.stream().filter(ActiveMqTopologyGraph::isServing).count()));
        Map<String, Seen> servingBroker = new HashMap<>();
        seen.stream()
                .filter(ActiveMqTopologyGraph::isServing)
                .forEach(s -> servingBroker.put(s.description().nativeId(), s));
        List<TopologyEdge> edges = edges(bridges, seen, groupOf, servingBroker);
        Map<String, List<String>> unmatched = unmatched(bridges, servingBroker);
        List<TopologyNode> nodes = seen.stream()
                .map(s -> node(
                        s,
                        groupOf.get(s.name()),
                        servingIn.get(groupOf.get(s.name())),
                        serving,
                        servingIn,
                        unmatched.getOrDefault(s.name(), List.of())))
                .toList();
        List<TopologyGroup> groups = new ArrayList<>();
        groupsById.forEach((id, members) -> groups.add(group(id, members, nodes, servingIn.get(id))));
        List<TopologyStripItem> items = new ArrayList<>();
        items.add(new TopologyStripItem(
                "serving",
                "Nodes serving",
                (double) serving,
                TopologyUnit.COUNT,
                false,
                servingIn.values().stream().allMatch(count -> count == 1) ? TopologyTone.OK : TopologyTone.DANGER,
                null));
        items.add(new TopologyStripItem(
                "unreached",
                "Nodes not reached",
                (double) (seen.size() - answered),
                TopologyUnit.COUNT,
                false,
                answered == seen.size() ? TopologyTone.OK : TopologyTone.WARN,
                null));
        if (groups.size() > 1 && bridges != null) {
            boolean linked = !edges.isEmpty();
            items.add(new TopologyStripItem(
                    "networkLinks",
                    "Network links",
                    (double) edges.size(),
                    TopologyUnit.COUNT,
                    false,
                    linked ? TopologyTone.OK : TopologyTone.WARN,
                    linked ? null : "No network link: messages do not flow between these brokers."));
        }
        boolean complete = answered == seen.size();
        String reason = complete ? null : (seen.size() - answered) + " of " + seen.size() + " nodes did not answer.";
        List<String> notes = new ArrayList<>();
        if (reason != null) {
            notes.add(reason);
        }
        if (bridges == null && groups.size() > 1) {
            notes.add("The network links could not be read.");
        }
        List<TopologyTone> tones =
                new ArrayList<>(nodes.stream().map(TopologyNode::tone).toList());
        groups.forEach(g -> tones.add(g.tone()));
        items.forEach(i -> tones.add(i.tone()));
        TopologyStrip strip = new TopologyStrip(
                TopologyGraphSupport.stripTone(tones, nodes, (int) answered, seen.size(), complete),
                (int) answered,
                seen.size(),
                items);
        return new TopologyGraphView(
                ActiveMqModule.SYSTEM,
                observedAt,
                TopologyGraphSupport.signature(nodes, edges),
                complete,
                reason,
                notes,
                List.of(),
                strip,
                columns(),
                groups,
                nodes,
                edges,
                0,
                attention(groups, nodes));
    }

    /** One edge for each pair of brokers a bridge joins: from the node that holds it to the broker it reaches. */
    private static List<TopologyEdge> edges(
            List<Bridge> bridges, List<Seen> seen, Map<String, String> groupOf, Map<String, Seen> servingBroker) {
        Map<String, TopologyEdge> edges = new LinkedHashMap<>();
        if (bridges == null) {
            return List.of();
        }
        for (Bridge bridge : bridges) {
            Seen target = servingBroker.get(bridge.remote());
            if (target == null || Objects.equals(groupOf.get(bridge.holder()), groupOf.get(target.name()))) {
                continue;
            }
            String from = NODE_PREFIX + bridge.holder();
            String to = NODE_PREFIX + target.name();
            String key = groupOf.get(bridge.holder()).compareTo(groupOf.get(target.name())) <= 0
                    ? groupOf.get(bridge.holder()) + "|" + groupOf.get(target.name())
                    : groupOf.get(target.name()) + "|" + groupOf.get(bridge.holder());
            TopologyEdge kept = edges.get(key);
            boolean mutual = kept != null && kept.from().equals(to) || bridge.duplex();
            boolean directed = !mutual && (kept == null || kept.directed());
            String words = "Network connector " + (bridge.connector() == null ? bridge.remote() : bridge.connector())
                    + (bridge.duplex() ? ", duplex" : "");
            if (kept != null) {
                words = kept.words();
                from = kept.from();
                to = kept.to();
            }
            String id = directed ? "network:" + from + "|" + to : "network:" + sorted(from, to);
            edges.put(
                    key,
                    new TopologyEdge(
                            id, from, to, TopologyEdgeKind.NETWORK, TopologyTone.OK, words, null, false, directed));
        }
        return List.copyOf(edges.values());
    }

    private static String sorted(String a, String b) {
        return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
    }

    /** The bridges whose remote broker is no serving node of this cluster, by the node that holds them. */
    private static Map<String, List<String>> unmatched(List<Bridge> bridges, Map<String, Seen> servingBroker) {
        Map<String, List<String>> out = new HashMap<>();
        if (bridges == null) {
            return out;
        }
        bridges.stream()
                .filter(b -> !servingBroker.containsKey(b.remote()))
                .forEach(b ->
                        out.computeIfAbsent(b.holder(), k -> new ArrayList<>()).add(b.remote()));
        return out;
    }

    private static boolean isServing(Seen seen) {
        return seen.description() != null && seen.description().membership().serving() == Serving.ACTIVE;
    }

    private static TopologyGroup group(String id, List<Seen> members, List<TopologyNode> nodes, long serving) {
        String words;
        TopologyTone tone;
        List<TopologyTone> own = nodes.stream()
                .filter(n -> n.groupIds().contains(id))
                .map(TopologyNode::tone)
                .toList();
        if (serving > 1) {
            tone = TopologyTone.DANGER;
            words = "Two nodes serve one store";
        } else if (serving == 0) {
            tone = TopologyTone.DANGER;
            words = "No node serves";
        } else {
            tone = TopologyGraphSupport.worst(own);
            words = "1 of " + members.size() + (members.size() == 1 ? " node serving" : " nodes serving");
        }
        String label =
                members.size() == 1 ? "Broker" : members.size() == 2 ? "Shared-store pair" : "Shared-store group";
        return new TopologyGroup(id, TopologyGroupKind.PAIR, label, tone, words, null);
    }

    private static TopologyNode node(
            Seen seen,
            String group,
            long servingInGroup,
            long serving,
            Map<String, Long> servingIn,
            List<String> unmatchedLinks) {
        String id = NODE_PREFIX + seen.name();
        boolean split = servingInGroup > 1;
        if (seen.description() == null) {
            // A node that does not answer is danger only when nothing else serves its store: a standby may be down.
            TopologyTone tone = servingInGroup == 0 ? TopologyTone.DANGER : TopologyTone.WARN;
            List<TopologyFact> facts = new ArrayList<>(List.of(
                    fact(KEY_NODE, LABEL_NODE, seen.name(), seen.name(), TopologyFactKind.IDENTIFIER, null),
                    fact(KEY_STATE, LABEL_STATE, NOT_REACHED, null, TopologyFactKind.TEXT, seen.failure()),
                    address(seen)));
            facts.addAll(links(unmatchedLinks));
            return new TopologyNode(
                    id,
                    seen.name(),
                    TopologyNodeKind.BROKER,
                    "Broker",
                    List.of(group),
                    TopologyMark.DOWN,
                    tone,
                    NOT_REACHED,
                    seen.failure(),
                    NodeMeasures.of(null, NOT_REACHED, NodeMeasures.DiskStyle.USED_RATIO),
                    facts,
                    List.of(),
                    List.of(),
                    List.of(seen.id().toString()));
        }
        NodeDescription description = seen.description();
        boolean live = description.membership().serving() == Serving.ACTIVE;
        boolean standby = description.membership().serving() == Serving.STANDBY;
        String state = live ? SERVING : standby ? STANDBY : "State unknown";
        TopologyMark mark = split && live ? TopologyMark.SPLIT : live ? TopologyMark.LIVE : TopologyMark.STANDBY;
        TopologyTone tone =
                split && live ? TopologyTone.DANGER : live || standby ? TopologyTone.OK : TopologyTone.UNKNOWN;
        List<TopologyMeasure> measures = measures(description.attributes());
        List<TopologyFact> facts = new ArrayList<>(List.of(
                fact(KEY_NODE, LABEL_NODE, seen.name(), seen.name(), TopologyFactKind.IDENTIFIER, null),
                fact(KEY_STATE, LABEL_STATE, state, null, TopologyFactKind.TEXT, null),
                fact(
                        "version",
                        "Version",
                        description.version().orElse(null),
                        description.version().orElse(""),
                        TopologyFactKind.STATUS,
                        null),
                address(seen)));
        facts.addAll(links(unmatchedLinks));
        return new TopologyNode(
                id,
                seen.name(),
                TopologyNodeKind.BROKER,
                "Broker",
                List.of(group),
                mark,
                tone,
                state,
                null,
                standby ? NodeMeasures.notServing(measures, STANDBY_FIGURES) : measures,
                facts,
                List.of(),
                List.of(),
                List.of(seen.id().toString()));
    }

    private static List<TopologyFact> links(List<String> unmatched) {
        return unmatched.stream()
                .map(name -> fact(
                        "networkLink:" + name,
                        "Network link to " + name,
                        "not a node of this cluster",
                        null,
                        TopologyFactKind.TEXT,
                        null))
                .toList();
    }

    private static TopologyFact address(Seen seen) {
        return fact(
                "address",
                "OpenWire",
                seen.address(),
                seen.address() == null ? "" : seen.address(),
                TopologyFactKind.CODE,
                null);
    }

    private static TopologyFact fact(
            String key, String label, String value, String sort, TopologyFactKind kind, String reason) {
        return new TopologyFact(key, label, value, sort, kind, reason);
    }

    /** Memory, the store in place of the disk, connections and uptime, from what the node reported. */
    static List<TopologyMeasure> measures(Attributes attributes) {
        return NodeMeasures.of(attributes, NOT_REACHED, NodeMeasures.DiskStyle.USED_RATIO).stream()
                .map(m -> m.key() == TopologyMeasureKey.DISK ? store(attributes) : m)
                .toList();
    }

    private static TopologyMeasure store(Attributes attributes) {
        Optional<Double> used = attributes.get(MetricKeys.NODE_STORE_USED).map(MetricValue::value);
        Optional<Double> limit = attributes.get(MetricKeys.NODE_STORE_LIMIT).map(MetricValue::value);
        return new TopologyMeasure(
                TopologyMeasureKey.DISK,
                "Store used",
                used.orElse(null),
                used.isPresent() ? limit.orElse(null) : null,
                TopologyUnit.BYTES,
                false,
                used.isPresent() ? null : "The broker reports no store limit.");
    }

    private static List<TopologyColumn> columns() {
        return List.of(
                new TopologyColumn(KEY_NODE, LABEL_NODE, TopologyFactKind.IDENTIFIER, TopologyPriority.ESSENTIAL),
                new TopologyColumn(KEY_STATE, LABEL_STATE, TopologyFactKind.TEXT, TopologyPriority.HIGH),
                new TopologyColumn("version", "Version", TopologyFactKind.STATUS, TopologyPriority.NORMAL),
                new TopologyColumn("address", "OpenWire", TopologyFactKind.CODE, TopologyPriority.LOW));
    }

    private static List<TopologyAttention> attention(List<TopologyGroup> groups, List<TopologyNode> nodes) {
        List<TopologyAttention> rows = new ArrayList<>();
        for (TopologyGroup group : groups) {
            if (group.tone() != TopologyTone.OK) {
                rows.add(new TopologyAttention(group.id(), group.label(), group.words(), group.tone(), null));
            }
        }
        for (TopologyNode node : nodes) {
            if (node.tone() != TopologyTone.OK) {
                rows.add(new TopologyAttention(node.id(), node.name(), node.state(), node.tone(), null));
            }
        }
        return rows;
    }
}
