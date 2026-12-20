package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.kafka.admin.Topology;
import io.github.sudoitir.openbroker.model.Condition;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.ConditionTypes;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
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
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasure;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasureKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyPriority;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyQuorum;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStrip;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStripItem;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyWithheld;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyWithheldWhat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Kafka drawn as the neutral topology, from one batched read: the brokers, the controller-only nodes, the quorum,
 * which brokers share partition replicas, and the partitions that need attention. Racks are groups, the controller
 * quorum is a group, and two brokers that hold copies of the same partitions are joined by an edge that warns when a
 * shared copy is out of sync. Every honesty rule holds: an unread placement is unknown, never zero, and a read that
 * stops at the driver's topic cap is a floor.
 */
@Component
@RequiredArgsConstructor
public class KafkaTopologyGraph implements TopologyGraphSource {

    /** Topic names in the partitions that need attention. The counts are not capped. */
    static final int TOP = 20;

    /** Broker pairs drawn; the rest are counted in {@code omittedEdges}, the most troubled kept first. */
    static final int EDGE_CAP = 200;

    /** The driver's topic cap. Reaching it means the totals are a floor, including a cluster that has exactly this many. */
    static final int TOPIC_CAP = Topology.MAX_TOPICS;

    static final String TOPIC_CAP_REASON = String.format(
            Locale.ROOT,
            "The cluster describes at most %,d topics at once, so these figures are a floor, not a total.",
            TOPIC_CAP);

    static final String TOPICS_WITHHELD = "Topic names need destination:read.";

    static final String UNKNOWN_QUORUM = "The cluster mode could not be read, so the quorum is not counted as healthy.";

    static final String PLACEMENT_UNREAD = "Placement was not read";

    static final String EDGES_CAPPED = "Only the %d broker pairs with the most trouble are drawn.".formatted(EDGE_CAP);

    static final String ID_NOT_A_NUMBER = "The broker id is not a number, so its partitions cannot be counted.";

    /**
     * The driver's own words for a KRaft cluster older than 4.0. Taken from the version the node read already
     * reported, so the note is the same snapshot as the boxes.
     */
    static final String FENCE_GAP =
            "Kafka before 4.0 does not list fenced brokers, so a fenced broker is missing from the nodes instead of shown as fenced.";

    /** The words a ZooKeeper-mode cluster gets: the controller is not a quorum this view can read. */
    static final String ZOOKEEPER_QUORUM = "The controller is kept in ZooKeeper and cannot be read.";

    static final String NO_QUORUM_REPORTED = "The cluster did not report its controller quorum.";

    static final String QUORUM_GROUP = "quorum:controllers";

    static final String UNLISTED = "The cluster does not list this broker, but partitions still keep replicas on it.";

    static final String UNLISTED_NOTE =
            "Replicas are kept on broker(s) %s, which the cluster does not list: they are shown as not reached.";

    /** What a cluster that did not answer signs as, so a viewer refetches and sees it. */
    static final String UNREACHABLE_SIGNAL = "unreachable";

    private static final String NOT_REACHED = "Not reached";
    private static final String UNKNOWN_MODE = "Unknown";
    private static final String ZOOKEEPER_MODE = "ZooKeeper";
    private static final String BROKERS_GROUP = "cluster:brokers";

    private static final String KEY_NODE = "node";
    private static final String LABEL_NODE = "Node";
    private static final String KEY_ROLE = "role";
    private static final String LABEL_ROLE = "Role";
    private static final String KEY_STATE = "state";
    private static final String LABEL_STATE = "State";
    private static final String KEY_LEADERS = "leaders";
    private static final String LABEL_LEADERS = "Leaders";
    private static final String KEY_REPLICAS = "replicas";
    private static final String LABEL_REPLICAS = "Replicas held";
    private static final String KEY_OUT_OF_SYNC = "outOfSync";
    private static final String LABEL_OUT_OF_SYNC = "Out of sync";
    private static final String KEY_VERSION = "version";
    private static final String LABEL_VERSION = "Version";
    private static final String VERSION_HINT = "Kafka reports one version for the cluster, not per broker";
    private static final String KEY_RACK = "rack";
    private static final String LABEL_RACK = "Rack";
    private static final String KEY_QUORUM = "quorum";
    private static final String LABEL_QUORUM = "Controller quorum";
    private static final String KEY_ADDRESS = "address";
    private static final String LABEL_ADDRESS = "Address";

    private static final String VOTER_LEADER = "Voter, leader";
    private static final String VOTER_BEHIND = "Voter, behind";
    private static final String VOTER_CAUGHT_UP = "Voter, caught up";
    private static final String NOT_A_BROKER = "Not a broker";

    private static final String KEY_RESOURCES = "resources";
    private static final String LABEL_RESOURCES = "Memory, disk, file descriptors";
    private static final String NOT_REPORTED = "Not reported";
    private static final String RESOURCES_HINT = "Kafka's administration API does not report them";
    private static final String ROLE_NOT_READ = "Node (role not read)";

    private static final String ATTR_QUORUM_LEADER = "kafka.quorum_leader";
    private static final String ATTR_QUORUM_VOTER = "kafka.quorum_voter";
    private static final String ATTR_QUORUM_LAG = "kafka.quorum_lag";
    private static final String ATTR_CLUSTER_MODE = "kafka.cluster_mode";
    private static final String ATTR_CLUSTER_VERSION = "kafka.cluster_version";
    private static final String ATTR_RACK = "kafka.rack";

    private static final String BROKER_PATH = "kafka/brokers/";

    /** Leader, replicas and the in-sync set. Offsets and log dirs would wait on a broker that is down. */
    private static final Set<String> PLACEMENT =
            Set.of(KafkaKinds.LEADER, KafkaKinds.REPLICAS, KafkaKinds.IN_SYNC_REPLICAS);

    private final BrokerGateway gateway;

