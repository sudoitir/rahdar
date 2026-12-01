package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.ConditionTypes;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.RouteEndpoint;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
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
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyLink;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyPriority;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStrip;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStripItem;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.Listener;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.NodeView;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * RabbitMQ drawn as the neutral topology: the cluster's nodes as one group, a netsplit as a broken edge between the
 * nodes that cannot see each other, an alarm as the node's state, and the shovels and federation links as edges to the
 * other brokers they reach. A broker outside the cluster is an external node keyed by host and port; the credentials a
 * link's address carries are never read into the picture.
 */
@Component
@RequiredArgsConstructor
public class RabbitMqTopologyGraph implements TopologyGraphSource {

    /** Links drawn, shovels and federation links together; the rest are counted in {@code omittedEdges}. */
    static final int LINK_CAP = 500;

    static final String LINKS_CAPPED = "Only the first %d shovels and federation links are drawn.".formatted(LINK_CAP);

    static final String NOT_RUNNING = "Not running";

    static final String CLUSTER_GROUP = "cluster:nodes";

    /** What a host name or address may hold; anything else is shown as unknown rather than echoed. */
    private static final String HOST = "[A-Za-z0-9._\\-:\\[\\]]+";

    static final String EXTERNAL_GROUP = "external:brokers";

    /** What a cluster that did not answer signs as, so a viewer refetches and sees it. */
    static final String UNREACHABLE_SIGNAL = "unreachable";

    private final BrokerGateway gateway;

    /** What the scrape reads of the picture: each node's name and whether it runs, is in alarm or is partitioned. */
    static String signal(Partial<List<NodeDescription>> described) {
        StringBuilder text = new StringBuilder();
        described.value().stream()
                .map(RabbitMqNodes::view)
                .sorted(Comparator.comparing(NodeView::name))
                .forEach(v -> text.append(v.name())
                        .append('|')
                        .append(v.running())
                        .append('|')
                        .append(v.alarms())
                        .append('|')
                        .append(v.partitions())
                        .append(';'));
        described.failures().keySet().stream()
                .map(NodeId::value)
                .sorted()
                .forEach(n -> text.append(n).append("|down;"));
        return text.toString();
    }

    @Override
    public String system() {
        return RabbitMqModule.SYSTEM;
    }

    @Override
    public TopologyGraphView graph(UUID clusterId, Viewer viewer) {
        var connection = gateway.cluster(clusterId);
        Partial<List<NodeDescription>> described =
                RabbitMqFailures.call(() -> connection.nodes().describe(Scope.whole()));
        Links shovels = links(connection, RabbitMqIds.SHOVEL, TopologyEdgeKind.SHOVEL, RabbitMqShovels.REMEDY);
        Links federation =
                links(connection, RabbitMqIds.FEDERATION_LINK, TopologyEdgeKind.FEDERATION, RabbitMqFederation.REMEDY);
        return build(described, shovels, federation, Instant.now());
    }

    private static Links links(ClusterConnection connection, String kind, TopologyEdgeKind edge, String remedy) {
        try {
            RabbitMqReads.Found found =
                    RabbitMqReads.allRaw(connection, RabbitMqReads.of(RabbitMqIds.kind(kind), Map.of()));
            return new Links(edge, found.items(), found.truncated(), null, null);
        } catch (BrokerException e) {
            if (RabbitMqShovels.pluginMissing(e)) {
                return new Links(edge, List.of(), false, remedy, null);
            }
            return new Links(edge, List.of(), false, null, e.getMessage());
        }
    }

    /** One kind of link as read: what was found, whether the read stopped at its cap, and why it could not be read. */
    record Links(TopologyEdgeKind kind, List<Resource> items, boolean truncated, String remedy, String failure) {}

    // ---- the picture --------------------------------------------------------------------------------------------

