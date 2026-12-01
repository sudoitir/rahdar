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
            "Replicas are kept on broker(s) %s, which the cluster does not list: they are" + " shown as not reached.";

    /** Leader, replicas and the in-sync set. Offsets and log dirs would wait on a broker that is down. */
    private static final Set<String> PLACEMENT =
            Set.of(KafkaKinds.LEADER, KafkaKinds.REPLICAS, KafkaKinds.IN_SYNC_REPLICAS);

    /** What a cluster that did not answer signs as, so a viewer refetches and sees it. */
    static final String UNREACHABLE_SIGNAL = "unreachable";

    private final BrokerGateway gateway;

    /**
     * What the scrape can tell of the picture without the partition walk: each broker's and controller's state, and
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
        Placement placement;
        Nodes nodes = nodes(described);
        List<String> notes = new ArrayList<>();
        String mode = viewMode(nodes.rawMode());
        Quorum quorum = quorum(mode, nodes.voters(), nodes.leader(), notes);
        fenceNote(mode, nodes.version()).ifPresent(notes::add);
        placement = placement(connection, notes);
        nodes = withUnlisted(nodes, placement.partitions(), notes);
        Derived derived = derive(nodes, placement.partitions(), placement.read());
        boolean capped = placement.read() && derived.topics() >= TOPIC_CAP;
        if (capped) {
            notes.add(TOPIC_CAP_REASON);
        }
        return draw(nodes, quorum, placement, derived, capped, names, notes, observedAt);
    }

    // ---- the picture --------------------------------------------------------------------------------------------

    private static TopologyGraphView draw(
            Nodes nodes,
            Quorum quorum,
            Placement placement,
            Derived derived,
            boolean capped,
            boolean names,
            List<String> notes,
            Instant observedAt) {
        boolean racked = nodes.brokers().stream().anyMatch(b -> b.rack() != null);
        List<TopologyNode> graphNodes = new ArrayList<>();
        Map<Integer, String> brokerNodeIds = new HashMap<>();
        for (Described broker : nodes.brokers()) {
            Counts counts = derived.counts().get(broker.nativeId());
            TopologyNode node = brokerNode(broker, counts, placement, groupOf(broker, racked));
            graphNodes.add(node);
            if (broker.id() != null) {
                brokerNodeIds.put(broker.id(), node.id());
            }
        }
        for (Controller controller : nodes.controllers()) {
            graphNodes.add(controllerNode(controller));
        }

        List<TopologyEdge> allEdges = edges(derived.pairs(), brokerNodeIds);
        List<TopologyEdge> edges = allEdges.size() > EDGE_CAP ? capEdges(allEdges) : allEdges;
        int omitted = allEdges.size() - edges.size();
        if (omitted > 0) {
            notes.add(EDGES_CAPPED);
        }

        List<TopologyGroup> groups = groups(nodes, quorum, graphNodes, racked);
        List<TopologyAttention> attention = attention(nodes, quorum, groups, derived, placement.read(), names);

        boolean read = placement.read();
        int total = nodes.brokers().size();
        int answered =
                (int) nodes.brokers().stream().filter(Described::reachable).count();
        int unanswered = total - answered;
        String brokersReason = unanswered + " of " + total + " brokers did not answer.";
        if (unanswered > 0) {
            notes.add(brokersReason);
        }
        String reason = !read
                ? placement.reason()
                : unanswered > 0 ? brokersReason : capped ? TOPIC_CAP_REASON : omitted > 0 ? EDGES_CAPPED : null;
        boolean complete = read && unanswered == 0 && !capped && omitted == 0;
        List<TopologyStripItem> items = stripItems(derived, read, capped, names, placement.reason());
        List<TopologyTone> tones = new ArrayList<>();
        graphNodes.forEach(n -> tones.add(n.tone()));
        groups.forEach(g -> tones.add(g.tone()));
        items.forEach(i -> tones.add(i.tone()));
        TopologyStrip strip = new TopologyStrip(
                TopologyGraphSupport.stripTone(tones, graphNodes, answered, total, complete), answered, total, items);
        List<TopologyWithheld> withheld = !names && read && !derived.attention().isEmpty()
                ? List.of(new TopologyWithheld(
                        TopologyWithheldWhat.TOPIC_NAMES, Permissions.DESTINATION_READ, TOPICS_WITHHELD))
                : List.of();
        return new TopologyGraphView(
                KafkaModule.SYSTEM,
                observedAt,
                TopologyGraphSupport.signature(graphNodes, edges),
                complete,
                reason,
                List.copyOf(notes),
                withheld,
                strip,
                columns(),
                groups,
                graphNodes,
                edges,
                omitted,
                attention);
    }

    private static List<TopologyColumn> columns() {
        return List.of(
                new TopologyColumn("node", "Node", TopologyFactKind.IDENTIFIER, TopologyPriority.ESSENTIAL),
                new TopologyColumn("role", "Role", TopologyFactKind.STATUS, TopologyPriority.HIGH),
                new TopologyColumn("state", "State", TopologyFactKind.TEXT, TopologyPriority.HIGH),
                new TopologyColumn("leaders", "Leaders", TopologyFactKind.TEXT, TopologyPriority.NORMAL),
                new TopologyColumn("replicas", "Replicas held", TopologyFactKind.TEXT, TopologyPriority.NORMAL),
                new TopologyColumn("outOfSync", "Out of sync", TopologyFactKind.TEXT, TopologyPriority.NORMAL),
                new TopologyColumn("rack", "Rack", TopologyFactKind.TEXT, TopologyPriority.LOW),
                new TopologyColumn("quorum", "Controller quorum", TopologyFactKind.TEXT, TopologyPriority.LOW),
                new TopologyColumn("address", "Address", TopologyFactKind.CODE, TopologyPriority.LOW));
    }

    private static String groupOf(Described broker, boolean racked) {
        if (!racked) {
            return "cluster:brokers";
        }
        return broker.rack() == null ? "rack:unassigned" : "rack:" + broker.rack();
    }

    private static TopologyNode brokerNode(Described broker, Counts counts, Placement placement, String rackGroup) {
        boolean voter = broker.voter() != null;
        TopologyNodeKind kind = voter ? TopologyNodeKind.BROKER_CONTROLLER : TopologyNodeKind.BROKER;
        String role =
                voter ? (broker.quorumLeader() ? "Broker and controller (leader)" : "Broker and controller") : "Broker";
        Long leaders = counts == null || !placement.read() ? null : counts.leaders();
        Long replicas = counts == null || !placement.read() ? null : counts.replicas();
        Long outOfSync = counts == null || !placement.read() ? null : counts.outOfSync();
        Long offline = counts == null || !placement.read() ? null : counts.offline();
        String unread = !placement.read() ? placement.reason() : ID_NOT_A_NUMBER;

        TopologyTone tone;
        TopologyMark mark;
        String state;
        String why = broker.reason();
        if (!broker.reachable()) {
            // Rahdar cannot say what state a broker it did not reach is in, whatever the cluster says of it; the
            // cluster's own words, such as that it is fenced, are the reason.
            tone = TopologyTone.UNKNOWN;
            mark = TopologyMark.DOWN;
            state = "Not reached";
        } else if (offline != null && offline > 0) {
            tone = TopologyTone.DANGER;
            mark = TopologyMark.LIVE;
            state = "Serving, " + offline + (offline == 1 ? " partition it holds has" : " partitions it holds have")
                    + " no leader";
        } else if (outOfSync != null && outOfSync > 0) {
            tone = TopologyTone.WARN;
            mark = TopologyMark.LIVE;
            state = "Serving, " + outOfSync + (outOfSync == 1 ? " replica" : " replicas") + " out of sync";
        } else if (voter && !broker.voter().caughtUp()) {
            tone = TopologyTone.WARN;
            mark = TopologyMark.BEHIND;
            state = "Serving, behind the controller quorum";
        } else {
            tone = TopologyTone.OK;
            mark = TopologyMark.LIVE;
            state = "Serving";
        }
        List<TopologyMeasure> measures = new ArrayList<>();
        measures.add(count(TopologyMeasureKey.LEADERS, "Leaders", leaders, unread));
        measures.add(count(TopologyMeasureKey.REPLICAS, "Replicas held", replicas, unread));
        measures.add(count(TopologyMeasureKey.OUT_OF_SYNC, "Out of sync", outOfSync, unread));
        if (voter) {
            measures.add(lag(broker.voter().lag()));
        }
        List<String> groupIds = voter ? List.of(rackGroup, QUORUM_GROUP) : List.of(rackGroup);
        List<TopologyFact> facts = List.of(
                new TopologyFact(
                        "node", "Node", broker.nativeId(), broker.nativeId(), TopologyFactKind.IDENTIFIER, null),
                new TopologyFact("role", "Role", role, role, TopologyFactKind.STATUS, null),
                new TopologyFact("state", "State", state, null, TopologyFactKind.TEXT, why),
                numberFact("leaders", "Leaders", leaders, unread),
                numberFact("replicas", "Replicas held", replicas, unread),
                numberFact("outOfSync", "Out of sync", outOfSync, unread),
                new TopologyFact(
                        "rack",
                        "Rack",
                        broker.rack(),
                        broker.rack() == null ? "" : broker.rack(),
                        TopologyFactKind.TEXT,
                        broker.rack() == null ? "Not reported" : null),
                new TopologyFact("quorum", "Controller quorum", quorumFact(broker), null, TopologyFactKind.TEXT, null),
                new TopologyFact(
                        "address",
                        "Address",
                        broker.address(),
                        broker.address() == null ? "" : broker.address(),
                        TopologyFactKind.CODE,
                        broker.address() == null ? "Not reported" : null));
        return new TopologyNode(
                "kafka:" + kind.wire() + ":" + broker.nativeId(),
                broker.nativeId(),
                kind,
                role,
                groupIds,
                mark,
                tone,
                state,
                why,
                measures,
                facts,
                List.of(new TopologyLink("Broker configuration", "kafka/brokers/" + broker.nativeId() + "/config")),
                List.of(),
                List.of());
    }

    private static String quorumFact(Described broker) {
        if (broker.voter() == null) {
            return "Not a voter";
        }
        return broker.quorumLeader()
                ? "Voter, leader"
                : broker.voter().caughtUp() ? "Voter, caught up" : "Voter, behind";
    }

    private static TopologyNode controllerNode(Controller controller) {
        boolean behind = !controller.caughtUp();
        String role = controller.leader() ? "Controller (leader)" : "Controller";
        String state = behind
                ? (controller.lag() == null
                        ? "Behind the quorum leader"
                        : "Behind the quorum leader by " + controller.lag() + " records")
                : "Voter, caught up";
        List<TopologyFact> facts = List.of(
                new TopologyFact("node", "Node", controller.id(), controller.id(), TopologyFactKind.IDENTIFIER, null),
                new TopologyFact("role", "Role", role, role, TopologyFactKind.STATUS, null),
                new TopologyFact("state", "State", state, null, TopologyFactKind.TEXT, null),
                new TopologyFact("leaders", "Leaders", null, null, TopologyFactKind.TEXT, "Not a broker"),
                new TopologyFact("replicas", "Replicas held", null, null, TopologyFactKind.TEXT, "Not a broker"),
                new TopologyFact("outOfSync", "Out of sync", null, null, TopologyFactKind.TEXT, "Not a broker"),
                new TopologyFact("rack", "Rack", null, "", TopologyFactKind.TEXT, "Not reported"),
                new TopologyFact(
                        "quorum",
                        "Controller quorum",
                        controller.leader() ? "Voter, leader" : behind ? "Voter, behind" : "Voter, caught up",
                        null,
                        TopologyFactKind.TEXT,
                        null),
                new TopologyFact("address", "Address", null, "", TopologyFactKind.CODE, "Not reported"));
        return new TopologyNode(
                "kafka:controller:" + controller.id(),
                controller.id(),
                TopologyNodeKind.CONTROLLER,
                role,
                List.of(QUORUM_GROUP),
                behind ? TopologyMark.BEHIND : TopologyMark.LIVE,
                behind ? TopologyTone.WARN : TopologyTone.OK,
                state,
                null,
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
                lag == null ? "Not reported" : null);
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

    private static List<TopologyGroup> groups(
            Nodes nodes, Quorum quorum, List<TopologyNode> graphNodes, boolean racked) {
        Map<String, List<TopologyTone>> toneOf = new LinkedHashMap<>();
        Map<String, String> labelOf = new LinkedHashMap<>();
        Map<String, TopologyGroupKind> kindOf = new LinkedHashMap<>();
        for (Described broker : nodes.brokers()) {
            String id = groupOf(broker, racked);
            toneOf.computeIfAbsent(id, _ -> new ArrayList<>());
            kindOf.put(id, racked ? TopologyGroupKind.RACK : TopologyGroupKind.CLUSTER);
            labelOf.put(id, !racked ? "Brokers" : broker.rack() == null ? "No rack reported" : "Rack " + broker.rack());
        }
        for (TopologyNode node : graphNodes) {
            String first = node.groupIds().getFirst();
            if (toneOf.containsKey(first)) {
                toneOf.get(first).add(node.tone());
            }
        }
        List<TopologyGroup> groups = new ArrayList<>();
        toneOf.forEach((id, tones) -> {
            TopologyTone tone = TopologyGraphSupport.worst(tones);
            groups.add(new TopologyGroup(id, kindOf.get(id), labelOf.get(id), tone, null, null));
        });
        groups.sort(Comparator.comparing(TopologyGroup::id));
        groups.add(quorumGroup(quorum));
        return groups;
    }

    private static TopologyGroup quorumGroup(Quorum quorum) {
        TopologyTone tone;
        String words;
        Boolean majority;
        if (!quorum.available()) {
            tone = TopologyTone.UNKNOWN;
            words = quorum.reason();
            majority = null;
        } else {
            List<Voter> voters = quorum.voters();
            long caughtUp = voters.stream().filter(Voter::caughtUp).count();
            String trouble = voters.stream()
                    .filter(v -> !v.caughtUp())
                    .map(v -> v.reached()
                            ? "voter " + v.id() + " behind" + (v.lag() == null ? "" : " by " + v.lag() + " records")
                            : "voter " + v.id() + " not reached")
                    .collect(Collectors.joining("; "));
            String count = caughtUp + " of " + voters.size() + " voters caught up";
            if (!quorum.majority()) {
                tone = TopologyTone.DANGER;
                words = quorum.leader() == null
                        ? "No leader was elected, so no majority is counted; " + count
                        : "Fewer than a majority of the voters are caught up: " + count;
                majority = false;
            } else {
                tone = trouble.isEmpty() ? TopologyTone.OK : TopologyTone.WARN;
                words = (trouble.isEmpty() ? "All " + voters.size() + " voters are caught up" : count) + ", leader "
                        + quorum.leader();
                majority = true;
            }
            if (!trouble.isEmpty()) {
                words += " (" + trouble + ")";
            }
        }
        return new TopologyGroup(
                QUORUM_GROUP,
                TopologyGroupKind.QUORUM,
                "Controller quorum",
                tone,
                words,
                new TopologyQuorum(quorum.leader(), majority, quorum.reason()));
    }

    private static List<TopologyEdge> edges(Map<Pair, long[]> pairs, Map<Integer, String> brokerNodeIds) {
        List<TopologyEdge> edges = new ArrayList<>();
        pairs.forEach((pair, count) -> {
            String from = brokerNodeIds.get(pair.a());
            String to = brokerNodeIds.get(pair.b());
            if (from == null || to == null) {
                return;
            }
            long shared = count[0];
            long outOfSync = count[1];
            long offline = count[2];
            TopologyTone tone = offline > 0 ? TopologyTone.DANGER : outOfSync > 0 ? TopologyTone.WARN : TopologyTone.OK;
            StringBuilder words =
                    new StringBuilder().append(shared).append(shared == 1 ? " shared partition" : " shared partitions");
            if (outOfSync > 0) {
                words.append(", ").append(outOfSync).append(" with a copy out of sync");
            }
            if (offline > 0) {
                words.append(", ").append(offline).append(" without a leader");
            }
            edges.add(new TopologyEdge(
                    "co-replication:" + from + "|" + to,
                    from,
                    to,
                    TopologyEdgeKind.CO_REPLICATION,
                    tone,
                    words.toString(),
                    (int) Math.min(shared, Integer.MAX_VALUE),
                    offline > 0,
                    false));
        });
        return edges;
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

    private static List<TopologyStripItem> stripItems(
            Derived derived, boolean read, boolean capped, boolean names, String unread) {
        List<TopologyStripItem> items = new ArrayList<>();
        items.add(
                problem("offline", "Offline partitions", derived.offline(), read, capped, TopologyTone.DANGER, unread));
        items.add(problem(
                "underReplicated",
                "Under-replicated partitions",
                derived.under(),
                read,
                capped,
                TopologyTone.WARN,
                unread));
        items.add(problem(
                "preferredLeaderMismatches",
                "Preferred leader mismatches",
                derived.preferred(),
                read,
                capped,
                TopologyTone.WARN,
                unread));
        items.add(inventory("topics", "Topics", (long) derived.topics(), read, capped, unread));
        items.add(inventory("partitions", "Partitions", (long) derived.partitions(), read, capped, unread));
        long listed = Math.min(derived.attention().size(), TOP);
        long left = names
                ? derived.attention().size() - listed
                : derived.attention().size();
        items.add(new TopologyStripItem(
                "topicNamesOmitted",
                "Topic names not listed",
                read ? (double) left : null,
                read ? TopologyUnit.COUNT : null,
                false,
                read ? TopologyTone.OK : TopologyTone.UNKNOWN,
                !read ? unread : !names && left > 0 ? TOPICS_WITHHELD : null));
        return items;
    }

    private static TopologyStripItem problem(
            String key, String label, long value, boolean read, boolean capped, TopologyTone tone, String unread) {
        if (!read) {
            return new TopologyStripItem(key, label, null, null, false, TopologyTone.UNKNOWN, unread);
        }
        return new TopologyStripItem(
                key, label, (double) value, TopologyUnit.COUNT, capped, value > 0 ? tone : TopologyTone.OK, null);
    }

    private static TopologyStripItem inventory(
            String key, String label, long value, boolean read, boolean capped, String unread) {
        return read
                ? new TopologyStripItem(key, label, (double) value, TopologyUnit.COUNT, capped, TopologyTone.OK, null)
                : new TopologyStripItem(key, label, null, null, false, TopologyTone.UNKNOWN, unread);
    }

    private static List<TopologyAttention> attention(
            Nodes nodes, Quorum quorum, List<TopologyGroup> groups, Derived derived, boolean read, boolean names) {
        List<TopologyAttention> rows = new ArrayList<>();
        TopologyGroup quorumGroup = groups.getLast();
        if (quorumGroup.tone() != TopologyTone.OK) {
            rows.add(new TopologyAttention(
                    QUORUM_GROUP, "Controller quorum", quorumGroup.words(), quorumGroup.tone(), null));
        }
        for (Described broker : nodes.brokers()) {
            if (!broker.reachable()) {
                rows.add(new TopologyAttention(
                        "broker:" + broker.nativeId(),
                        "Broker " + broker.nativeId(),
                        "Not reached" + (broker.reason() == null ? "" : ": " + broker.reason()),
                        TopologyTone.UNKNOWN,
                        "kafka/brokers/" + broker.nativeId() + "/config"));
            }
        }
        if (read && names) {
            derived.attention().entrySet().stream().limit(TOP).forEach(entry -> {
                long[] counts = entry.getValue();
                List<String> parts = new ArrayList<>();
                if (counts[0] > 0) {
                    parts.add(counts[0]
                            + (counts[0] == 1 ? " partition without a leader" : " partitions without a leader"));
                }
                if (counts[1] > 0) {
                    parts.add(counts[1] + " under-replicated");
                }
                if (counts[2] > 0) {
                    parts.add(counts[2] + " not on the preferred leader");
                }
                rows.add(new TopologyAttention(
                        "topic:" + entry.getKey(),
                        entry.getKey(),
                        String.join(", ", parts),
                        counts[0] > 0 ? TopologyTone.DANGER : TopologyTone.WARN,
                        "kafka/topics/" + entry.getKey()));
            });
        }
        return rows;
    }

    // ---- the read -----------------------------------------------------------------------------------------------

    /** kraft, zookeeper, or unknown. Absent is unknown: it is not ZooKeeper and it is not healthy. */
    static String viewMode(String raw) {
        if (raw == null) {
            return "Unknown";
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "kraft" -> "KRaft";
            case "zookeeper" -> "ZooKeeper";
            default -> "Unknown";
        };
    }

    private static Quorum quorum(String mode, List<Voter> voters, String leader, List<String> notes) {
        if ("ZooKeeper".equals(mode)) {
            notes.add(ZOOKEEPER_QUORUM);
            return quorum(false, List.of(), null);
        }
        if ("Unknown".equals(mode)) {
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
            String reason = PLACEMENT_UNREAD + ": " + e.getMessage();
            notes.add(reason);
            return new Placement(List.of(), false, reason);
        }
    }

    /**
     * A broker that holds replicas but that the cluster does not list, such as a stopped one on Kafka before 4.0, is
     * still a box, not a reached one, so the edges to it and the copies it holds stay in the picture.
     */
    private static Nodes withUnlisted(Nodes nodes, List<Resource> partitions, List<String> notes) {
        Set<Integer> listed = new HashSet<>();
        nodes.brokers().forEach(b -> {
            if (b.id() != null) {
                listed.add(b.id());
            }
        });
        Set<Integer> unlisted = new TreeSet<>();
        for (Resource partition : partitions) {
            for (int replica : KafkaPlacement.ints(
                    partition.attributes().raw(KafkaKinds.REPLICAS).orElse(null))) {
                if (!listed.contains(replica)) {
                    unlisted.add(replica);
                }
            }
        }
        if (unlisted.isEmpty()) {
            return nodes;
        }
        List<Described> brokers = new ArrayList<>(nodes.brokers());
        for (int id : unlisted) {
            brokers.add(new Described(Integer.toString(id), null, null, false, true, UNLISTED, false, id, null));
        }
        notes.add(UNLISTED_NOTE.formatted(unlisted.stream().map(String::valueOf).collect(Collectors.joining(", "))));
        return new Nodes(
                nodes.rawMode(), nodes.version(), brokers, nodes.controllers(), nodes.voters(), nodes.leader());
    }

    private static Derived derive(Nodes nodes, List<Resource> partitions, boolean placementRead) {
        Map<Integer, long[]> counts = new HashMap<>();
        for (Described broker : nodes.brokers()) {
            if (broker.id() != null) {
                counts.put(broker.id(), new long[4]);
            }
        }
        Map<Pair, long[]> pairs = new TreeMap<>();
        long under = 0;
        long offline = 0;
        long preferred = 0;
        Set<String> topics = new HashSet<>();
        Map<String, long[]> attention = new TreeMap<>();
        for (Resource partition : partitions) {
            Integer leader = KafkaPlacement.integer(
                    partition.attributes().raw(KafkaKinds.LEADER).orElse(null));
            List<Integer> replicas = KafkaPlacement.ints(
                    partition.attributes().raw(KafkaKinds.REPLICAS).orElse(null));
            List<Integer> inSync = KafkaPlacement.ints(
                    partition.attributes().raw(KafkaKinds.IN_SYNC_REPLICAS).orElse(null));
            List<Integer> offlineReplicas = KafkaPlacement.offline(leader, replicas, inSync);
            String topic = KafkaPlacement.topic(partition);
            topics.add(topic);
            boolean noLeader = leader == null;
            boolean isUnder = !noLeader && !offlineReplicas.isEmpty();
            boolean mismatch = !noLeader && !KafkaPlacement.preferred(leader, replicas);
            if (noLeader) {
                offline++;
            } else if (isUnder) {
                under++;
            }
            if (mismatch) {
                preferred++;
            }
            if (KafkaPlacement.needsAttention(partition)) {
                long[] topicCounts = attention.computeIfAbsent(topic, _ -> new long[3]);
                topicCounts[0] += noLeader ? 1 : 0;
                topicCounts[1] += isUnder ? 1 : 0;
                topicCounts[2] += mismatch ? 1 : 0;
            }
            for (int replica : replicas) {
                long[] count = counts.get(replica);
                if (count == null) {
                    continue;
                }
                count[1]++;
                if (leader != null && leader == replica) {
                    count[0]++;
                }
                if (offlineReplicas.contains(replica)) {
                    count[2]++;
                }
                if (leader == null) {
                    count[3]++;
                }
            }
            List<Integer> ordered = replicas.stream().distinct().sorted().toList();
            for (int i = 0; i < ordered.size(); i++) {
                for (int j = i + 1; j < ordered.size(); j++) {
                    long[] pair = pairs.computeIfAbsent(new Pair(ordered.get(i), ordered.get(j)), _ -> new long[3]);
                    pair[0]++;
                    if (offlineReplicas.contains(ordered.get(i)) || offlineReplicas.contains(ordered.get(j))) {
                        pair[1]++;
                    }
                    if (noLeader) {
                        pair[2]++;
                    }
                }
            }
        }
        Map<String, Counts> byBroker = new HashMap<>();
        for (Described broker : nodes.brokers()) {
            long[] count = !placementRead || broker.id() == null ? null : counts.get(broker.id());
            if (count != null) {
                byBroker.put(broker.nativeId(), new Counts(count[0], count[1], count[2], count[3]));
            }
        }
        return new Derived(byBroker, pairs, topics.size(), partitions.size(), under, offline, preferred, attention);
    }

    /** The first release a node actually reported. One with none does not hide a later one. */
    private static String reportedVersion(Partial<List<NodeDescription>> described) {
        for (NodeDescription node : described.value()) {
            String reported = node.attributes()
                    .raw("kafka.cluster_version")
                    .map(String::valueOf)
                    .filter(value -> !value.isBlank())
                    .orElse(null);
            if (reported != null) {
                return reported;
            }
        }
        return null;
    }

    private static Nodes nodes(Partial<List<NodeDescription>> described) {
        List<Described> brokers = new ArrayList<>();
        List<Controller> controllers = new ArrayList<>();
        List<Voter> voters = new ArrayList<>();
        String leader = null;
        String rawMode = null;
        String version = reportedVersion(described);
        Set<NodeId> seen = new HashSet<>();
        for (NodeDescription node : described.value()) {
            seen.add(node.node());
            if (rawMode == null) {
                rawMode = node.attributes()
                        .raw("kafka.cluster_mode")
                        .map(String::valueOf)
                        .orElse(null);
            }
            BrokerException unreached = described.failures().get(node.node());
            boolean up = unreached == null && serving(node);
            Voter voter = null;
            if (isTrue(node, "kafka.quorum_voter")) {
                voter = new Voter(node.nativeId(), lag(node), up && !behind(node), up);
                voters.add(voter);
                if (isTrue(node, "kafka.quorum_leader")) {
                    leader = node.nativeId();
                }
            }
            boolean broker = node.functions().contains(NodeFunction.BROKER);
            boolean controller = node.functions().contains(NodeFunction.CONTROLLER);
            if (broker) {
                brokers.add(described(node, described.failures().get(node.node()), voter));
            } else if (controller) {
                controllers.add(new Controller(
                        node.nativeId(), lag(node), up && !behind(node), isTrue(node, "kafka.quorum_leader")));
            }
        }
        for (Map.Entry<NodeId, BrokerException> failure : described.failures().entrySet()) {
            if (seen.contains(failure.getKey())) {
                continue;
            }
            brokers.add(new Described(
                    failure.getKey().value(),
                    null,
                    failure.getValue().info().metadata().get("kafka.endpoint"),
                    false,
                    true,
                    failure.getValue().getMessage(),
                    false,
                    id(failure.getKey().value()),
                    null));
        }
        return new Nodes(rawMode, version, brokers, controllers, voters, leader);
    }

    private static boolean behind(NodeDescription node) {
        return node.conditions().stream()
                .anyMatch(c -> c.type().equals(ConditionTypes.OUT_OF_SYNC) && c.status() == ConditionStatus.TRUE);
    }

    /** Whether the cluster does not say the node is out of service. */
    private static boolean serving(NodeDescription node) {
        return node.conditions().stream()
                .noneMatch(c -> c.type().equals(ConditionTypes.SERVING) && c.status() == ConditionStatus.FALSE);
    }

    private static Described described(NodeDescription node, BrokerException failure, Voter voter) {
        boolean serving = serving(node);
        String reason = failure != null
                ? failure.getMessage()
                : node.conditions().stream()
                        .filter(c -> c.type().equals(ConditionTypes.SERVING) && c.status() == ConditionStatus.FALSE)
                        .map(Condition::message)
                        .findFirst()
                        .orElse(null);
        return new Described(
                node.nativeId(),
                node.attributes().raw("kafka.rack").map(String::valueOf).orElse(null),
                node.endpoints().stream().map(Endpoint::address).findFirst().orElse(null),
                failure == null && serving,
                failure != null,
                reason,
                isTrue(node, "kafka.quorum_leader"),
                id(node.nativeId()),
                voter);
    }

    private static Long lag(NodeDescription node) {
        return node.attributes()
                .raw("kafka.quorum_lag")
                .map(v -> ((Number) v).longValue())
                .orElse(null);
    }

    private static boolean isTrue(NodeDescription node, String key) {
        return node.attributes()
                .raw(key)
                .map(v -> Boolean.parseBoolean(String.valueOf(v)))
                .orElse(false);
    }

    /** Null when the native id is not a broker number, so its partitions cannot be counted. */
    private static Integer id(String nativeId) {
        try {
            return Integer.valueOf(nativeId);
        } catch (NumberFormatException _) {
            return null;
        }
    }

    /** {@code caughtUp} is false for a voter whose node is not reached, whatever lag it last reported. */
    record Voter(String id, Long lag, boolean caughtUp, boolean reached) {}

    /** What the quorum can say: unavailable (ZooKeeper, unknown, none reported) is not healthy. */
    record Quorum(boolean available, String reason, String leader, List<Voter> voters, boolean majority) {}

    private record Controller(String id, Long lag, boolean caughtUp, boolean leader) {}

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