    /**
     * What the scrape can tell of the picture without the partition walk. The tones of the co-replication edges come
     * from the placement (which copies are out of sync), and the scrape does not read that: it counts only the
     * partitions without a leader, so a change that only moves copies out of or into sync is not signalled and the
     * screen has to refetch on a slow fallback. Each broker's and controller's state: each broker's and controller's state, and
     * the count of partitions without a leader. Equal means the boxes and the edges that matter have not moved.
     */
    static String signal(Partial<List<NodeDescription>> described, OptionalLong offline) {
        Nodes read = nodes(described);
        StringBuilder text = new StringBuilder();
        read.brokers().stream()
                .sorted(Comparator.comparing(Described::nativeId))
                .forEach(b -> text.append("b|")
                        .append(b.nativeId())
                        .append('|')
                        .append(b.rack())
                        .append('|')
                        .append(b.reachable())
                        .append('|')
                        .append(b.voter() == null ? "-" : b.voter().caughtUp())
                        .append(';'));
        read.controllers().stream()
                .sorted(Comparator.comparing(Controller::id))
                .forEach(c -> text.append("c|")
                        .append(c.id())
                        .append('|')
                        .append(c.caughtUp())
                        .append('|')
                        .append(c.reached())
                        .append(';'));
        return text.append("offline=")
                .append(offline.isPresent() ? offline.getAsLong() : "unread")
                .toString();
    }

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    @Override
    public TopologyGraphView graph(UUID clusterId, Viewer viewer) {
        return assemble(gateway.cluster(clusterId), viewer.topicNames(), Instant.now());
    }

    private TopologyGraphView assemble(ClusterConnection connection, boolean names, Instant observedAt) {
        Partial<List<NodeDescription>> described =
                KafkaFailures.call(() -> connection.nodes().describe(Scope.whole()));
        Nodes listed = nodes(described);
        List<String> notes = new ArrayList<>();
        String mode = viewMode(listed.rawMode());
        Quorum quorum = quorum(mode, listed.voters(), listed.leader(), notes);
        fenceNote(mode, listed.version()).ifPresent(notes::add);
        Placement placement = placement(connection, notes);
        Nodes nodes = withUnlisted(listed, placement.partitions(), notes);
        Derived derived = derive(nodes, placement.partitions(), placement.read());
        boolean capped = placement.read() && derived.topics() >= TOPIC_CAP;
        if (capped) {
            notes.add(TOPIC_CAP_REASON);
        }
        return draw(new Read(nodes, quorum, placement, derived, capped), names, notes, observedAt);
    }

    // ---- the picture --------------------------------------------------------------------------------------------

    private static TopologyGraphView draw(Read read, boolean names, List<String> notes, Instant observedAt) {
        Nodes nodes = read.nodes();
        Derived derived = read.derived();
        boolean racked = nodes.brokers().stream().anyMatch(b -> b.rack() != null);
        Boxes boxes = boxes(read, racked);
        Edges edges = edges(derived.pairs(), boxes.brokerIds());
        if (edges.omitted() > 0) {
            notes.add(EDGES_CAPPED);
        }
        List<TopologyGroup> groups = groups(nodes, read.quorum(), boxes.nodes(), racked);
        List<TopologyAttention> attention =
                attention(nodes, groups, derived, read.placement().read(), names);
        Completeness completeness = completeness(read, edges.omitted());
        if (completeness.unanswered() > 0) {
            notes.add(completeness.brokersReason());
        }
        TopologyStrip strip = strip(read, boxes.nodes(), groups, completeness, names);
        return new TopologyGraphView(
                KafkaModule.SYSTEM,
                observedAt,
                TopologyGraphSupport.signature(boxes.nodes(), edges.drawn()),
                completeness.complete(),
                completeness.reason(),
                TopologyGraphSupport.notesWithout(notes, completeness.reason()),
                withheld(names, read.placement().read(), derived),
                strip,
                columns(),
                groups,
                boxes.nodes(),
                edges.drawn(),
                edges.omitted(),
                attention);
    }

    /** What the read found, with whether the topic cap stopped it. */
    private record Read(Nodes nodes, Quorum quorum, Placement placement, Derived derived, boolean capped) {}

    private record Boxes(List<TopologyNode> nodes, Map<Integer, String> brokerIds) {}

    private record Edges(List<TopologyEdge> drawn, int omitted) {}

    /** Whether the picture is whole, and when it is not, why. */
    private record Completeness(boolean complete, String reason, int answered, int total, String brokersReason) {

        int unanswered() {
            return total - answered;
        }
    }

    private static Boxes boxes(Read read, boolean racked) {
        List<TopologyNode> graphNodes = new ArrayList<>();
        Map<Integer, String> brokerIds = new HashMap<>();
        for (Described broker : read.nodes().brokers()) {
            Counts counts = read.derived().counts().get(broker.nativeId());
            TopologyNode node = brokerNode(broker, counts, read.placement(), groupOf(broker, racked));
            graphNodes.add(node);
            if (broker.id() != null) {
                brokerIds.put(broker.id(), node.id());
            }
        }
        read.nodes().controllers().forEach(controller -> graphNodes.add(controllerNode(controller)));
        return new Boxes(graphNodes, brokerIds);
    }

    private static Completeness completeness(Read read, int omittedEdges) {
        Nodes nodes = read.nodes();
        int total = nodes.brokers().size() + nodes.controllers().size();
        int answered = (int)
                        nodes.brokers().stream().filter(Described::reachable).count()
                + (int) nodes.controllers().stream().filter(Controller::reached).count();
        int unanswered = total - answered;
        String noun = nodes.controllers().isEmpty() ? "brokers" : "nodes";
        String brokersReason = unanswered + " of " + total + " " + noun + " did not answer.";
        boolean placementRead = read.placement().read();
        String reason;
        if (!placementRead) {
            reason = read.placement().reason();
        } else if (unanswered > 0) {
            reason = brokersReason;
        } else if (read.capped()) {
            reason = TOPIC_CAP_REASON;
        } else {
            reason = omittedEdges > 0 ? EDGES_CAPPED : null;
        }
        boolean complete = placementRead && unanswered == 0 && !read.capped() && omittedEdges == 0;
        return new Completeness(complete, reason, answered, total, brokersReason);
    }

    private static TopologyStrip strip(
            Read read, List<TopologyNode> nodes, List<TopologyGroup> groups, Completeness completeness, boolean names) {
        List<TopologyStripItem> items = stripItems(
                read.derived(),
                read.placement().read(),
                read.capped(),
                names,
                read.placement().reason());
        List<TopologyTone> tones = new ArrayList<>();
        nodes.forEach(n -> tones.add(n.tone()));
        groups.forEach(g -> tones.add(g.tone()));
        items.forEach(i -> tones.add(i.tone()));
        TopologyTone tone = TopologyGraphSupport.stripTone(
                tones, nodes, completeness.answered(), completeness.total(), completeness.complete());
        return new TopologyStrip(tone, completeness.answered(), completeness.total(), items);
    }

    private static List<TopologyWithheld> withheld(boolean names, boolean placementRead, Derived derived) {
        if (names || !placementRead || derived.attention().isEmpty()) {
            return List.of();
        }
        return List.of(
                new TopologyWithheld(TopologyWithheldWhat.TOPIC_NAMES, Permissions.DESTINATION_READ, TOPICS_WITHHELD));
    }

