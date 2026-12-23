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
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

    static final String LINKS_HIDDEN = "Links of virtual hosts that this account may not enter are not drawn.";

    static final String NOT_RUNNING = "Not running";

    private static final String NOT_REACHED = "Not reached";
    private static final String NODE_NOT_REACHED = "Node not reached";
    private static final String BROKER_PREFIX = "rabbitmq:broker:";
    private static final String RUNNING = "running";
    private static final int MAX_REASONS = 3;
    private static final String LINKS_UNREAD = "Links could not be read: ";
    private static final String KEY_NODE = "node";
    private static final String LABEL_NODE = "Node";
    private static final String KEY_STATE = "state";
    private static final String LABEL_STATE = "State";
    private static final String LINKS_PATH = "rabbitmq/links";

    static final String CLUSTER_GROUP = "cluster:nodes";

    /** What a host name or address may hold; anything else is shown as unknown rather than echoed. */
    private static final String HOST = "[A-Za-z0-9._\\-:\\[\\]]+";

    static final String EXTERNAL_GROUP = "external:brokers";

    /** What a cluster that did not answer signs as, so a viewer refetches and sees it. */
    static final String UNREACHABLE_SIGNAL = "unreachable";

    private final BrokerGateway gateway;
    private final ListGaps gaps;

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

    /**
     * What the scrape reads of the links: each shovel's and federation link's id and state word, never an address, and
     * no counter or time, so it moves only when a link starts, stops or appears. A read that failed signs as "unread".
     */
    static String linkSignal(ClusterConnection connection) {
        try {
            return linkSignal(List.of(
                    links(connection, RabbitMqIds.SHOVEL, TopologyEdgeKind.SHOVEL, RabbitMqShovels.REMEDY),
                    links(
                            connection,
                            RabbitMqIds.FEDERATION_LINK,
                            TopologyEdgeKind.FEDERATION,
                            RabbitMqFederation.REMEDY)));
        } catch (RuntimeException _) {
            return "links:unread";
        }
    }

    static String linkSignal(List<Links> kinds) {
        StringBuilder text = new StringBuilder("links:");
        for (Links links : kinds) {
            if (links.failure() != null) {
                text.append(links.kind().wire()).append("|unread;");
            }
            links.items().stream()
                    .map(resource -> row(links.kind(), resource))
                    .sorted(Comparator.comparing((LinkRow row) -> row.kind().wire())
                            .thenComparing(LinkRow::vhost)
                            .thenComparing(LinkRow::name))
                    .forEach(row -> text.append(row.kind().wire())
                            .append('|')
                            .append(row.vhost())
                            .append('|')
                            .append(row.name())
                            .append('|')
                            .append(row.state())
                            .append(';'));
        }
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
        // A note names no virtual host, so it is the same for every viewer.
        List<String> notes = gaps.any(clusterId, RabbitMqIds.SHOVEL) ? List.of(LINKS_HIDDEN) : List.of();
        return build(described, shovels, federation, notes, Instant.now());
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
            // The exception's own text can carry an address, and an address a credential: only fixed words are sent.
            return new Links(edge, List.of(), false, null, TopologyGraphSupport.failureWords(e));
        }
    }

    /** One kind of link as read: what was found, whether the read stopped at its cap, and why it could not be read. */
    record Links(TopologyEdgeKind kind, List<Resource> items, boolean truncated, String remedy, String failure) {}

    // ---- the picture --------------------------------------------------------------------------------------------

    /** The cluster's own nodes as read: their boxes, their views by name, and the cluster's name. */
    private record Cluster(List<TopologyNode> nodes, Map<String, NodeView> views, String name) {}

    /** What the links drew: the other brokers, and how many links the cap and the unreadable ones left out. */
    private record Drawn(Externals externals, int omitted, boolean truncated) {}

    /** Whether the picture is whole, and when it is not, why. */
    private record Completeness(boolean complete, String reason, int answered, int total) {}

    static TopologyGraphView build(
            Partial<List<NodeDescription>> described, Links shovels, Links federation, Instant observedAt) {
        return build(described, shovels, federation, List.of(), observedAt);
    }

    private static TopologyGraphView build(
            Partial<List<NodeDescription>> described,
            Links shovels,
            Links federation,
            List<String> known,
            Instant observedAt) {
        List<String> notes = new ArrayList<>(known);
        Cluster cluster = cluster(described);
        List<TopologyNode> nodes = new ArrayList<>(cluster.nodes());
        List<TopologyEdge> edges = new ArrayList<>(partitionEdges(cluster.views()));
        String anchor = nodes.isEmpty() ? null : nodes.getFirst().id();
        Drawn drawn = drawLinks(List.of(shovels, federation), anchor, edges, notes);
        List<TopologyNode> externalNodes = drawn.externals().nodes(edges);
        nodes.addAll(externalNodes);

        long running =
                cluster.views().values().stream().filter(NodeView::running).count();
        List<TopologyGroup> groups = groups(cluster, nodes, externalNodes);
        String linkFailure = shovels.failure() != null ? shovels.failure() : federation.failure();
        Completeness completeness = completeness(cluster, (int) running, drawn, linkFailure, notes);
        List<TopologyStripItem> items = stripItems(cluster.views(), shovels, federation);
        TopologyStrip strip = strip(nodes, groups, items, completeness);
        if (linkFailure != null) {
            notes.add(LINKS_UNREAD + linkFailure);
        }
        TopologyGraphSupport.mixedVersionsNote(nodes).ifPresent(notes::add);
        return new TopologyGraphView(
                RabbitMqModule.SYSTEM,
                observedAt,
                TopologyGraphSupport.signature(nodes, edges),
                completeness.complete(),
                completeness.reason(),
                TopologyGraphSupport.notesWithout(notes, completeness.reason()),
                List.of(),
                strip,
                columns(),
                TopologyGraphSupport.withMixedVersions(groups, nodes),
                nodes,
                edges,
                drawn.omitted(),
                attention(nodes, edges));
    }

    /**
     * How a node that is not running reads: a warning while a majority of the nodes still runs, danger once fewer than
     * a majority does, which is when the cluster cannot keep its replicated queues.
     */
    private static TopologyTone downTone(Partial<List<NodeDescription>> described) {
        Set<String> names = new HashSet<>();
        long running = described.value().stream()
                .filter(description -> {
                    names.add(description.nativeId());
                    return RabbitMqNodes.view(description).running();
                })
                .count();
        long failed = described.failures().keySet().stream()
                .filter(id -> !names.contains(id.value()))
                .count();
        long total = described.value().size() + failed;
        return running * 2 > total ? TopologyTone.WARN : TopologyTone.DANGER;
    }

    private static Cluster cluster(Partial<List<NodeDescription>> described) {
        TopologyTone down = downTone(described);
        List<TopologyNode> nodes = new ArrayList<>();
        Map<String, NodeView> views = new TreeMap<>();
        String clusterName = null;
        for (NodeDescription description : described.value()) {
            NodeView view = RabbitMqNodes.view(description);
            views.put(view.name(), view);
            if (clusterName == null) {
                clusterName = description.membership().group().orElse(null);
            }
            nodes.add(node(view, description.attributes(), description.nativeId(), down));
        }
        described.failures().forEach((id, failure) -> {
            if (!views.containsKey(id.value())) {
                nodes.add(unreached(id.value(), TopologyGraphSupport.failureWords(failure), down));
            }
        });
        nodes.sort(Comparator.comparing(TopologyNode::id));
        return new Cluster(nodes, views, clusterName);
    }

    /** The links as edges to the other brokers, in the notes what could not be drawn. */
    private static Drawn drawLinks(List<Links> kinds, String anchor, List<TopologyEdge> edges, List<String> notes) {
        List<LinkRow> rows = new ArrayList<>();
        for (Links links : kinds) {
            if (links.remedy() != null) {
                notes.add(links.remedy());
            }
            links.items().forEach(resource -> rows.add(row(links.kind(), resource)));
        }
        boolean truncated = kinds.stream().anyMatch(Links::truncated);
        List<LinkRow> kept = rows.size() > LINK_CAP ? rows.subList(0, LINK_CAP) : rows;
        int omitted = rows.size() - kept.size();
        Externals externals = new Externals();
        Map<String, List<LinkRow>> byEdge = new LinkedHashMap<>();
        int inCluster = 0;
        int unreadable = 0;
        for (LinkRow row : kept) {
            // A federation link's own end is this cluster: its upstream is the source and it feeds the cluster.
            String from = endpointId(row.source(), anchor, externals, row.kind());
            String to = row.kind() == TopologyEdgeKind.FEDERATION
                    ? anchor
                    : endpointId(row.target(), anchor, externals, row.kind());
            if (from == null || to == null) {
                unreadable++;
            } else if (from.equals(to)) {
                inCluster++;
            } else {
                byEdge.computeIfAbsent(row.kind().wire() + ":" + from + "|" + to, _ -> new ArrayList<>())
                        .add(row);
            }
        }
        byEdge.forEach((id, group) -> edges.add(linkEdge(id, group)));
        addCountNote(notes, inCluster, " link joins", " links join", " queues or exchanges of this cluster");
        addCountNote(notes, unreadable, " link names", " links name", " no readable end");
        if (omitted > 0 || truncated) {
            notes.add(LINKS_CAPPED);
        }
        return new Drawn(externals, omitted, truncated);
    }

    private static void addCountNote(List<String> notes, int count, String one, String many, String what) {
        if (count > 0) {
            notes.add(count + (count == 1 ? one : many) + what + ", so it is not listed as a link between nodes.");
        }
    }

    /** What the count cannot say: which nodes are not well and how; nothing when every node is. */
    private static String troubled(List<TopologyNode> nodes) {
        List<String> reasons = nodes.stream()
                .filter(n -> n.kind() != TopologyNodeKind.EXTERNAL && n.tone() != TopologyTone.OK)
                .map(n -> n.name() + ": " + n.state())
                .toList();
        if (reasons.isEmpty()) {
            return null;
        }
        String shown = String.join("; ", reasons.subList(0, Math.min(reasons.size(), MAX_REASONS)));
        return reasons.size() > MAX_REASONS ? shown + " and " + (reasons.size() - MAX_REASONS) + " more" : shown;
    }

    private static List<TopologyGroup> groups(
            Cluster cluster, List<TopologyNode> nodes, List<TopologyNode> externalNodes) {
        List<TopologyTone> clusterTones = nodes.stream()
                .filter(n -> n.kind() != TopologyNodeKind.EXTERNAL)
                .map(TopologyNode::tone)
                .toList();
        String label = cluster.name() == null ? "RabbitMQ cluster" : "RabbitMQ cluster " + cluster.name();
        List<TopologyGroup> groups = new ArrayList<>();
        groups.add(new TopologyGroup(
                CLUSTER_GROUP,
                TopologyGroupKind.CLUSTER,
                label,
                TopologyGraphSupport.worst(clusterTones),
                troubled(nodes),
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
        return groups;
    }

    private static Completeness completeness(
            Cluster cluster, int running, Drawn drawn, String linkFailure, List<String> notes) {
        int total = (int) cluster.nodes().stream()
                .filter(n -> n.kind() != TopologyNodeKind.EXTERNAL)
                .count();
        int unanswered = total - running;
        String nodesReason = unanswered + " of " + total + " nodes " + (unanswered == 1 ? "is" : "are")
                + " not running or did not answer.";
        boolean capped = drawn.omitted() > 0 || drawn.truncated();
        boolean complete = unanswered == 0 && !capped && linkFailure == null;
        if (unanswered > 0) {
            notes.add(nodesReason);
        }
        return new Completeness(complete, reason(unanswered > 0, nodesReason, linkFailure, capped), running, total);
    }

    private static String reason(boolean nodesDown, String nodesReason, String linkFailure, boolean capped) {
        if (nodesDown) {
            return nodesReason;
        }
        if (linkFailure != null) {
            return LINKS_UNREAD + linkFailure;
        }
        return capped ? LINKS_CAPPED : null;
    }

    private static TopologyStrip strip(
            List<TopologyNode> nodes,
            List<TopologyGroup> groups,
            List<TopologyStripItem> items,
            Completeness completeness) {
        // Another broker's link whose state is not read says nothing of this cluster, so it does not lower its strip.
        List<TopologyNode> clusterNodes = nodes.stream()
                .filter(n -> n.kind() != TopologyNodeKind.EXTERNAL)
                .toList();
        List<TopologyTone> tones = new ArrayList<>();
        clusterNodes.forEach(n -> tones.add(n.tone()));
        groups.stream()
                .filter(g -> g.kind() != TopologyGroupKind.EXTERNAL || g.tone() != TopologyTone.UNKNOWN)
                .forEach(g -> tones.add(g.tone()));
        items.forEach(i -> tones.add(i.tone()));
        TopologyTone tone = TopologyGraphSupport.stripTone(
                tones, clusterNodes, completeness.answered(), completeness.total(), completeness.complete());
        return new TopologyStrip(tone, completeness.answered(), completeness.total(), items);
    }

    private static List<TopologyColumn> columns() {
        return List.of(
                new TopologyColumn(KEY_NODE, LABEL_NODE, TopologyFactKind.IDENTIFIER, TopologyPriority.ESSENTIAL),
                new TopologyColumn(KEY_STATE, LABEL_STATE, TopologyFactKind.TEXT, TopologyPriority.HIGH),
                new TopologyColumn("version", "Version", TopologyFactKind.STATUS, TopologyPriority.NORMAL),
                new TopologyColumn("listeners", "Listeners", TopologyFactKind.CODE, TopologyPriority.LOW));
    }

    private static TopologyNode node(NodeView view, Attributes attributes, String nativeId, TopologyTone down) {
        TopologyTone tone;
        TopologyMark mark;
        List<String> parts = new ArrayList<>();
        if (!view.running()) {
            tone = down;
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
                new TopologyFact(KEY_NODE, LABEL_NODE, view.name(), view.name(), TopologyFactKind.IDENTIFIER, null),
                new TopologyFact(KEY_STATE, LABEL_STATE, state, null, TopologyFactKind.TEXT, null),
                new TopologyFact(
                        "version",
                        "Version",
                        view.version(),
                        view.version() == null ? "" : view.version(),
                        TopologyFactKind.STATUS,
                        null),
                new TopologyFact(
                        "listeners",
                        "Listeners",
                        listeners.isEmpty() ? null : listeners,
                        listeners,
                        TopologyFactKind.CODE,
                        null));
        return new TopologyNode(
                BROKER_PREFIX + nativeId,
                view.name(),
                TopologyNodeKind.BROKER,
                "Cluster node",
                List.of(CLUSTER_GROUP),
                mark,
                tone,
                state,
                null,
                NodeMeasures.of(attributes, NODE_NOT_REACHED, NodeMeasures.DiskStyle.FREE_BYTES),
                facts,
                List.of(),
                List.of(),
                List.of());
    }

    private static String listener(Listener listener) {
        return listener.port() == 0 ? listener.protocol() : listener.protocol() + " " + listener.port();
    }

    private static TopologyNode unreached(String name, String why, TopologyTone down) {
        return new TopologyNode(
                BROKER_PREFIX + name,
                name,
                TopologyNodeKind.BROKER,
                "Cluster node",
                List.of(CLUSTER_GROUP),
                TopologyMark.DOWN,
                down,
                NOT_REACHED,
                why,
                NodeMeasures.of(null, NODE_NOT_REACHED, NodeMeasures.DiskStyle.FREE_BYTES),
                List.of(
                        new TopologyFact(KEY_NODE, LABEL_NODE, name, name, TopologyFactKind.IDENTIFIER, null),
                        new TopologyFact(KEY_STATE, LABEL_STATE, NOT_REACHED, null, TopologyFactKind.TEXT, why)),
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
                String a = BROKER_PREFIX + view.name();
                String b = BROKER_PREFIX + other;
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
                .map(c -> c.status() == ConditionStatus.TRUE ? RUNNING : c.reason())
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
        if (lower.equals(RUNNING)) {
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
            String id = "ext:" + host + ":" + port(uri);
            uris.putIfAbsent(id, uri);
            kinds.merge(id, kind, (a, b) -> a == TopologyEdgeKind.FEDERATION ? a : b);
            return id;
        }

        private static int port(URI uri) {
            if (uri.getPort() >= 0) {
                return uri.getPort();
            }
            return "amqps".equals(RabbitMqShovels.scheme(uri)) ? 5671 : 5672;
        }

        List<TopologyNode> nodes(List<TopologyEdge> edges) {
            List<TopologyNode> out = new ArrayList<>();
            uris.forEach((id, uri) -> out.add(externalNode(id, uri, edges)));
            out.sort(Comparator.comparing(TopologyNode::id));
            return out;
        }

        private TopologyNode externalNode(String id, URI uri, List<TopologyEdge> edges) {
            List<TopologyEdge> touching = edges.stream()
                    .filter(e -> e.from().equals(id) || e.to().equals(id))
                    .toList();
            TopologyTone tone = touching.isEmpty()
                    ? TopologyTone.UNKNOWN
                    : TopologyGraphSupport.worst(
                            touching.stream().map(TopologyEdge::tone).toList());
            String state = touching.isEmpty() ? "Not linked" : linkState(touching, tone);
            String address = RabbitMqShovels.withoutCredentials(uri);
            String role = kinds.get(id) == TopologyEdgeKind.FEDERATION ? "Upstream" : "Remote broker";
            String path = uri.getRawPath();
            String vhost = path == null || path.length() <= 1 ? null : path.substring(1);
            String host = id.substring("ext:".length());
            return new TopologyNode(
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
                            new TopologyFact(KEY_NODE, LABEL_NODE, host, host, TopologyFactKind.IDENTIFIER, null),
                            new TopologyFact(KEY_STATE, LABEL_STATE, state, null, TopologyFactKind.TEXT, null),
                            new TopologyFact("address", "Address", address, address, TopologyFactKind.CODE, null),
                            new TopologyFact("vhost", "Virtual host", vhost, null, TopologyFactKind.TEXT, null)),
                    List.of(new TopologyLink("Links", LINKS_PATH)),
                    List.of(),
                    List.of());
        }

        private static String linkState(List<TopologyEdge> touching, TopologyTone tone) {
            int links = touching.stream()
                    .mapToInt(e -> e.count() == null ? 0 : e.count())
                    .sum();
            String words = "not all running";
            if (tone == TopologyTone.OK) {
                words = RUNNING;
            } else if (tone == TopologyTone.UNKNOWN) {
                words = "state not reported";
            }
            return links + " link(s), " + words;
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
                        edge.kind() == TopologyEdgeKind.PARTITION ? null : LINKS_PATH));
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
