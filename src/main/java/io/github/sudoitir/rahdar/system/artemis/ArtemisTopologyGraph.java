package io.github.sudoitir.rahdar.system.artemis;

import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlProblem;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlSource;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.NodeMeasures;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSupport;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.LogicalNodeView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeEndpointView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.TopologyView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyAction;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyActionKey;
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
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyPriority;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStrip;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStripItem;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Artemis drawn as the neutral topology: HA pairs as groups, each endpoint a box with the liveness it is in, and the
 * replication from a primary to its backup as an edge. The words are the ones the topology screen has always used
 * for an endpoint, worked out here once so the screen, the table and the MCP tool cannot tell different stories.
 */
@Component
@RequiredArgsConstructor
public class ArtemisTopologyGraph implements TopologyGraphSource {

    static final String NOT_REPORTED = "Not reported";

    static final String STANDBY = "Standby: not serving";

    /** Looked up when asked: the cluster service reaches the system extensions, which list this bean. */
    private final ObjectProvider<ClusterService> clusters;

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return ArtemisModule.SYSTEM;
    }

    @Override
    public TopologyGraphView graph(UUID clusterId, Viewer viewer) {
        TopologyView topology = clusters.getObject().topology(clusterId);
        Partial<List<NodeDescription>> described;
        try {
            described = gateway.cluster(clusterId).nodes().describe(Scope.whole());
        } catch (RuntimeException e) {
            // The load is a bonus on the picture: a cluster whose read failed is still drawn, with it not reported.
            return build(topology, Instant.now(), null);
        }
        Map<String, Attributes> loads = new HashMap<>();
        described.value().forEach(n -> loads.put(n.node().value(), n.attributes()));
        return build(topology, Instant.now(), loads);
    }

    static TopologyGraphView build(TopologyView topology, Instant observedAt) {
        return build(topology, observedAt, Map.of());
    }

    /** The picture of a topology the caller may read whole, including where each node is reached. */
    /** @param loads each endpoint's reported load, by the endpoint's id; an endpoint not in it did not answer; null when no load was read */
    static TopologyGraphView build(TopologyView topology, Instant observedAt, Map<String, Attributes> loads) {
        List<LogicalNodeView> pairs = topology.nodes().stream()
                .sorted(Comparator.comparing(p -> p.artemisNodeId() == null ? "" : p.artemisNodeId()))
                .toList();
        List<TopologyGroup> groups = new ArrayList<>();
        List<TopologyNode> nodes = new ArrayList<>();
        List<TopologyEdge> edges = new ArrayList<>();
        List<TopologyAttention> attention = new ArrayList<>();
        int serving = 0;
        int answered = 0;
        int unmanaged = 0;
        int split = 0;
        int behind = 0;
        for (LogicalNodeView pair : pairs) {
            String groupId = "pair:" + groupName(pair);
            Verdict verdict = verdictOf(pair);
            groups.add(new TopologyGroup(
                    groupId, TopologyGroupKind.PAIR, groupLabel(pair), verdict.tone(), verdict.words(), null));
            if ("CRITICAL".equals(pair.splitBrain())) {
                split++;
            }
            if (pair.replicationBehind()) {
                behind++;
            }
            if (verdict.tone() != TopologyTone.OK) {
                attention.add(new TopologyAttention(groupId, groupLabel(pair), verdict.words(), verdict.tone(), null));
            }
            List<NodeEndpointView> ordered = pair.endpoints().stream()
                    .sorted(Comparator.comparing((NodeEndpointView e) -> !isServing(e))
                            .thenComparing(NodeEndpointView::name))
                    .toList();
            for (NodeEndpointView endpoint : ordered) {
                Liveness liveness = livenessOf(endpoint, pair);
                nodes.add(node(
                        endpoint,
                        pair,
                        groupId,
                        liveness,
                        loads == null ? null : loads.get(endpoint.id().toString()),
                        loads == null ? "Load was not read" : "Node not reached"));
                if (isServing(endpoint)) {
                    serving++;
                }
                if (endpoint.manageable() && endpoint.lastError() == null && endpoint.lastSeenAt() != null) {
                    answered++;
                }
                if (!endpoint.manageable()) {
                    unmanaged++;
                }
                if (liveness.kind() == LivenessKind.UNREACHABLE
                        || liveness.kind() == LivenessKind.STOPPED
                        || liveness.kind() == LivenessKind.NOT_POLLED) {
                    attention.add(new TopologyAttention(
                            nodeId(endpoint),
                            endpoint.name(),
                            liveness.text(),
                            liveness.tone() == null ? TopologyTone.UNKNOWN : liveness.tone(),
                            null));
                }
            }
            replication(pair, ordered).ifPresent(edges::add);
        }
        int total = nodes.size();
        List<TopologyStripItem> items = List.of(
                new TopologyStripItem(
                        "serving",
                        "Serving",
                        (double) serving,
                        TopologyUnit.COUNT,
                        false,
                        serving == 0 && total > 0 ? TopologyTone.DANGER : TopologyTone.OK,
                        null),
                new TopologyStripItem(
                        "splitBrain",
                        "Split brain",
                        (double) split,
                        TopologyUnit.COUNT,
                        false,
                        split > 0 ? TopologyTone.DANGER : TopologyTone.OK,
                        null),
                new TopologyStripItem(
                        "replicationBehind",
                        "Replication behind",
                        (double) behind,
                        TopologyUnit.COUNT,
                        false,
                        behind > 0 ? TopologyTone.WARN : TopologyTone.OK,
                        null),
                new TopologyStripItem(
                        "unmanaged",
                        "Without a management URL",
                        (double) unmanaged,
                        TopologyUnit.COUNT,
                        false,
                        unmanaged > 0 ? TopologyTone.WARN : TopologyTone.OK,
                        null));
        boolean complete = total > 0 && answered == total;
        List<TopologyTone> tones = new ArrayList<>();
        nodes.forEach(n -> tones.add(n.tone()));
        groups.forEach(g -> tones.add(g.tone()));
        items.forEach(i -> tones.add(i.tone()));
        TopologyTone stripTone = TopologyGraphSupport.stripTone(tones, nodes, answered, total, complete);
        return new TopologyGraphView(
                ArtemisModule.SYSTEM,
                observedAt,
                TopologyGraphSupport.signature(nodes, edges),
                complete,
                complete
                        ? null
                        : total == 0 ? "No node is registered." : answered + " of " + total + " nodes answered.",
                List.of(),
                List.of(),
                new TopologyStrip(stripTone, answered, total, items),
                columns(),
                groups,
                nodes,
                edges,
                0,
                attention);
    }

    private static List<TopologyColumn> columns() {
        return List.of(
                new TopologyColumn("node", "Node", TopologyFactKind.IDENTIFIER, TopologyPriority.ESSENTIAL),
                new TopologyColumn("role", "Role", TopologyFactKind.STATUS, TopologyPriority.HIGH),
                new TopologyColumn("pair", "Pair", TopologyFactKind.TEXT, TopologyPriority.HIGH),
                new TopologyColumn("liveness", "Liveness", TopologyFactKind.TEXT, TopologyPriority.HIGH),
                new TopologyColumn("version", "Version", TopologyFactKind.STATUS, TopologyPriority.LOW),
                new TopologyColumn("address", "Address", TopologyFactKind.CODE, TopologyPriority.LOW),
                new TopologyColumn("seen", "Last seen", TopologyFactKind.TIME, TopologyPriority.LOW),
                new TopologyColumn("nodeId", "Node ID", TopologyFactKind.IDENTIFIER, TopologyPriority.LOW));
    }

    private static TopologyNode node(
            NodeEndpointView endpoint,
            LogicalNodeView pair,
            String groupId,
            Liveness liveness,
            Attributes load,
            String unreached) {
        String role = roleOf(endpoint);
        String address = address(endpoint);
        String nodeId = endpoint.artemisNodeId() != null ? endpoint.artemisNodeId() : pair.artemisNodeId();
        String versionFlag = versionFlag(endpoint);
        String version = endpoint.version() == null
                ? "Unknown"
                : versionFlag == null ? endpoint.version() : endpoint.version() + " (" + versionFlag + ")";
        List<TopologyFact> facts = new ArrayList<>();
        facts.add(
                new TopologyFact("node", "Node", endpoint.name(), endpoint.name(), TopologyFactKind.IDENTIFIER, null));
        facts.add(new TopologyFact("role", "Role", role, role, TopologyFactKind.STATUS, null));
        facts.add(new TopologyFact("pair", "Pair", pairOf(endpoint, pair, role), null, TopologyFactKind.TEXT, null));
        facts.add(new TopologyFact("liveness", "Liveness", liveness.text(), null, TopologyFactKind.TEXT, null));
        facts.add(new TopologyFact(
                "version",
                "Version",
                version,
                endpoint.version() == null ? "" : endpoint.version(),
                TopologyFactKind.STATUS,
                versionNote(endpoint)));
        facts.add(new TopologyFact(
                "address",
                "Address",
                address == null ? NOT_REPORTED : address,
                address == null ? "" : address,
                TopologyFactKind.CODE,
                null));
        facts.add(new TopologyFact(
                "seen",
                "Last seen",
                endpoint.lastSeenAt() == null ? null : endpoint.lastSeenAt().toString(),
                endpoint.lastSeenAt() == null
                        ? Long.valueOf(0)
                        : Long.valueOf(endpoint.lastSeenAt().toEpochMilli()),
                TopologyFactKind.TIME,
                endpoint.lastSeenAt() == null ? "Never answered" : null));
        facts.add(new TopologyFact(
                "nodeId",
                "Node ID",
                nodeId == null ? NOT_REPORTED : nodeId,
                nodeId == null ? "" : nodeId,
                TopologyFactKind.IDENTIFIER,
                null));
        facts.add(new TopologyFact("origin", "Management URL", originOf(endpoint), null, TopologyFactKind.TEXT, null));
        facts.add(new TopologyFact(
                "jolokiaUrl", "Jolokia URL", endpoint.jolokiaUrl(), null, TopologyFactKind.CODE, null));
        facts.add(new TopologyFact("coreUrl", "Core URL", endpoint.coreUrl(), null, TopologyFactKind.CODE, null));
        facts.add(new TopologyFact("lastError", "Last error", endpoint.lastError(), null, TopologyFactKind.TEXT, null));
        List<TopologyAction> actions = endpoint.manageable()
                ? List.of()
                : List.of(new TopologyAction(TopologyActionKey.ADD_MANAGEMENT_URL, "Add management URL"));
        return new TopologyNode(
                nodeId(endpoint),
                endpoint.name(),
                TopologyNodeKind.BROKER,
                role,
                List.of(groupId),
                liveness.mark(),
                liveness.tone() == null
                        ? (liveness.kind() == LivenessKind.NOT_POLLED ? TopologyTone.UNKNOWN : TopologyTone.OK)
                        : liveness.tone(),
                liveness.label(),
                liveness.reason(),
                measures(endpoint, load, unreached),
                facts,
                List.of(),
                actions,
                List.of(endpoint.id().toString()));
    }

    /**
     * A node that answered and is not serving, a standby backup, has no memory, disk or connection figures worth
     * showing: the broker reports zero for what it does not hold. Those say so; its uptime and descriptors stay.
     */
    private static List<TopologyMeasure> measures(NodeEndpointView endpoint, Attributes load, String unreached) {
        List<TopologyMeasure> measures = NodeMeasures.of(load, unreached, NodeMeasures.DiskStyle.USED_RATIO);
        boolean standby = load != null && endpoint.manageable() && endpoint.lastError() == null && !endpoint.active();
        return standby ? NodeMeasures.notServing(measures, STANDBY) : measures;
    }

    static String nodeId(NodeEndpointView endpoint) {
        return "artemis:broker:" + endpoint.name();
    }

    private static String groupName(LogicalNodeView pair) {
        if (pair.artemisNodeId() != null) {
            return pair.artemisNodeId();
        }
        return pair.endpoints().isEmpty() ? "unknown" : pair.endpoints().get(0).name();
    }

    private static String groupLabel(LogicalNodeView pair) {
        List<String> names =
                pair.endpoints().stream().map(NodeEndpointView::name).sorted().toList();
        return names.size() == 1 ? names.get(0) : String.join(" and ", names);
    }

    private static Optional<TopologyEdge> replication(LogicalNodeView pair, List<NodeEndpointView> ordered) {
        if (ordered.size() < 2) {
            return Optional.empty();
        }
        NodeEndpointView primary = ordered.stream()
                .filter(e -> "PRIMARY".equals(e.haRole()))
                .findFirst()
                .orElse(null);
        NodeEndpointView backup = ordered.stream()
                .filter(e -> "BACKUP".equals(e.haRole()))
                .findFirst()
                .orElse(null);
        boolean directed = primary != null && backup != null;
        NodeEndpointView from = directed ? primary : ordered.get(0);
        NodeEndpointView to = directed ? backup : ordered.get(1);
        String fromId = nodeId(from);
        String toId = nodeId(to);
        if (!directed && fromId.compareTo(toId) > 0) {
            String swap = fromId;
            fromId = toId;
            toId = swap;
        }
        boolean critical = "CRITICAL".equals(pair.splitBrain());
        TopologyTone tone;
        String words;
        if (critical) {
            tone = TopologyTone.DANGER;
            words = "Replication broken: both nodes are serving";
        } else if (pair.replicationBehind()) {
            tone = TopologyTone.WARN;
            words = "Replication behind: the backup is not caught up";
        } else if (ordered.stream().anyMatch(e -> Boolean.TRUE.equals(e.replicaSync()))) {
            tone = TopologyTone.OK;
            words = "Replicating, in sync";
        } else {
            tone = TopologyTone.UNKNOWN;
            words = "Replication not reported";
        }
        return Optional.of(new TopologyEdge(
                "replication:" + fromId + "|" + toId,
                fromId,
                toId,
                TopologyEdgeKind.REPLICATION,
                tone,
                words,
                null,
                critical,
                directed));
    }

    /** An endpoint that answers and reports itself active: the one above the axis. */
    static boolean isServing(NodeEndpointView endpoint) {
        return endpoint.active() && endpoint.lastError() == null;
    }

    private static String roleOf(NodeEndpointView endpoint) {
        return switch (endpoint.haRole()) {
            case "PRIMARY" -> "Primary";
            case "BACKUP" -> "Backup";
            case "NONE" -> "Standalone";
            default -> "Unknown";
        };
    }

    /** The supported-range verdict as words. */
    static String versionNote(NodeEndpointView endpoint) {
        return endpoint.versionSupport() == BrokerVersion.Support.BELOW_MINIMUM
                ? "unsupported release: older than Rahdar supports"
                : endpoint.versionSupport() == BrokerVersion.Support.NEWER_THAN_TESTED
                        ? "newer release than Rahdar has tested"
                        : null;
    }

    private static String versionFlag(NodeEndpointView endpoint) {
        return endpoint.versionSupport() == BrokerVersion.Support.BELOW_MINIMUM
                ? "unsupported"
                : endpoint.versionSupport() == BrokerVersion.Support.NEWER_THAN_TESTED ? "untested" : null;
    }

    /** The management host and port, falling back to the Core URL; null when neither is known. */
    private static String address(NodeEndpointView endpoint) {
        String url = endpoint.jolokiaUrl();
        if (url != null && !url.isBlank()) {
            try {
                URI uri = URI.create(url);
                if (uri.getHost() != null) {
                    return uri.getPort() < 0 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
                }
            } catch (IllegalArgumentException _) {
                return url;
            }
            return url;
        }
        return endpoint.coreUrl();
    }

    private static List<NodeEndpointView> servingAlongside(NodeEndpointView endpoint, LogicalNodeView pair) {
        return pair.endpoints().stream()
                .filter(e -> !e.id().equals(endpoint.id()) && isServing(e))
                .toList();
    }

    enum LivenessKind {
        LIVE,
        SPLIT_BRAIN,
        IN_SYNC,
        BEHIND,
        STANDBY,
        STOPPED,
        UNREACHABLE,
        NOT_POLLED
    }

    /** What an endpoint is doing, in words: {@code label} for a box, {@code text} for the whole sentence. */
    record Liveness(LivenessKind kind, String label, String text, TopologyTone tone, String reason) {

        TopologyMark mark() {
            return switch (kind) {
                case LIVE -> TopologyMark.LIVE;
                case SPLIT_BRAIN -> TopologyMark.SPLIT;
                case BEHIND -> TopologyMark.BEHIND;
                case STOPPED, UNREACHABLE -> TopologyMark.DOWN;
                case NOT_POLLED -> TopologyMark.UNMANAGED;
                default -> TopologyMark.STANDBY;
            };
        }
    }

    static Liveness livenessOf(NodeEndpointView endpoint, LogicalNodeView pair) {
        if (!endpoint.manageable()) {
            String why = urlProblemWords(endpoint.urlProblem());
            return new Liveness(LivenessKind.NOT_POLLED, "Not polled", "Not polled: " + why, null, why);
        }
        if (endpoint.lastErrorKind() == BrokerConnectionException.Kind.CREDENTIALS_REJECTED) {
            return new Liveness(
                    LivenessKind.UNREACHABLE,
                    "Credentials rejected",
                    "The broker rejected the management account",
                    TopologyTone.WARN,
                    endpoint.lastError());
        }
        if (endpoint.lastError() != null) {
            return new Liveness(
                    LivenessKind.UNREACHABLE,
                    "Unreachable",
                    "Unreachable: " + endpoint.lastError(),
                    TopologyTone.WARN,
                    endpoint.lastError());
        }
        if ("STOPPED".equals(endpoint.state())) {
            return new Liveness(LivenessKind.STOPPED, "Stopped", "Stopped", TopologyTone.WARN, null);
        }
        return endpoint.active() ? active(endpoint, pair) : passive(endpoint);
    }

    private static Liveness active(NodeEndpointView endpoint, LogicalNodeView pair) {
        if ("CRITICAL".equals(pair.splitBrain())) {
            List<String> others = servingAlongside(endpoint, pair).stream()
                    .map(NodeEndpointView::name)
                    .toList();
            return new Liveness(
                    LivenessKind.SPLIT_BRAIN,
                    "Split brain",
                    others.isEmpty()
                            ? "Split brain: two nodes are serving"
                            : "Split brain: serving alongside " + String.join(", ", others),
                    TopologyTone.DANGER,
                    null);
        }
        if ("SUSPECTED".equals(pair.splitBrain())) {
            return new Liveness(
                    LivenessKind.LIVE,
                    "Live, split brain suspected",
                    "Live, serving; split brain suspected: two nodes report active",
                    TopologyTone.WARN,
                    null);
        }
        return new Liveness(LivenessKind.LIVE, "Live, serving", "Live, serving", null, null);
    }

    private static Liveness passive(NodeEndpointView endpoint) {
        if (Boolean.FALSE.equals(endpoint.replicaSync())) {
            return new Liveness(
                    LivenessKind.BEHIND, "Backup, not caught up", "Backup, not caught up", TopologyTone.WARN, null);
        }
        if ("BACKUP".equals(endpoint.haRole()) && Boolean.TRUE.equals(endpoint.replicaSync())) {
            return new Liveness(
                    LivenessKind.IN_SYNC, "Backup, replicating, in sync", "Backup, replicating, in sync", null, null);
        }
        return new Liveness(LivenessKind.STANDBY, "Standby", "Standby", null, null);
    }

    /** How the pair stands as a whole, in one sentence, with the tone that repeats it. */
    record Verdict(String words, TopologyTone tone) {}

    static Verdict verdictOf(LogicalNodeView pair) {
        if ("CRITICAL".equals(pair.splitBrain())) {
            return new Verdict("Split brain: two nodes are serving", TopologyTone.DANGER);
        }
        if ("SUSPECTED".equals(pair.splitBrain())) {
            return new Verdict("Split brain suspected: two nodes report active", TopologyTone.WARN);
        }
        if (pair.replicationBehind()) {
            return new Verdict("Replication is behind", TopologyTone.WARN);
        }
        long serving = pair.endpoints().stream()
                .filter(ArtemisTopologyGraph::isServing)
                .count();
        int count = pair.endpoints().size();
        String words = serving + " of " + count + (count == 1 ? " node" : " nodes") + " serving";
        boolean polled = pair.endpoints().stream().anyMatch(NodeEndpointView::manageable);
        if (!polled) {
            return new Verdict(words, TopologyTone.UNKNOWN);
        }
        return new Verdict(words, serving == 0 ? TopologyTone.DANGER : TopologyTone.OK);
    }

    private static String pairStateOf(LogicalNodeView pair) {
        if ("CRITICAL".equals(pair.splitBrain())) {
            return "split brain: both serving";
        }
        if ("SUSPECTED".equals(pair.splitBrain())) {
            return "split brain suspected";
        }
        if (pair.replicationBehind()) {
            return "replication behind";
        }
        return pair.endpoints().stream().anyMatch(e -> Boolean.TRUE.equals(e.replicaSync()))
                ? "in sync"
                : "replication not reported";
    }

    static String pairOf(NodeEndpointView endpoint, LogicalNodeView pair, String role) {
        List<String> others = pair.endpoints().stream()
                .filter(e -> !e.id().equals(endpoint.id()))
                .map(NodeEndpointView::name)
                .toList();
        if (others.isEmpty()) {
            return "Backup".equals(role) ? "no pair: its primary is not seen" : "no pair (standalone)";
        }
        return "paired with " + String.join(", ", others) + ", " + pairStateOf(pair);
    }

    static String originOf(NodeEndpointView endpoint) {
        String source = urlSourceWords(endpoint.urlSource());
        if (source != null) {
            return source;
        }
        return endpoint.urlProblem() != null
                ? "No management URL: " + urlProblemWords(endpoint.urlProblem())
                : "No management URL yet";
    }

    static String urlSourceWords(ManagementUrlSource source) {
        if (source == null) {
            return null;
        }
        return switch (source) {
            case SEED -> "From the registered seed address";
            case DERIVED -> "Derived from the management URL pattern";
            case MANUAL -> "Management URL set by hand";
        };
    }

    /** The reason a node has no management URL, as a clause that follows "because". */
    static String urlProblemWords(ManagementUrlProblem problem) {
        if (problem == null) {
            return "no management URL";
        }
        return switch (problem) {
            case NO_PATTERN -> "the cluster has no management URL pattern to derive one from";
            case UNREACHABLE -> "nothing answered at the address the pattern gives";
            case CREDENTIALS_REJECTED -> "the broker at the address the pattern gives rejected the management account";
            case WRONG_ENDPOINT -> "the address the pattern gives did not answer as an Artemis management endpoint";
            case TLS_FAILED -> "the TLS handshake with the address the pattern gives failed";
            case OTHER_BROKER -> "a different broker answered at the address the pattern gives";
        };
    }
}