    private static List<TopologyColumn> columns() {
        return List.of(
                new TopologyColumn(KEY_NODE, LABEL_NODE, TopologyFactKind.IDENTIFIER, TopologyPriority.ESSENTIAL),
                new TopologyColumn(KEY_ROLE, LABEL_ROLE, TopologyFactKind.STATUS, TopologyPriority.HIGH),
                new TopologyColumn(KEY_STATE, LABEL_STATE, TopologyFactKind.TEXT, TopologyPriority.HIGH),
                new TopologyColumn(KEY_VERSION, LABEL_VERSION, TopologyFactKind.STATUS, TopologyPriority.NORMAL),
                new TopologyColumn(KEY_LEADERS, LABEL_LEADERS, TopologyFactKind.TEXT, TopologyPriority.NORMAL),
                new TopologyColumn(KEY_REPLICAS, LABEL_REPLICAS, TopologyFactKind.TEXT, TopologyPriority.NORMAL),
                new TopologyColumn(KEY_OUT_OF_SYNC, LABEL_OUT_OF_SYNC, TopologyFactKind.TEXT, TopologyPriority.NORMAL),
                new TopologyColumn(KEY_RACK, LABEL_RACK, TopologyFactKind.TEXT, TopologyPriority.LOW),
                new TopologyColumn(KEY_QUORUM, LABEL_QUORUM, TopologyFactKind.TEXT, TopologyPriority.LOW),
                new TopologyColumn(KEY_ADDRESS, LABEL_ADDRESS, TopologyFactKind.CODE, TopologyPriority.LOW),
                new TopologyColumn(KEY_RESOURCES, LABEL_RESOURCES, TopologyFactKind.TEXT, TopologyPriority.LOW));
    }

    private static String groupOf(Described broker, boolean racked) {
        if (!racked) {
            return BROKERS_GROUP;
        }
        return broker.rack() == null ? "rack:unassigned" : "rack:" + broker.rack();
    }

    /** What the placement read says of one broker, or why it says nothing. */
    private record Figures(Long leaders, Long replicas, Long outOfSync, Long offline, String unread) {

        static Figures of(Counts counts, Placement placement) {
            if (counts == null || !placement.read()) {
                return new Figures(null, null, null, null, unreadReason(placement));
            }
            return new Figures(counts.leaders(), counts.replicas(), counts.outOfSync(), counts.offline(), null);
        }

        private static String unreadReason(Placement placement) {
            return placement.read() ? ID_NOT_A_NUMBER : placement.reason();
        }
    }

    /** How a box stands: its tone, its mark and its state in words. */
    private record Standing(TopologyTone tone, TopologyMark mark, String state) {}

    private static boolean positive(Long count) {
        return count != null && count > 0;
    }

    private static Standing standing(Described broker, Figures figures) {
        if (!broker.reachable()) {
            // Rahdar cannot say what state a broker it did not reach is in, whatever the cluster says of it; the
            // cluster's own words, such as that it is fenced, are the reason.
            return new Standing(TopologyTone.UNKNOWN, TopologyMark.DOWN, NOT_REACHED);
        }
        if (positive(figures.offline())) {
            // The state is a stable word: the counts move on every poll and live in the measures, so they never
            // change the picture's signature.
            return new Standing(TopologyTone.DANGER, TopologyMark.LIVE, "Serving, partitions it holds have no leader");
        }
        if (positive(figures.outOfSync())) {
            return new Standing(TopologyTone.WARN, TopologyMark.LIVE, "Serving, replicas out of sync");
        }
        if (broker.voter() != null && !broker.voter().caughtUp()) {
            return new Standing(TopologyTone.WARN, TopologyMark.BEHIND, "Serving, behind the controller quorum");
        }
        return new Standing(TopologyTone.OK, TopologyMark.LIVE, "Serving");
    }

    private static String brokerRole(Described broker) {
        if (broker.voter() == null) {
            return "Broker";
        }
        return broker.quorumLeader() ? "Broker and controller (leader)" : "Broker and controller";
    }

    private static TopologyNode brokerNode(Described broker, Counts counts, Placement placement, String rackGroup) {
        boolean voter = broker.voter() != null;
        TopologyNodeKind kind = voter ? TopologyNodeKind.BROKER_CONTROLLER : TopologyNodeKind.BROKER;
        String role = brokerRole(broker);
        Figures figures = Figures.of(counts, placement);
        Standing standing = standing(broker, figures);
        List<String> groupIds = voter ? List.of(rackGroup, QUORUM_GROUP) : List.of(rackGroup);
        return new TopologyNode(
                "kafka:" + kind.wire() + ":" + broker.nativeId(),
                broker.nativeId(),
                kind,
                role,
                groupIds,
                standing.mark(),
                standing.tone(),
                standing.state(),
                broker.reason(),
                brokerMeasures(broker, figures),
                brokerFacts(broker, role, standing.state(), figures),
                List.of(new TopologyLink("Broker configuration", BROKER_PATH + broker.nativeId() + "/config")),
                List.of(),
                List.of());
    }

    private static List<TopologyMeasure> brokerMeasures(Described broker, Figures figures) {
        List<TopologyMeasure> measures = new ArrayList<>();
        measures.add(count(TopologyMeasureKey.LEADERS, LABEL_LEADERS, figures.leaders(), figures.unread()));
        measures.add(count(TopologyMeasureKey.REPLICAS, LABEL_REPLICAS, figures.replicas(), figures.unread()));
        measures.add(count(TopologyMeasureKey.OUT_OF_SYNC, LABEL_OUT_OF_SYNC, figures.outOfSync(), figures.unread()));
        if (broker.voter() != null) {
            measures.add(lag(broker.voter().lag()));
        }
        return measures;
    }

    private static List<TopologyFact> brokerFacts(Described broker, String role, String state, Figures figures) {
        String rack = broker.rack();
        String address = broker.address();
        return List.of(
                new TopologyFact(
                        KEY_NODE, LABEL_NODE, broker.nativeId(), broker.nativeId(), TopologyFactKind.IDENTIFIER, null),
                new TopologyFact(KEY_ROLE, LABEL_ROLE, role, role, TopologyFactKind.STATUS, null),
                new TopologyFact(KEY_STATE, LABEL_STATE, state, null, TopologyFactKind.TEXT, broker.reason()),
                new TopologyFact(KEY_VERSION, LABEL_VERSION, null, null, TopologyFactKind.STATUS, VERSION_HINT),
                numberFact(KEY_LEADERS, LABEL_LEADERS, figures.leaders(), figures.unread()),
                numberFact(KEY_REPLICAS, LABEL_REPLICAS, figures.replicas(), figures.unread()),
                numberFact(KEY_OUT_OF_SYNC, LABEL_OUT_OF_SYNC, figures.outOfSync(), figures.unread()),
                optionalFact(KEY_RACK, LABEL_RACK, rack, TopologyFactKind.TEXT),
                new TopologyFact(KEY_QUORUM, LABEL_QUORUM, quorumFact(broker), null, TopologyFactKind.TEXT, null),
                optionalFact(KEY_ADDRESS, LABEL_ADDRESS, address, TopologyFactKind.CODE),
                resourcesFact());
    }