    static TopologyGraphView build(
            Partial<List<NodeDescription>> described, Links shovels, Links federation, Instant observedAt) {
        List<String> notes = new ArrayList<>();
        List<TopologyNode> nodes = new ArrayList<>();
        Map<String, NodeView> views = new TreeMap<>();
        String clusterName = null;
        for (NodeDescription description : described.value()) {
            NodeView view = RabbitMqNodes.view(description);
            views.put(view.name(), view);
            if (clusterName == null) {
                clusterName = description.membership().group().orElse(null);
            }
            nodes.add(node(view, description.attributes(), description.nativeId()));
        }
        for (Map.Entry<NodeId, BrokerException> failure : described.failures().entrySet()) {
            String name = failure.getKey().value();
            if (!views.containsKey(name)) {
                nodes.add(unreached(name, failure.getValue().getMessage()));
            }
        }
        nodes.sort(Comparator.comparing(TopologyNode::id));
        List<TopologyEdge> edges = new ArrayList<>(partitionEdges(views));

        Externals externals = new Externals();
        String anchor = nodes.isEmpty() ? null : nodes.getFirst().id();
        List<LinkRow> rows = new ArrayList<>();
        for (Links links : List.of(shovels, federation)) {
            if (links.remedy() != null) {
                notes.add(links.remedy());
            }
            for (Resource resource : links.items()) {
                rows.add(row(links.kind(), resource));
            }
        }
        int total = rows.size();
        boolean truncated = shovels.truncated() || federation.truncated();
        List<LinkRow> kept = rows.size() > LINK_CAP ? rows.subList(0, LINK_CAP) : rows;
        int omitted = total - kept.size();
        int inCluster = 0;
        int unreadable = 0;
        Map<String, List<LinkRow>> byEdge = new LinkedHashMap<>();
        for (LinkRow row : kept) {
            // A federation link's own end is this cluster: its upstream is the source and it feeds the cluster.
            String from = endpointId(row.source(), anchor, externals, row.kind());
            String to = row.kind() == TopologyEdgeKind.FEDERATION
                    ? anchor
                    : endpointId(row.target(), anchor, externals, row.kind());
            if (from == null || to == null) {
                unreadable++;
                continue;
            }
            if (from.equals(to)) {
                inCluster++;
                continue;
            }
            byEdge.computeIfAbsent(row.kind().wire() + ":" + from + "|" + to, _ -> new ArrayList<>())
                    .add(row);
        }
        byEdge.forEach((id, group) -> edges.add(linkEdge(id, group)));
        if (inCluster > 0) {
            notes.add(inCluster + (inCluster == 1 ? " link joins" : " links join")
                    + " queues or exchanges of this cluster, so no edge is drawn.");
        }
        if (unreadable > 0) {
            notes.add(unreadable + (unreadable == 1 ? " link names" : " links name")
                    + " no readable end, so no edge is drawn.");
        }
        if (omitted > 0 || truncated) {
            notes.add(LINKS_CAPPED);
        }
        List<TopologyNode> externalNodes = externals.nodes(edges);
        nodes.addAll(externalNodes);

        List<TopologyGroup> groups = new ArrayList<>();
        List<TopologyTone> clusterTones = nodes.stream()
                .filter(n -> n.kind() != TopologyNodeKind.EXTERNAL)
                .map(TopologyNode::tone)
                .toList();
        long running = views.values().stream().filter(NodeView::running).count();
        groups.add(new TopologyGroup(
                CLUSTER_GROUP,
                TopologyGroupKind.CLUSTER,
                clusterName == null ? "RabbitMQ cluster" : "RabbitMQ cluster " + clusterName,
                TopologyGraphSupport.worst(clusterTones),
                running + " of " + clusterTones.size() + (clusterTones.size() == 1 ? " node" : " nodes") + " running",
                null));
        if (!externalNodes.isEmpty()) {
            groups.add(new TopologyGroup(
                    EXTERNAL_GROUP,
                    TopologyGroupKind.EXTERNAL,
                    "Other brokers",
                    TopologyGraphSupport.worst(
                            externalNodes.stream().map(TopologyNode::tone).toList()),
                    null,
                    null));
        }

        List<TopologyAttention> attention = attention(nodes, edges);
        String linkFailure = shovels.failure() != null ? shovels.failure() : federation.failure();
        int unanswered = clusterTones.size() - (int) running;
        String nodesReason = unanswered + " of " + clusterTones.size() + " nodes " + (unanswered == 1 ? "is" : "are")
                + " not running or did not answer.";
        boolean complete = unanswered == 0 && omitted == 0 && !truncated && linkFailure == null;
        if (unanswered > 0) {
            notes.add(nodesReason);
        }
        String reason = unanswered > 0
                ? nodesReason
                : linkFailure != null
                        ? "Links could not be read: " + linkFailure
                        : (omitted > 0 || truncated) ? LINKS_CAPPED : null;

        List<TopologyStripItem> items = stripItems(views, shovels, federation);
        List<TopologyTone> tones = new ArrayList<>();
        nodes.forEach(n -> tones.add(n.tone()));
        groups.forEach(g -> tones.add(g.tone()));
        items.forEach(i -> tones.add(i.tone()));
        TopologyStrip strip = new TopologyStrip(
                TopologyGraphSupport.stripTone(tones, nodes, (int) running, clusterTones.size(), complete),
                (int) running,
                clusterTones.size(),
                items);
        if (linkFailure != null) {
            notes.add("Links could not be read: " + linkFailure);
        }
        return new TopologyGraphView(
                RabbitMqModule.SYSTEM,
                observedAt,
                TopologyGraphSupport.signature(nodes, edges),
                complete,
                reason,
                List.copyOf(notes),
                List.of(),
                strip,
                columns(),
                groups,
                nodes,
                edges,
                omitted,
                attention);
    }

