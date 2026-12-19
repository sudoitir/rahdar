package io.github.sudoitir.rahdar.system.artemis;

import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion.Support;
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

    private static final String STANDBY_WORD = "Standby";

    private static final String CRITICAL = "CRITICAL";
    private static final String SUSPECTED = "SUSPECTED";
    private static final String PRIMARY = "PRIMARY";
    private static final String BACKUP = "BACKUP";

    private static final String REPLICATION_UNKNOWN = "Replication state unknown";
    private static final String REPLICATION_UNKNOWN_LOWER = "replication state unknown";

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
        } catch (RuntimeException _) {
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

    /**
     * The picture of a topology the caller may read whole, including where each node is reached.
     *
     * @param loads each endpoint's reported load, by the endpoint's id; an endpoint not in it did not answer; null
     *     when no load was read
     */
    static TopologyGraphView build(TopologyView topology, Instant observedAt, Map<String, Attributes> loads) {
        Drawing drawing = new Drawing(loads);
        topology.nodes().stream()
                .sorted(Comparator.comparing(p -> p.artemisNodeId() == null ? "" : p.artemisNodeId()))
                .forEach(drawing::pair);
        int total = drawing.nodes.size();
        int answered = drawing.answered;
        List<TopologyStripItem> items = drawing.stripItems();
        boolean complete = total > 0 && answered == total;
        List<TopologyTone> tones = new ArrayList<>();
        drawing.nodes.forEach(n -> tones.add(n.tone()));
        drawing.groups.forEach(g -> tones.add(g.tone()));
        items.forEach(i -> tones.add(i.tone()));
        TopologyTone stripTone = TopologyGraphSupport.stripTone(tones, drawing.nodes, answered, total, complete);
        return new TopologyGraphView(
                ArtemisModule.SYSTEM,
                observedAt,
                TopologyGraphSupport.signature(drawing.nodes, drawing.edges),
                complete,
                complete ? null : incompleteReason(total, answered),
                TopologyGraphSupport.mixedVersionsNote(drawing.nodes).stream().toList(),
                List.of(),
                new TopologyStrip(stripTone, answered, total, items),
                columns(),
                TopologyGraphSupport.withMixedVersions(drawing.groups, drawing.nodes),
                drawing.nodes,
                drawing.edges,
                0,
                drawing.attention);
    }

    private static String incompleteReason(int total, int answered) {
        if (total == 0) {
            return "No node is registered.";
        }
        return answered + " of " + total + " nodes answered.";
    }

    /** The pairs drawn one at a time, with what the strip counts of them. */
    private static final class Drawing {

        private final Map<String, Attributes> loads;
        private final List<TopologyGroup> groups = new ArrayList<>();
        private final List<TopologyNode> nodes = new ArrayList<>();
        private final List<TopologyEdge> edges = new ArrayList<>();
        private final List<TopologyAttention> attention = new ArrayList<>();
        private int serving;
        private int answered;
        private int unmanaged;
        private int split;
        private int behind;

        Drawing(Map<String, Attributes> loads) {
            this.loads = loads;
        }

        void pair(LogicalNodeView pair) {
            String groupId = "pair:" + groupName(pair);
            Verdict verdict = verdictOf(pair);
            groups.add(new TopologyGroup(
                    groupId, TopologyGroupKind.PAIR, groupLabel(pair), verdict.tone(), verdict.words(), null));
            split += CRITICAL.equals(pair.splitBrain()) ? 1 : 0;
            behind += pair.replicationBehind() ? 1 : 0;
            if (verdict.tone() != TopologyTone.OK) {
                attention.add(new TopologyAttention(groupId, groupLabel(pair), verdict.words(), verdict.tone(), null));
            }
            List<NodeEndpointView> ordered = pair.endpoints().stream()
                    .sorted(Comparator.comparing((NodeEndpointView e) -> !PRIMARY.equals(e.haRole()))
                            .thenComparing(NodeEndpointView::name))
                    .toList();
            ordered.forEach(endpoint -> endpoint(endpoint, pair, groupId));
            replication(pair, ordered).ifPresent(edges::add);
        }

        private void endpoint(NodeEndpointView endpoint, LogicalNodeView pair, String groupId) {
            Liveness liveness = livenessOf(endpoint, pair);
            Attributes load = loads == null ? null : loads.get(endpoint.id().toString());
            String unreached = loads == null ? "Load was not read" : "Node not reached";
            nodes.add(node(endpoint, pair, groupId, liveness, load, unreached));
            serving += isServing(endpoint) ? 1 : 0;
            answered += endpoint.manageable() && endpoint.lastError() == null && endpoint.lastSeenAt() != null ? 1 : 0;
            unmanaged += endpoint.manageable() ? 0 : 1;
            if (needsAttention(liveness)) {
                attention.add(new TopologyAttention(
                        nodeId(endpoint), endpoint.name(), liveness.text(), toneOrUnknown(liveness), null));
            }
        }

        private static boolean needsAttention(Liveness liveness) {
            return liveness.kind() == LivenessKind.UNREACHABLE
                    || liveness.kind() == LivenessKind.STOPPED
                    || liveness.kind() == LivenessKind.NOT_POLLED;
        }

        List<TopologyStripItem> stripItems() {
            return List.of(
                    count(
                            "serving",
                            "Serving",
                            serving,
                            serving == 0 && !nodes.isEmpty() ? TopologyTone.DANGER : TopologyTone.OK),
                    count("splitBrain", "Split brain", split, split > 0 ? TopologyTone.DANGER : TopologyTone.OK),
                    count(
                            "replicationBehind",
                            "Replication behind",
                            behind,
                            behind > 0 ? TopologyTone.WARN : TopologyTone.OK),
                    count(
                            "unmanaged",
                            "Without a management URL",
                            unmanaged,
                            unmanaged > 0 ? TopologyTone.WARN : TopologyTone.OK));
        }

        private static TopologyStripItem count(String key, String label, int value, TopologyTone tone) {
            return new TopologyStripItem(key, label, (double) value, TopologyUnit.COUNT, false, tone, null);
        }

        /** The tone a liveness carries, or unknown when it says none. */
        private static TopologyTone toneOrUnknown(Liveness liveness) {
            return liveness.tone() == null ? TopologyTone.UNKNOWN : liveness.tone();
        }

        private static TopologyNode node(
                NodeEndpointView endpoint,
                LogicalNodeView pair,
                String groupId,
                Liveness liveness,
                Attributes load,
                String unreached) {
            String role = roleOf(endpoint);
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
                    nodeTone(liveness),
                    liveness.label(),
                    liveness.reason(),
                    measures(endpoint, load, unreached),
                    facts(endpoint, pair, role, liveness),
                    List.of(),
                    actions,
                    List.of(endpoint.id().toString()));
        }

        private static List<TopologyFact> facts(
                NodeEndpointView endpoint, LogicalNodeView pair, String role, Liveness liveness) {
            String address = address(endpoint);
            String nodeId = endpoint.artemisNodeId() != null ? endpoint.artemisNodeId() : pair.artemisNodeId();
            Instant seen = endpoint.lastSeenAt();
            List<TopologyFact> facts = new ArrayList<>();
            facts.add(new TopologyFact(
                    "node", "Node", endpoint.name(), endpoint.name(), TopologyFactKind.IDENTIFIER, null));
            facts.add(new TopologyFact("role", "Role", role, role, TopologyFactKind.STATUS, null));
            facts.add(
                    new TopologyFact("pair", "Pair", pairOf(endpoint, pair, role), null, TopologyFactKind.TEXT, null));
            facts.add(new TopologyFact("liveness", "Liveness", liveness.text(), null, TopologyFactKind.TEXT, null));
            facts.add(new TopologyFact(
                    "version",
                    "Version",
                    versionLabel(endpoint),
                    endpoint.version() == null ? "" : endpoint.version(),
                    TopologyFactKind.STATUS,
                    versionNote(endpoint)));
            facts.add(reported("address", "Address", address, TopologyFactKind.CODE));
            facts.add(new TopologyFact(
                    "seen",
                    "Last seen",
                    seen == null ? null : seen.toString(),
                    seen == null ? Long.valueOf(0) : Long.valueOf(seen.toEpochMilli()),
                    TopologyFactKind.TIME,
                    seen == null ? "Never answered" : null));
            facts.add(reported("nodeId", "Node ID", nodeId, TopologyFactKind.IDENTIFIER));
            facts.add(new TopologyFact(
                    "origin", "Management URL", originOf(endpoint), null, TopologyFactKind.TEXT, null));
            facts.add(new TopologyFact(
                    "jolokiaUrl", "Jolokia URL", endpoint.jolokiaUrl(), null, TopologyFactKind.CODE, null));
            facts.add(new TopologyFact("coreUrl", "Core URL", endpoint.coreUrl(), null, TopologyFactKind.CODE, null));
            facts.add(new TopologyFact(
                    "lastError", "Last error", endpoint.lastError(), null, TopologyFactKind.TEXT, null));
            return facts;
        }

        /** A fact the broker may not have reported: it then reads "Not reported" and sorts first. */
        private static TopologyFact reported(String key, String label, String value, TopologyFactKind kind) {
            return new TopologyFact(
                    key, label, value == null ? NOT_REPORTED : value, value == null ? "" : value, kind, null);
        }

        /**
         * A node that answered and is not serving, a standby backup, has no memory, disk or connection figures worth
         * showing: the broker reports zero for what it does not hold. Those say so; its uptime and descriptors stay.
         */
        private static List<TopologyMeasure> measures(NodeEndpointView endpoint, Attributes load, String unreached) {
            List<TopologyMeasure> measures = NodeMeasures.of(load, unreached, NodeMeasures.DiskStyle.USED_RATIO);
            boolean standby =
                    load != null && endpoint.manageable() && endpoint.lastError() == null && !endpoint.active();
            return standby ? NodeMeasures.notServing(measures, STANDBY) : measures;
        }

        private static String groupName(LogicalNodeView pair) {
            if (pair.artemisNodeId() != null) {
                return pair.artemisNodeId();
            }
            return pair.endpoints().isEmpty()
                    ? "unknown"
                    : pair.endpoints().get(0).name();
        }

        /** The configured primary's name without its port and " pair"; the sorted names when none is designated. */
        private static String groupLabel(LogicalNodeView pair) {
            Optional<String> primary = pair.endpoints().stream()
                    .filter(e -> PRIMARY.equals(e.haRole()))
                    .map(NodeEndpointView::name)
                    .sorted()
                    .findFirst();
            if (primary.isPresent()) {
                return primary.get().replaceFirst(":\\d+$", "") + " pair";
            }
            List<String> names = pair.endpoints().stream()
                    .map(NodeEndpointView::name)
                    .sorted()
                    .toList();
            return names.size() == 1 ? names.get(0) : String.join(" and ", names);
        }

        private static Optional<TopologyEdge> replication(LogicalNodeView pair, List<NodeEndpointView> ordered) {
            if (ordered.size() < 2) {
                return Optional.empty();
            }
            NodeEndpointView primary = ordered.stream()
                    .filter(e -> PRIMARY.equals(e.haRole()))
                    .findFirst()
                    .orElse(null);
            NodeEndpointView backup = ordered.stream()
                    .filter(e -> BACKUP.equals(e.haRole()))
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
            boolean critical = CRITICAL.equals(pair.splitBrain());
            TopologyTone tone;
            String words;
            if (critical) {
                tone = TopologyTone.DANGER;
                words = "Replication broken: both nodes are serving";
            } else if (!unreadMembers(pair).isEmpty()) {
                // What the nodes last said of replication is not read now: it is not claimed, in sync or behind.
                tone = TopologyTone.UNKNOWN;
                words = REPLICATION_UNKNOWN + ": " + String.join(", ", unreadMembers(pair));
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

        private static String roleOf(NodeEndpointView endpoint) {
            return switch (endpoint.haRole()) {
                case "PRIMARY" -> "Primary";
                case BACKUP -> "Backup";
                case "NONE" -> "Standalone";
                default -> "Unknown";
            };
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

        /** The tone of the box: what the liveness says, or ok for a node that answers, or unknown when it is not polled. */
        private static TopologyTone nodeTone(Liveness liveness) {
            if (liveness.tone() != null) {
                return liveness.tone();
            }
            return liveness.kind() == LivenessKind.NOT_POLLED ? TopologyTone.UNKNOWN : TopologyTone.OK;
        }

        private static String versionLabel(NodeEndpointView endpoint) {
            if (endpoint.version() == null) {
                return "Unknown";
            }
            String flag = versionFlag(endpoint);
            return flag == null ? endpoint.version() : endpoint.version() + " (" + flag + ")";
        }

        private static String versionFlag(NodeEndpointView endpoint) {
            return switch (support(endpoint)) {
                case BELOW_MINIMUM -> "unsupported";
                case NEWER_THAN_TESTED -> "untested";
                default -> null;
            };
        }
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

    static String nodeId(NodeEndpointView endpoint) {
        return "artemis:broker:" + endpoint.name();
    }

    /** An endpoint that answers and reports itself active: the one above the axis. */
    static boolean isServing(NodeEndpointView endpoint) {
        return endpoint.active() && endpoint.lastError() == null;
    }

    /** Where the node's release stands against the supported range; unknown when no verdict was given. */
    private static Support support(NodeEndpointView endpoint) {
        return endpoint.versionSupport() == null ? Support.UNKNOWN : endpoint.versionSupport();
    }

    /** The supported-range verdict as words. */
    static String versionNote(NodeEndpointView endpoint) {
        return switch (support(endpoint)) {
            case BELOW_MINIMUM -> "unsupported release: older than Rahdar supports";
            case NEWER_THAN_TESTED -> "newer release than Rahdar has tested";
            default -> null;
        };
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
        return endpoint.active() ? active(endpoint, pair) : passive(endpoint, pair);
    }

    private static Liveness active(NodeEndpointView endpoint, LogicalNodeView pair) {
        if (CRITICAL.equals(pair.splitBrain())) {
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
        if (SUSPECTED.equals(pair.splitBrain())) {
            return new Liveness(
                    LivenessKind.LIVE,
                    "Serving, split brain suspected",
                    "Serving; split brain suspected: two nodes report active",
                    TopologyTone.WARN,
                    null);
        }
        return new Liveness(LivenessKind.LIVE, "Serving", "Serving", null, null);
    }

    private static Liveness passive(NodeEndpointView endpoint, LogicalNodeView pair) {
        List<String> others = unreadMembers(pair).stream()
                .filter(member -> !member.startsWith(endpoint.name() + " "))
                .toList();
        if (!others.isEmpty()) {
            // What this backup last said of replication follows a primary that is not read now: not claimed.
            return new Liveness(
                    LivenessKind.STANDBY,
                    STANDBY_WORD,
                    STANDBY_WORD + ", " + REPLICATION_UNKNOWN_LOWER + ": " + String.join(", ", others),
                    null,
                    null);
        }
        if (Boolean.FALSE.equals(endpoint.replicaSync())) {
            return new Liveness(LivenessKind.BEHIND, "Not caught up", "Not caught up", TopologyTone.WARN, null);
        }
        if (BACKUP.equals(endpoint.haRole()) && Boolean.TRUE.equals(endpoint.replicaSync())) {
            return new Liveness(LivenessKind.IN_SYNC, "Replicating, in sync", "Replicating, in sync", null, null);
        }
        return new Liveness(LivenessKind.STANDBY, STANDBY_WORD, STANDBY_WORD, null, null);
    }

    /** How the pair stands as a whole, in one sentence, with the tone that repeats it. */
    record Verdict(String words, TopologyTone tone) {}

    /** Whether a member did not answer its last read, or is not polled or stopped: what it last said is stale. */
    private static boolean unread(NodeEndpointView endpoint) {
        return !endpoint.manageable() || endpoint.lastError() != null || "STOPPED".equals(endpoint.state());
    }

    /** The members whose state is not read now, each with why: "broker-a not reached". */
    static List<String> unreadMembers(LogicalNodeView pair) {
        return pair.endpoints().stream()
                .filter(ArtemisTopologyGraph::unread)
                .sorted(Comparator.comparing(NodeEndpointView::name))
                .map(e -> e.name() + " " + unreadWhy(e))
                .toList();
    }

    private static String unreadWhy(NodeEndpointView endpoint) {
        if (!endpoint.manageable()) {
            return "not polled";
        }
        return endpoint.lastError() != null ? "not reached" : "stopped";
    }

    static Verdict verdictOf(LogicalNodeView pair) {
        if (CRITICAL.equals(pair.splitBrain())) {
            return new Verdict("Split brain: two nodes are serving", TopologyTone.DANGER);
        }
        if (SUSPECTED.equals(pair.splitBrain())) {
            return new Verdict("Split brain suspected: two nodes report active", TopologyTone.WARN);
        }
        List<String> unread = unreadMembers(pair);
        if (pair.replicationBehind() && unread.isEmpty()) {
            return new Verdict("Replication is behind", TopologyTone.WARN);
        }
        long serving = pair.endpoints().stream()
                .filter(ArtemisTopologyGraph::isServing)
                .count();
        boolean polled = pair.endpoints().stream().anyMatch(NodeEndpointView::manageable);
        // The count says how many serve; the words say only what it cannot: why a pair is not whole.
        List<String> reasons = new ArrayList<>();
        if (polled && serving == 0) {
            reasons.add("No node is serving");
        }
        if (!unread.isEmpty()) {
            String unknown = reasons.isEmpty() ? REPLICATION_UNKNOWN : REPLICATION_UNKNOWN_LOWER;
            reasons.add(unknown + ": " + String.join(", ", unread));
        }
        String words = reasons.isEmpty() ? (polled ? null : "No node is polled") : String.join("; ", reasons);
        if (!polled) {
            return new Verdict(words, TopologyTone.UNKNOWN);
        }
        if (serving == 0) {
            return new Verdict(words, TopologyTone.DANGER);
        }
        return new Verdict(words, unread.isEmpty() ? TopologyTone.OK : TopologyTone.WARN);
    }

    private static String pairStateOf(LogicalNodeView pair) {
        if (CRITICAL.equals(pair.splitBrain())) {
            return "split brain: both serving";
        }
        if (SUSPECTED.equals(pair.splitBrain())) {
            return "split brain suspected";
        }
        if (!unreadMembers(pair).isEmpty()) {
            return REPLICATION_UNKNOWN_LOWER + " (" + String.join(", ", unreadMembers(pair)) + ")";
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
            case DISCOVERED -> "Reported by the broker";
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