    /** Kafka reports no memory, disk or descriptor figure for a node: said once as a fact, not as empty measures. */
    private static TopologyFact resourcesFact() {
        return new TopologyFact(
                KEY_RESOURCES, LABEL_RESOURCES, NOT_REPORTED, null, TopologyFactKind.TEXT, RESOURCES_HINT);
    }

    /**
     * A fact that may not have been reported. When it is absent its value is null and the screen says "Not reported"
     * itself, so there is no hint, and it has no sort key, so a table puts it last.
     */
    private static TopologyFact optionalFact(String key, String label, String value, TopologyFactKind kind) {
        return new TopologyFact(key, label, value, value, kind, null);
    }

    private static String quorumFact(Described broker) {
        if (broker.voter() == null) {
            return "Not a voter";
        }
        if (broker.quorumLeader()) {
            return VOTER_LEADER;
        }
        return broker.voter().caughtUp() ? VOTER_CAUGHT_UP : VOTER_BEHIND;
    }

    /** A stable word: how far behind it is lives in the voterLag measure, so the state never churns the signature. */
    private static String controllerState(Controller controller) {
        if (!controller.reached()) {
            return NOT_REACHED;
        }
        return controller.caughtUp() ? VOTER_CAUGHT_UP : "Behind the quorum leader";
    }

    private static String controllerRole(Controller controller) {
        if (!controller.roleRead()) {
            return ROLE_NOT_READ;
        }
        return controller.leader() ? "Controller (leader)" : "Controller";
    }

    private static Standing controllerStanding(Controller controller) {
        if (!controller.reached()) {
            return new Standing(TopologyTone.UNKNOWN, TopologyMark.DOWN, NOT_REACHED);
        }
        return controller.caughtUp()
                ? new Standing(TopologyTone.OK, TopologyMark.LIVE, VOTER_CAUGHT_UP)
                : new Standing(TopologyTone.WARN, TopologyMark.BEHIND, controllerState(controller));
    }

    private static String controllerQuorumFact(Controller controller) {
        if (controller.leader()) {
            return VOTER_LEADER;
        }
        return controller.caughtUp() ? VOTER_CAUGHT_UP : VOTER_BEHIND;
    }

    private static TopologyNode controllerNode(Controller controller) {
        String role = controllerRole(controller);
        Standing standing = controllerStanding(controller);
        String state = standing.state();
        List<TopologyFact> facts = List.of(
                new TopologyFact(
                        KEY_NODE, LABEL_NODE, controller.id(), controller.id(), TopologyFactKind.IDENTIFIER, null),
                new TopologyFact(KEY_ROLE, LABEL_ROLE, role, role, TopologyFactKind.STATUS, null),
                new TopologyFact(KEY_STATE, LABEL_STATE, state, null, TopologyFactKind.TEXT, controller.reason()),
                new TopologyFact(KEY_LEADERS, LABEL_LEADERS, null, null, TopologyFactKind.TEXT, NOT_A_BROKER),
                new TopologyFact(KEY_REPLICAS, LABEL_REPLICAS, null, null, TopologyFactKind.TEXT, NOT_A_BROKER),
                new TopologyFact(KEY_OUT_OF_SYNC, LABEL_OUT_OF_SYNC, null, null, TopologyFactKind.TEXT, NOT_A_BROKER),
                new TopologyFact(KEY_RACK, LABEL_RACK, null, null, TopologyFactKind.TEXT, null),
                new TopologyFact(
                        KEY_QUORUM, LABEL_QUORUM, controllerQuorumFact(controller), null, TopologyFactKind.TEXT, null),
                new TopologyFact(KEY_ADDRESS, LABEL_ADDRESS, null, null, TopologyFactKind.CODE, null),
                resourcesFact());
        return new TopologyNode(
                "kafka:controller:" + controller.id(),
                controller.id(),
                TopologyNodeKind.CONTROLLER,
                role,
                List.of(QUORUM_GROUP),
                standing.mark(),
                standing.tone(),
                state,
                controller.reason(),
                List.of(lag(controller.lag())),
                facts,
                List.of(),
                List.of(),
                List.of());
    }

    private static TopologyMeasure count(TopologyMeasureKey key, String label, Long value, String unread) {
        return new TopologyMeasure(
                key,
                label,
                value == null ? null : value.doubleValue(),
                null,
                TopologyUnit.COUNT,
                false,
                value == null ? unread : null);
    }

    private static TopologyMeasure lag(Long lag) {
        return new TopologyMeasure(
                TopologyMeasureKey.VOTER_LAG,
                "Quorum lag",
                lag == null ? null : lag.doubleValue(),
                null,
                TopologyUnit.RECORDS,
                false,
                null);
    }

    private static TopologyFact numberFact(String key, String label, Long value, String unread) {
        return new TopologyFact(
                key,
                label,
                value == null ? null : Long.toString(value),
                value,
                TopologyFactKind.TEXT,
                value == null ? unread : null);
    }

    private static String groupLabel(Described broker, boolean racked) {
        if (!racked) {
            return "Brokers";
        }
        return broker.rack() == null ? "No rack reported" : "Rack " + broker.rack();
    }

    private static List<TopologyGroup> groups(
            Nodes nodes, Quorum quorum, List<TopologyNode> graphNodes, boolean racked) {
        Map<String, List<TopologyTone>> toneOf = new LinkedHashMap<>();
        Map<String, String> labelOf = new LinkedHashMap<>();
        Map<String, TopologyGroupKind> kindOf = new LinkedHashMap<>();
        for (Described broker : nodes.brokers()) {
            String id = groupOf(broker, racked);
            toneOf.computeIfAbsent(id, _ -> new ArrayList<>());
            kindOf.put(id, racked ? TopologyGroupKind.RACK : TopologyGroupKind.CLUSTER);
            labelOf.put(id, groupLabel(broker, racked));
        }
        for (TopologyNode node : graphNodes) {
            String first = node.groupIds().getFirst();
            if (toneOf.containsKey(first)) {
                toneOf.get(first).add(node.tone());
            }
        }
        List<TopologyGroup> groups = new ArrayList<>();
        toneOf.forEach((id, tones) -> groups.add(
                new TopologyGroup(id, kindOf.get(id), labelOf.get(id), TopologyGraphSupport.worst(tones), null, null)));
        groups.sort(Comparator.comparing(TopologyGroup::id));
        groups.add(quorumGroup(quorum));
        return groups;
    }