    private static List<TopologyColumn> columns() {
        return List.of(
                new TopologyColumn("node", "Node", TopologyFactKind.IDENTIFIER, TopologyPriority.ESSENTIAL),
                new TopologyColumn("state", "State", TopologyFactKind.TEXT, TopologyPriority.HIGH),
                new TopologyColumn("version", "Version", TopologyFactKind.STATUS, TopologyPriority.NORMAL),
                new TopologyColumn("listeners", "Listeners", TopologyFactKind.CODE, TopologyPriority.LOW));
    }

    private static TopologyNode node(NodeView view, Attributes attributes, String nativeId) {
        TopologyTone tone;
        TopologyMark mark;
        List<String> parts = new ArrayList<>();
        if (!view.running()) {
            tone = TopologyTone.DANGER;
            mark = TopologyMark.DOWN;
            parts.add(NOT_RUNNING);
        } else if (!view.partitions().isEmpty()) {
            tone = TopologyTone.DANGER;
            mark = TopologyMark.SPLIT;
            parts.add("Partitioned from " + String.join(", ", view.partitions()));
        } else {
            tone = view.alarms().isEmpty() ? TopologyTone.OK : TopologyTone.DANGER;
            mark = TopologyMark.LIVE;
            parts.add("Running");
        }
        if (!view.alarms().isEmpty()) {
            tone = TopologyTone.DANGER;
            parts.add("alarm: " + String.join(" and ", view.alarms()));
        }
        String state = String.join(", ", parts);
        String listeners =
                view.listeners().stream().map(RabbitMqTopologyGraph::listener).collect(Collectors.joining(", "));
        List<TopologyFact> facts = List.of(
                new TopologyFact("node", "Node", view.name(), view.name(), TopologyFactKind.IDENTIFIER, null),
                new TopologyFact("state", "State", state, null, TopologyFactKind.TEXT, null),
                new TopologyFact(
                        "version",
                        "Version",
                        view.version(),
                        view.version() == null ? "" : view.version(),
                        TopologyFactKind.STATUS,
                        view.version() == null ? NodeMeasures.NOT_REPORTED : null),
                new TopologyFact(
                        "listeners",
                        "Listeners",
                        listeners.isEmpty() ? null : listeners,
                        listeners,
                        TopologyFactKind.CODE,
                        listeners.isEmpty() ? NodeMeasures.NOT_REPORTED : null));
        return new TopologyNode(
                "rabbitmq:broker:" + nativeId,
                view.name(),
                TopologyNodeKind.BROKER,
                "Cluster node",
                List.of(CLUSTER_GROUP),
                mark,
                tone,
                state,
                null,
                NodeMeasures.of(attributes, "Node not reached", NodeMeasures.DiskStyle.FREE_BYTES),
                facts,
                List.of(),
                List.of(),
                List.of());
    }