    private static String voterTrouble(Voter voter) {
        String who = "voter " + voter.id();
        if (!voter.reached()) {
            return who + " not reached";
        }
        if (!voter.serving()) {
            return who + " not serving";
        }
        String lag = voter.lag() == null ? "" : " by " + voter.lag() + " records";
        return who + " behind" + lag;
    }

    private static TopologyGroup quorumGroup(Quorum quorum) {
        if (!quorum.available()) {
            return quorumGroup(quorum, TopologyTone.UNKNOWN, quorum.reason(), null);
        }
        List<Voter> voters = quorum.voters();
        long caughtUp = voters.stream().filter(Voter::caughtUp).count();
        String trouble = voters.stream()
                .filter(v -> !v.caughtUp())
                .map(KafkaTopologyGraph::voterTrouble)
                .collect(Collectors.joining("; "));
        String count = caughtUp + " of " + voters.size() + " voters caught up";
        String suffix = trouble.isEmpty() ? "" : " (" + trouble + ")";
        if (!quorum.majority()) {
            String words = quorum.leader() == null
                    ? "No leader was elected, so no majority is counted; " + count
                    : "Fewer than a majority of the voters are caught up: " + count;
            return quorumGroup(quorum, TopologyTone.DANGER, words + suffix, false);
        }
        String summary = trouble.isEmpty() ? "All " + voters.size() + " voters are caught up" : count;
        TopologyTone tone = trouble.isEmpty() ? TopologyTone.OK : TopologyTone.WARN;
        return quorumGroup(quorum, tone, summary + ", leader " + quorum.leader() + suffix, true);
    }

    private static TopologyGroup quorumGroup(Quorum quorum, TopologyTone tone, String words, Boolean majority) {
        return new TopologyGroup(
                QUORUM_GROUP,
                TopologyGroupKind.QUORUM,
                LABEL_QUORUM,
                tone,
                words,
                new TopologyQuorum(quorum.leader(), majority, quorum.reason()));
    }

    private static TopologyTone edgeTone(long outOfSync, long offline) {
        if (offline > 0) {
            return TopologyTone.DANGER;
        }
        return outOfSync > 0 ? TopologyTone.WARN : TopologyTone.OK;
    }

    private static String edgeWords(long shared, long outOfSync, long offline) {
        StringBuilder words =
                new StringBuilder().append(shared).append(shared == 1 ? " shared partition" : " shared partitions");
        if (outOfSync > 0) {
            words.append(", ").append(outOfSync).append(" with a copy out of sync");
        }
        if (offline > 0) {
            words.append(", ").append(offline).append(" without a leader");
        }
        return words.toString();
    }

    private static Edges edges(Map<Pair, long[]> pairs, Map<Integer, String> brokerNodeIds) {
        List<TopologyEdge> all = new ArrayList<>();
        pairs.forEach((pair, count) -> {
            String from = brokerNodeIds.get(pair.a());
            String to = brokerNodeIds.get(pair.b());
            if (from != null && to != null) {
                all.add(edge(from, to, count));
            }
        });
        List<TopologyEdge> drawn = all.size() > EDGE_CAP ? capEdges(all) : all;
        return new Edges(drawn, all.size() - drawn.size());
    }

    private static TopologyEdge edge(String from, String to, long[] count) {
        long shared = count[0];
        long outOfSync = count[1];
        long offline = count[2];
        return new TopologyEdge(
                "co-replication:" + from + "|" + to,
                from,
                to,
                TopologyEdgeKind.CO_REPLICATION,
                edgeTone(outOfSync, offline),
                edgeWords(shared, outOfSync, offline),
                (int) Math.min(shared, Integer.MAX_VALUE),
                offline > 0,
                false);
    }

    /** The pairs with the most trouble first: offline, then out of sync, then the most shared partitions. */
    private static List<TopologyEdge> capEdges(List<TopologyEdge> edges) {
        return edges.stream()
                .sorted(Comparator.comparing((TopologyEdge e) -> e.tone().ordinal())
                        .reversed()
                        .thenComparing(e -> e.count() == null ? 0 : -e.count())
                        .thenComparing(TopologyEdge::id))
                .limit(EDGE_CAP)
                .toList();
    }

    /** What the placement read counted, and whether it was read, whether a cap stopped it, and why not. */
    private record Counted(boolean read, boolean capped, String unread) {}

    private static List<TopologyStripItem> stripItems(
            Derived derived, boolean read, boolean capped, boolean names, String unread) {
        Counted counted = new Counted(read, capped, unread);
        List<TopologyStripItem> items = new ArrayList<>();
        items.add(problem("offline", "Offline partitions", derived.offline(), TopologyTone.DANGER, counted));
        items.add(
                problem("underReplicated", "Under-replicated partitions", derived.under(), TopologyTone.WARN, counted));
        items.add(problem(
                "preferredLeaderMismatches",
                "Preferred leader mismatches",
                derived.preferred(),
                TopologyTone.WARN,
                counted));
        items.add(inventory("topics", "Topics", derived.topics(), counted));
        items.add(inventory("partitions", "Partitions", derived.partitions(), counted));
        // Worth a figure only when some topic went unnamed: a zero says nothing when every one was named.
        TopologyStripItem omitted = namesOmitted(derived, names, counted);
        if (omitted.value() == null || omitted.value() > 0) {
            items.add(omitted);
        }
        return items;
    }

    private static TopologyStripItem namesOmitted(Derived derived, boolean names, Counted counted) {
        long listed = Math.min(derived.attention().size(), TOP);
        long left = names
                ? derived.attention().size() - listed
                : derived.attention().size();
        String reason = null;
        if (!counted.read()) {
            reason = counted.unread();
        } else if (!names && left > 0) {
            reason = TOPICS_WITHHELD;
        }
        return new TopologyStripItem(
                "topicNamesOmitted",
                "Topic names not listed",
                counted.read() ? (double) left : null,
                counted.read() ? TopologyUnit.COUNT : null,
                false,
                counted.read() ? TopologyTone.OK : TopologyTone.UNKNOWN,
                reason);
    }