    private static String listener(Listener listener) {
        return listener.port() == 0 ? listener.protocol() : listener.protocol() + " " + listener.port();
    }

    private static TopologyNode unreached(String name, String why) {
        return new TopologyNode(
                "rabbitmq:broker:" + name,
                name,
                TopologyNodeKind.BROKER,
                "Cluster node",
                List.of(CLUSTER_GROUP),
                TopologyMark.DOWN,
                TopologyTone.DANGER,
                "Not reached",
                why,
                NodeMeasures.of(null, "Node not reached", NodeMeasures.DiskStyle.FREE_BYTES),
                List.of(
                        new TopologyFact("node", "Node", name, name, TopologyFactKind.IDENTIFIER, null),
                        new TopologyFact("state", "State", "Not reached", null, TopologyFactKind.TEXT, why)),
                List.of(),
                List.of(),
                List.of());
    }

    /** A netsplit is a broken edge between two nodes that cannot see each other, stated once however many sides say it. */
    private static List<TopologyEdge> partitionEdges(Map<String, NodeView> views) {
        Map<String, TopologyEdge> edges = new TreeMap<>();
        views.values().forEach(view -> {
            for (String other : view.partitions()) {
                if (!views.containsKey(other)) {
                    continue;
                }
                String a = "rabbitmq:broker:" + view.name();
                String b = "rabbitmq:broker:" + other;
                String from = a.compareTo(b) <= 0 ? a : b;
                String to = a.compareTo(b) <= 0 ? b : a;
                edges.putIfAbsent(
                        "partition:" + from + "|" + to,
                        new TopologyEdge(
                                "partition:" + from + "|" + to,
                                from,
                                to,
                                TopologyEdgeKind.PARTITION,
                                TopologyTone.DANGER,
                                view.name() + " is partitioned from " + other,
                                null,
                                true,
                                false));
            }
        });
        return List.copyOf(edges.values());
    }

    // ---- links --------------------------------------------------------------------------------------------------

    /** One shovel or federation link, its two ends and its state; no credential is held. */
    private record LinkRow(
            TopologyEdgeKind kind,
            String vhost,
            String name,
            String state,
            RouteEndpoint source,
            RouteEndpoint target) {}

    private static LinkRow row(TopologyEdgeKind kind, Resource resource) {
        String state = resource.conditions().stream()
                .filter(c -> c.type().equals(ConditionTypes.CONNECTED))
                .findFirst()
                .map(c -> c.status() == ConditionStatus.TRUE ? "running" : c.reason())
                .orElse(null);
        RouteEndpoint source = end(resource, StandardAttributes.ROUTE_SOURCE.name());
        RouteEndpoint target = end(resource, StandardAttributes.ROUTE_TARGET.name());
        List<String> segments = resource.id().path().segments();
        return new LinkRow(
                kind, segments.isEmpty() ? "" : segments.get(0), resource.id().name(), state, source, target);
    }

    /** A link's end as the driver typed it; anything else is no readable end, and none of it is echoed. */
    private static RouteEndpoint end(Resource resource, String key) {
        return resource.attributes().raw(key).orElse(null) instanceof RouteEndpoint end ? end : null;
    }

    /**
     * The node a link's end is drawn at: an external node for another broker, and for an end inside this cluster the
     * cluster's first node, because a link is not tied to one node. Null when the link names no such end.
     */
    private static String endpointId(RouteEndpoint end, String anchor, Externals externals, TopologyEdgeKind kind) {
        if (end instanceof RouteEndpoint.Remote remote) {
            return externals.node(remote.uri(), kind);
        }
        return end instanceof RouteEndpoint.Local ? anchor : null;
    }

    private static TopologyEdge linkEdge(String id, List<LinkRow> group) {
        LinkRow first = group.getFirst();
        List<TopologyTone> tones = group.stream().map(r -> linkTone(r.state())).toList();
        TopologyTone tone = TopologyGraphSupport.worst(tones);
        boolean broken = group.stream().anyMatch(r -> linkTone(r.state()) == TopologyTone.DANGER);
        String noun = first.kind() == TopologyEdgeKind.SHOVEL ? "shovel" : "federation link";
        String names = group.stream()
                .limit(3)
                .map(r -> r.name() + " " + (r.state() == null ? "state not reported" : r.state()))
                .collect(Collectors.joining(", "));
        String words = group.size() + " " + noun + (group.size() == 1 ? "" : "s") + ": " + names
                + (group.size() > 3 ? " and " + (group.size() - 3) + " more" : "");
        String body = id.substring(id.indexOf(':') + 1);
        int bar = body.lastIndexOf('|');
        return new TopologyEdge(
                id,
                body.substring(0, bar),
                body.substring(bar + 1),
                first.kind(),
                tone,
                words,
                group.size(),
                broken,
                true);
    }

    /** Running is ok, a state not read is unknown, one still starting warns, and one that stopped or failed is danger. */
    static TopologyTone linkTone(String state) {
        if (state == null) {
            return TopologyTone.UNKNOWN;
        }
        String lower = state.toLowerCase(Locale.ROOT);
        if (lower.equals("running")) {
            return TopologyTone.OK;
        }
        return lower.contains("start") || lower.contains("connecting") ? TopologyTone.WARN : TopologyTone.DANGER;
    }

    /** The brokers outside the cluster that links reach, keyed by host and port. */
    private static final class Externals {

        private final Map<String, URI> uris = new LinkedHashMap<>();
        private final Map<String, TopologyEdgeKind> kinds = new LinkedHashMap<>();

        /** The external node of an address, with no user, password or query. */
        String node(URI uri, TopologyEdgeKind kind) {
            String host = uri.getHost() != null && uri.getHost().matches(HOST) ? uri.getHost() : "unknown";
            int port = uri.getPort() >= 0 ? uri.getPort() : "amqps".equals(RabbitMqShovels.scheme(uri)) ? 5671 : 5672;
            String id = "ext:" + host + ":" + port;
            uris.putIfAbsent(id, uri);
            kinds.merge(id, kind, (a, b) -> a == TopologyEdgeKind.FEDERATION ? a : b);
            return id;
        }