    private static TopologyStripItem problem(String key, String label, long value, TopologyTone tone, Counted counted) {
        if (!counted.read()) {
            return new TopologyStripItem(key, label, null, null, false, TopologyTone.UNKNOWN, counted.unread());
        }
        return new TopologyStripItem(
                key,
                label,
                (double) value,
                TopologyUnit.COUNT,
                counted.capped(),
                value > 0 ? tone : TopologyTone.OK,
                null);
    }

    private static TopologyStripItem inventory(String key, String label, long value, Counted counted) {
        if (!counted.read()) {
            return new TopologyStripItem(key, label, null, null, false, TopologyTone.UNKNOWN, counted.unread());
        }
        return new TopologyStripItem(
                key, label, (double) value, TopologyUnit.COUNT, counted.capped(), TopologyTone.OK, null);
    }

    private static List<TopologyAttention> attention(
            Nodes nodes, List<TopologyGroup> groups, Derived derived, boolean read, boolean names) {
        List<TopologyAttention> rows = new ArrayList<>();
        TopologyGroup quorumGroup = groups.getLast();
        if (quorumGroup.tone() != TopologyTone.OK) {
            rows.add(new TopologyAttention(QUORUM_GROUP, LABEL_QUORUM, quorumGroup.words(), quorumGroup.tone(), null));
        }
        // The box of a node that was not reached is unknown (its state is not read), but its row here is a warning: a
        // person has to look at it. That is intended, not an inconsistency.
        nodes.brokers().stream()
                .filter(broker -> !broker.reachable())
                .forEach(broker -> rows.add(unreachedRow(broker)));
        nodes.controllers().stream()
                .filter(controller -> !controller.reached())
                .forEach(controller -> rows.add(unreachedControllerRow(controller)));
        if (read && names) {
            derived.attention().entrySet().stream().limit(TOP).forEach(entry -> rows.add(topicRow(entry)));
        }
        return rows;
    }

    private static TopologyAttention unreachedRow(Described broker) {
        String why = broker.reason() == null ? "" : ": " + broker.reason();
        return new TopologyAttention(
                "broker:" + broker.nativeId(),
                "Broker " + broker.nativeId(),
                NOT_REACHED + why,
                TopologyTone.WARN,
                BROKER_PATH + broker.nativeId() + "/config");
    }

    private static TopologyAttention unreachedControllerRow(Controller controller) {
        String why = controller.reason() == null ? "" : ": " + controller.reason();
        return new TopologyAttention(
                "controller:" + controller.id(), "Node " + controller.id(), NOT_REACHED + why, TopologyTone.WARN, null);
    }

    private static TopologyAttention topicRow(Map.Entry<String, long[]> entry) {
        long[] counts = entry.getValue();
        List<String> parts = new ArrayList<>();
        if (counts[0] > 0) {
            String partitions = counts[0] == 1 ? " partition without a leader" : " partitions without a leader";
            parts.add(counts[0] + partitions);
        }
        if (counts[1] > 0) {
            parts.add(counts[1] + " under-replicated");
        }
        if (counts[2] > 0) {
            parts.add(counts[2] + " not on the preferred leader");
        }
        return new TopologyAttention(
                "topic:" + entry.getKey(),
                entry.getKey(),
                String.join(", ", parts),
                counts[0] > 0 ? TopologyTone.DANGER : TopologyTone.WARN,
                "kafka/topics/" + entry.getKey());
    }

    // ---- the read -----------------------------------------------------------------------------------------------

    /** kraft, zookeeper, or unknown. Absent is unknown: it is not ZooKeeper and it is not healthy. */
    static String viewMode(String raw) {
        if (raw == null) {
            return UNKNOWN_MODE;
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "kraft" -> "KRaft";
            case "zookeeper" -> ZOOKEEPER_MODE;
            default -> UNKNOWN_MODE;
        };
    }

    private static Quorum quorum(String mode, List<Voter> voters, String leader, List<String> notes) {
        if (ZOOKEEPER_MODE.equals(mode)) {
            notes.add(ZOOKEEPER_QUORUM);
            return quorum(false, List.of(), null);
        }
        if (UNKNOWN_MODE.equals(mode)) {
            notes.add(UNKNOWN_QUORUM);
            return new Quorum(false, UNKNOWN_QUORUM, null, List.copyOf(voters), false);
        }
        return quorum(true, voters, leader);
    }

    /** Voters that are caught up are a majority only when a leader was elected and they outnumber the rest. */
    static Quorum quorum(boolean kraft, List<Voter> voters, String leader) {
        if (voters.isEmpty()) {
            return new Quorum(false, kraft ? NO_QUORUM_REPORTED : ZOOKEEPER_QUORUM, null, List.of(), false);
        }
        long caughtUp = voters.stream().filter(Voter::caughtUp).count();
        return new Quorum(true, null, leader, voters, leader != null && caughtUp * 2 > voters.size());
    }

    /**
     * A KRaft cluster whose reported release is before 4.0. An unreadable version stays unstated.
     *
     * <p>The node read does not carry the metadata.version level the driver uses to decide whether fenced brokers are
     * listed, so this uses the release major. A cluster labelled below 4.0 that still lists them is not told apart.
     */
    static Optional<String> fenceNote(String mode, String version) {
        if (!"KRaft".equals(mode)) {
            return Optional.empty();
        }
        Integer major = major(version);
        return major != null && major < 4 ? Optional.of(FENCE_GAP) : Optional.empty();
    }

    private static Integer major(String version) {
        if (version == null || version.isBlank()) {
            return null;
        }
        String digits = version.toLowerCase(Locale.ROOT);
        if (digits.startsWith("at least ")) {
            digits = digits.substring("at least ".length());
        } else if (digits.startsWith("before ")) {
            digits = digits.substring("before ".length());
        }
        int end = 0;
        while (end < digits.length() && Character.isDigit(digits.charAt(end))) {
            end++;
        }
        return end == 0 ? null : Integer.valueOf(digits.substring(0, end));
    }

    private static Placement placement(ClusterConnection connection, List<String> notes) {
        try {
            return new Placement(KafkaPartitionReads.allPartitions(connection, null, PLACEMENT), true, null);
        } catch (RuntimeException e) {
            // The exception's own text is not sent: it can carry an address.
            String reason = PLACEMENT_UNREAD + ": " + TopologyGraphSupport.failureWords(e);
            notes.add(reason);
            return new Placement(List.of(), false, reason);
        }
    }

    private static List<Integer> replicasOf(Resource partition) {
        return KafkaPlacement.ints(
                partition.attributes().raw(KafkaKinds.REPLICAS).orElse(null));
    }