        List<TopologyNode> nodes(List<TopologyEdge> edges) {
            List<TopologyNode> out = new ArrayList<>();
            uris.forEach((id, uri) -> {
                List<TopologyEdge> touching = edges.stream()
                        .filter(e -> e.from().equals(id) || e.to().equals(id))
                        .toList();
                TopologyTone tone = touching.isEmpty()
                        ? TopologyTone.UNKNOWN
                        : TopologyGraphSupport.worst(
                                touching.stream().map(TopologyEdge::tone).toList());
                String address = RabbitMqShovels.withoutCredentials(uri);
                String role = kinds.get(id) == TopologyEdgeKind.FEDERATION ? "Upstream" : "Remote broker";
                String state = touching.isEmpty()
                        ? "Not linked"
                        : touching.stream()
                                        .mapToInt(e -> e.count() == null ? 0 : e.count())
                                        .sum()
                                + " link(s), "
                                + (tone == TopologyTone.OK
                                        ? "running"
                                        : tone == TopologyTone.UNKNOWN ? "state not reported" : "not all running");
                String vhost = uri.getRawPath() == null || uri.getRawPath().length() <= 1
                        ? null
                        : uri.getRawPath().substring(1);
                String host = id.substring("ext:".length());
                out.add(new TopologyNode(
                        id,
                        host,
                        TopologyNodeKind.EXTERNAL,
                        role,
                        List.of(EXTERNAL_GROUP),
                        null,
                        tone,
                        state,
                        null,
                        List.of(),
                        List.of(
                                new TopologyFact("node", "Node", host, host, TopologyFactKind.IDENTIFIER, null),
                                new TopologyFact("state", "State", state, null, TopologyFactKind.TEXT, null),
                                new TopologyFact("address", "Address", address, address, TopologyFactKind.CODE, null),
                                new TopologyFact("vhost", "Virtual host", vhost, null, TopologyFactKind.TEXT, null)),
                        List.of(new TopologyLink("Links", "rabbitmq/links")),
                        List.of(),
                        List.of()));
            });
            out.sort(Comparator.comparing(TopologyNode::id));
            return out;
        }
    }

    private static List<TopologyAttention> attention(List<TopologyNode> nodes, List<TopologyEdge> edges) {
        List<TopologyAttention> rows = new ArrayList<>();
        for (TopologyNode node : nodes) {
            if (node.kind() != TopologyNodeKind.EXTERNAL && node.tone() != TopologyTone.OK) {
                rows.add(new TopologyAttention(node.id(), node.name(), node.state(), node.tone(), null));
            }
        }
        for (TopologyEdge edge : edges) {
            if (edge.tone() == TopologyTone.DANGER || edge.tone() == TopologyTone.WARN) {
                rows.add(new TopologyAttention(
                        edge.id(),
                        edge.kind().wire(),
                        edge.words(),
                        edge.tone(),
                        edge.kind() == TopologyEdgeKind.PARTITION ? null : "rabbitmq/links"));
            }
        }
        return rows;
    }

    private static List<TopologyStripItem> stripItems(Map<String, NodeView> views, Links shovels, Links federation) {
        List<TopologyStripItem> items = new ArrayList<>();
        long alarms = views.values().stream().filter(v -> !v.alarms().isEmpty()).count();
        long partitioned =
                views.values().stream().filter(v -> !v.partitions().isEmpty()).count();
        items.add(new TopologyStripItem(
                "alarms",
                "Nodes in alarm",
                (double) alarms,
                TopologyUnit.COUNT,
                false,
                alarms > 0 ? TopologyTone.DANGER : TopologyTone.OK,
                null));
        items.add(new TopologyStripItem(
                "partitioned",
                "Nodes partitioned",
                (double) partitioned,
                TopologyUnit.COUNT,
                false,
                partitioned > 0 ? TopologyTone.DANGER : TopologyTone.OK,
                null));
        for (Links links : List.of(shovels, federation)) {
            String key = links.kind() == TopologyEdgeKind.SHOVEL ? "shovels" : "federationLinks";
            String label = links.kind() == TopologyEdgeKind.SHOVEL ? "Shovels" : "Federation links";
            if (links.failure() != null) {
                items.add(new TopologyStripItem(key, label, null, null, false, TopologyTone.UNKNOWN, links.failure()));
            } else if (links.remedy() == null) {
                items.add(new TopologyStripItem(
                        key,
                        label,
                        (double) links.items().size(),
                        TopologyUnit.COUNT,
                        links.truncated(),
                        TopologyTone.OK,
                        null));
            }
        }
        return items;
    }
}