    /**
     * A broker that holds replicas but that the cluster does not list, such as a stopped one on Kafka before 4.0, is
     * still a box, not a reached one, so the edges to it and the copies it holds stay in the picture.
     */
    private static Nodes withUnlisted(Nodes nodes, List<Resource> partitions, List<String> notes) {
        Set<Integer> listed = new HashSet<>();
        nodes.brokers().stream().map(Described::id).filter(Objects::nonNull).forEach(listed::add);
        Set<Integer> unlisted = new TreeSet<>();
        partitions.stream().flatMap(partition -> replicasOf(partition).stream()).forEach(replica -> {
            if (!listed.contains(replica)) {
                unlisted.add(replica);
            }
        });
        if (unlisted.isEmpty()) {
            return nodes;
        }
        List<Described> brokers = new ArrayList<>(nodes.brokers());
        List<Controller> controllers = new ArrayList<>(nodes.controllers());
        for (int id : unlisted) {
            // A node of unknown role that keeps replicas is a broker, so it takes the place it had as a controller.
            Controller unread = controllers.stream()
                    .filter(c -> !c.roleRead() && Integer.toString(id).equals(c.id()))
                    .findFirst()
                    .orElse(null);
            controllers.remove(unread);
            String reason = unread == null ? UNLISTED : unread.reason();
            brokers.add(new Described(Integer.toString(id), null, null, false, true, reason, false, id, null));
        }
        notes.add(UNLISTED_NOTE.formatted(unlisted.stream().map(String::valueOf).collect(Collectors.joining(", "))));
        return new Nodes(nodes.rawMode(), nodes.version(), brokers, controllers, nodes.voters(), nodes.leader());
    }

    /** One partition as the placement read gives it. */
    private record Placed(String topic, Integer leader, List<Integer> replicas, List<Integer> offlineReplicas) {

        static Placed of(Resource partition) {
            Integer leader = KafkaPlacement.integer(
                    partition.attributes().raw(KafkaKinds.LEADER).orElse(null));
            List<Integer> replicas = replicasOf(partition);
            List<Integer> inSync = KafkaPlacement.ints(
                    partition.attributes().raw(KafkaKinds.IN_SYNC_REPLICAS).orElse(null));
            return new Placed(
                    KafkaPlacement.topic(partition),
                    leader,
                    replicas,
                    KafkaPlacement.offline(leader, replicas, inSync));
        }

        boolean noLeader() {
            return leader == null;
        }

        boolean underReplicated() {
            return !noLeader() && !offlineReplicas.isEmpty();
        }

        boolean mismatch() {
            return !noLeader() && !KafkaPlacement.preferred(leader, replicas);
        }
    }

    /** The running counts of one pass over the partitions. */
    private static final class Tally {

        private final Map<Integer, long[]> counts = new HashMap<>();
        private final Map<Pair, long[]> pairs = new TreeMap<>();
        private final Set<String> topics = new HashSet<>();
        private final Map<String, long[]> attention = new TreeMap<>();
        private long under;
        private long offline;
        private long preferred;

        Tally(Nodes nodes) {
            nodes.brokers().stream()
                    .map(Described::id)
                    .filter(Objects::nonNull)
                    .forEach(id -> counts.put(id, new long[4]));
        }

        void add(Resource partition) {
            Placed placed = Placed.of(partition);
            topics.add(placed.topic());
            countProblems(placed);
            if (KafkaPlacement.needsAttention(partition)) {
                countAttention(placed);
            }
            placed.replicas().forEach(replica -> countReplica(placed, replica));
            countPairs(placed);
        }

        private void countProblems(Placed placed) {
            if (placed.noLeader()) {
                offline++;
            } else if (placed.underReplicated()) {
                under++;
            }
            if (placed.mismatch()) {
                preferred++;
            }
        }

        private void countAttention(Placed placed) {
            long[] topicCounts = attention.computeIfAbsent(placed.topic(), _ -> new long[3]);
            topicCounts[0] += placed.noLeader() ? 1 : 0;
            topicCounts[1] += placed.underReplicated() ? 1 : 0;
            topicCounts[2] += placed.mismatch() ? 1 : 0;
        }

        private void countReplica(Placed placed, int replica) {
            long[] count = counts.get(replica);
            if (count == null) {
                return;
            }
            count[1]++;
            if (placed.leader() != null && placed.leader() == replica) {
                count[0]++;
            }
            if (placed.offlineReplicas().contains(replica)) {
                count[2]++;
            }
            if (placed.noLeader()) {
                count[3]++;
            }
        }

        private void countPairs(Placed placed) {
            List<Integer> ordered =
                    placed.replicas().stream().distinct().sorted().toList();
            for (int i = 0; i < ordered.size(); i++) {
                for (int j = i + 1; j < ordered.size(); j++) {
                    countPair(placed, ordered.get(i), ordered.get(j));
                }
            }
        }

        private void countPair(Placed placed, int a, int b) {
            long[] pair = pairs.computeIfAbsent(new Pair(a, b), _ -> new long[3]);
            pair[0]++;
            if (placed.offlineReplicas().contains(a) || placed.offlineReplicas().contains(b)) {
                pair[1]++;
            }
            if (placed.noLeader()) {
                pair[2]++;
            }
        }

        Derived result(Nodes nodes, int partitions, boolean placementRead) {
            Map<String, Counts> byBroker = new HashMap<>();
            if (placementRead) {
                nodes.brokers().stream().filter(broker -> broker.id() != null).forEach(broker -> {
                    long[] count = counts.get(broker.id());
                    if (count != null) {
                        byBroker.put(broker.nativeId(), new Counts(count[0], count[1], count[2], count[3]));
                    }
                });
            }
            return new Derived(byBroker, pairs, topics.size(), partitions, under, offline, preferred, attention);
        }
    }

    private static Derived derive(Nodes nodes, List<Resource> partitions, boolean placementRead) {
        Tally tally = new Tally(nodes);
        partitions.forEach(tally::add);
        return tally.result(nodes, partitions.size(), placementRead);
    }

    /** The first release a node actually reported. One with none does not hide a later one. */
    private static String reportedVersion(Partial<List<NodeDescription>> described) {
        return described.value().stream()
                .map(node -> node.attributes()
                        .raw(ATTR_CLUSTER_VERSION)
                        .map(String::valueOf)
                        .filter(value -> !value.isBlank()))
                .flatMap(Optional::stream)
                .findFirst()
                .orElse(null);
    }

    /** The nodes as they are read, collected one at a time. */
    private static final class Roster {

        private final List<Described> brokers = new ArrayList<>();
        private final List<Controller> controllers = new ArrayList<>();
        private final List<Voter> voters = new ArrayList<>();
        private String leader;
        private String rawMode;

        void add(NodeDescription node, BrokerException unreached) {
            if (rawMode == null) {
                rawMode = node.attributes()
                        .raw(ATTR_CLUSTER_MODE)
                        .map(String::valueOf)
                        .orElse(null);
            }
            boolean answered = unreached == null;
            boolean up = answered && serving(node);
            Voter voter = voter(node, answered, up);
            if (node.functions().contains(NodeFunction.BROKER)) {
                brokers.add(described(node, unreached, voter));
            } else if (node.functions().contains(NodeFunction.CONTROLLER)) {
                controllers.add(new Controller(
                        node.nativeId(),
                        lag(node),
                        up && !behind(node),
                        isTrue(node, ATTR_QUORUM_LEADER),
                        up,
                        reasonOf(node, unreached),
                        true));
            }
        }

        private Voter voter(NodeDescription node, boolean answered, boolean up) {
            if (!isTrue(node, ATTR_QUORUM_VOTER)) {
                return null;
            }
            Voter voter = new Voter(node.nativeId(), lag(node), up && !behind(node), answered, serving(node));
            voters.add(voter);
            if (isTrue(node, ATTR_QUORUM_LEADER)) {
                leader = node.nativeId();
            }
            return voter;
        }

        /**
         * A node that failed and was not listed at all is still a box, but its functions are not known: it is not
         * claimed to be a broker (it is promoted to one when partitions keep replicas on it).
         */
        void addUnlisted(NodeId id, BrokerException failure) {
            controllers.add(new Controller(
                    id.value(), null, false, false, false, TopologyGraphSupport.failureWords(failure), false));
        }

        Nodes nodes(String version) {
            return new Nodes(rawMode, version, brokers, controllers, voters, leader);
        }

        private static boolean behind(NodeDescription node) {
            return node.conditions().stream()
                    .anyMatch(c -> c.type().equals(ConditionTypes.OUT_OF_SYNC) && c.status() == ConditionStatus.TRUE);
        }

        private static Described described(NodeDescription node, BrokerException failure, Voter voter) {
            String reason = reasonOf(node, failure);
            return new Described(
                    node.nativeId(),
                    node.attributes().raw(ATTR_RACK).map(String::valueOf).orElse(null),
                    node.endpoints().stream().map(Endpoint::address).findFirst().orElse(null),
                    failure == null && serving(node),
                    failure != null,
                    reason,
                    isTrue(node, ATTR_QUORUM_LEADER),
                    id(node.nativeId()),
                    voter);
        }

        private static boolean isTrue(NodeDescription node, String key) {
            return node.attributes()
                    .raw(key)
                    .map(v -> Boolean.parseBoolean(String.valueOf(v)))
                    .orElse(false);
        }

        /** Whether the cluster does not say the node is out of service. */
        private static boolean serving(NodeDescription node) {
            return node.conditions().stream()
                    .noneMatch(c -> c.type().equals(ConditionTypes.SERVING) && c.status() == ConditionStatus.FALSE);
        }

        /** Why a node is not reached: fixed words for a failed call, the cluster's own words when it says it is fenced. */
        private static String reasonOf(NodeDescription node, BrokerException failure) {
            if (failure != null) {
                return TopologyGraphSupport.failureWords(failure);
            }
            return node.conditions().stream()
                    .filter(c -> c.type().equals(ConditionTypes.SERVING) && c.status() == ConditionStatus.FALSE)
                    .map(Condition::message)
                    .findFirst()
                    .orElse(null);
        }

        private static Long lag(NodeDescription node) {
            return node.attributes()
                    .raw(ATTR_QUORUM_LAG)
                    .map(v -> ((Number) v).longValue())
                    .orElse(null);
        }

        /** Null when the native id is not a broker number, so its partitions cannot be counted. */
        private static Integer id(String nativeId) {
            try {
                return Integer.valueOf(nativeId);
            } catch (NumberFormatException _) {
                return null;
            }
        }
    }

    private static Nodes nodes(Partial<List<NodeDescription>> described) {
        Roster roster = new Roster();
        Set<NodeId> seen = new HashSet<>();
        for (NodeDescription node : described.value()) {
            seen.add(node.node());
            roster.add(node, described.failures().get(node.node()));
        }
        described.failures().entrySet().stream()
                .filter(failure -> !seen.contains(failure.getKey()))
                .forEach(failure -> roster.addUnlisted(failure.getKey(), failure.getValue()));
        return roster.nodes(reportedVersion(described));
    }

    /**
     * {@code caughtUp} is false for a voter whose node is not reached or not serving, whatever lag it last reported;
     * {@code reached} is only whether it answered.
     */
    record Voter(String id, Long lag, boolean caughtUp, boolean reached, boolean serving) {}

    /** What the quorum can say: unavailable (ZooKeeper, unknown, none reported) is not healthy. */
    record Quorum(boolean available, String reason, String leader, List<Voter> voters, boolean majority) {}

    /**
     * A controller-only node. {@code reached} is whether it answered and is serving; {@code roleRead} is false for a
     * node that did not answer and was not listed, whose role is not known.
     */
    private record Controller(
            String id, Long lag, boolean caughtUp, boolean leader, boolean reached, String reason, boolean roleRead) {}

    private record Nodes(
            String rawMode,
            String version,
            List<Described> brokers,
            List<Controller> controllers,
            List<Voter> voters,
            String leader) {}

    /** {@code failed} is a broker that did not answer; one that answered and is fenced is not serving. */
    private record Described(
            String nativeId,
            String rack,
            String address,
            boolean reachable,
            boolean failed,
            String reason,
            boolean quorumLeader,
            Integer id,
            Voter voter) {}

    private record Placement(List<Resource> partitions, boolean read, String reason) {}

    private record Counts(long leaders, long replicas, long outOfSync, long offline) {}

    private record Pair(int a, int b) implements Comparable<Pair> {
        @Override
        public int compareTo(Pair other) {
            int byA = Integer.compare(a, other.a);
            return byA != 0 ? byA : Integer.compare(b, other.b);
        }
    }

    /** {@code pairs} hold shared partitions, those with a copy out of sync, and those without a leader. */
    private record Derived(
            Map<String, Counts> counts,
            Map<Pair, long[]> pairs,
            int topics,
            int partitions,
            long under,
            long offline,
            long preferred,
            Map<String, long[]> attention) {}
}
