package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Condition;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.ConditionTypes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Nodes;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource.Viewer;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyAttention;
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
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyStripItem;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** One topology read. The boxes, the edges, the strip and the words come from the same snapshot. */
class KafkaTopologyGraphTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Viewer NAMES = new Viewer(true);
    private static final Viewer NO_NAMES = new Viewer(false);

    private final Resources resources = mock(Resources.class);
    private final Nodes nodes = mock(Nodes.class);
    private final ClusterConnection connection = mock(ClusterConnection.class);
    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final KafkaTopologyGraph source;

    KafkaTopologyGraphTest() {
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.resources()).thenReturn(resources);
        when(connection.nodes()).thenReturn(nodes);
        source = new KafkaTopologyGraph(gateway);
    }

    @BeforeEach
    void noCluster() {
        when(nodes.describe(Scope.whole())).thenReturn(Partial.complete(List.of(), List.of()));
        when(resources.read(any(ResourceQuery.class)))
                .thenReturn(Partial.complete(new ResourcePage(List.of(), Optional.empty()), List.of()));
    }

    @Test
    void threeBrokersShareTwoPairsAndTheWordsMatchTheEdges() {
        describe(kraft("1", true), kraft("2", false), kraft("3", false));
        partitions(
                partition("orders", 0, 1, List.of(1, 2), List.of(1, 2)),
                partition("orders", 1, 2, List.of(2, 3), List.of(2, 3)));

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.system()).isEqualTo("kafka");
        assertThat(graph.complete()).isTrue();
        assertThat(graph.incompleteReason()).isNull();
        assertThat(graph.nodes())
                .extracting(TopologyNode::id)
                .containsExactly("kafka:broker+controller:1", "kafka:broker+controller:2", "kafka:broker+controller:3");
        assertThat(graph.nodes()).allMatch(n -> n.tone() == TopologyTone.OK && n.mark() == TopologyMark.LIVE);
        assertThat(graph.edges())
                .extracting(TopologyEdge::id)
                .containsExactly(
                        "co-replication:kafka:broker+controller:1|kafka:broker+controller:2",
                        "co-replication:kafka:broker+controller:2|kafka:broker+controller:3");
        assertThat(graph.edges())
                .allMatch(e -> e.tone() == TopologyTone.OK
                        && e.kind() == TopologyEdgeKind.CO_REPLICATION
                        && !e.directed()
                        && !e.broken()
                        && e.count() == 1);
        assertThat(graph.edges().getFirst().words()).isEqualTo("1 shared partition");
        TopologyNode first = graph.nodes().getFirst();
        assertThat(measure(first, TopologyMeasureKey.LEADERS).value()).isEqualTo(1.0);
        assertThat(measure(first, TopologyMeasureKey.REPLICAS).value()).isEqualTo(1.0);
        assertThat(measure(first, TopologyMeasureKey.OUT_OF_SYNC).value()).isEqualTo(0.0);
        assertThat(item(graph, "topics").value()).isEqualTo(1.0);
        assertThat(item(graph, "partitions").value()).isEqualTo(2.0);
        assertThat(graph.strip().answered()).isEqualTo(3);
        assertThat(graph.strip().total()).isEqualTo(3);
        assertThat(graph.strip().tone()).isEqualTo(TopologyTone.OK);
        TopologyGroup quorum = graph.groups().getLast();
        assertThat(quorum.kind()).isEqualTo(TopologyGroupKind.QUORUM);
        assertThat(quorum.quorum().majority()).isTrue();
        assertThat(quorum.quorum().leader()).isEqualTo("1");
        assertThat(quorum.tone()).isEqualTo(TopologyTone.OK);
        assertThat(first.groupIds()).containsExactly("cluster:brokers", "quorum:controllers");
        assertThat(first.role()).isEqualTo("Broker and controller (leader)");
        assertThat(first.endpointIds()).isEmpty();
        assertThat(first.links())
                .singleElement()
                .satisfies(link -> assertThat(link.path()).isEqualTo("kafka/brokers/1/config"));
    }

    @Test
    void anUnreachableBrokerKeepsItsCountersAndItsEdgesWarn() {
        NodeDescription down = serving(kraft("3", false), false, "The controller has fenced this broker.");
        describe(kraft("1", true), kraft("2", false), down);
        partitions(partition("orders", 0, 1, List.of(1, 2, 3), List.of(1, 2)));

        TopologyGraphView graph = read(NAMES);

        TopologyNode third = node(graph, "kafka:broker+controller:3");
        assertThat(third.mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(third.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(third.state()).isEqualTo("Not reached");
        assertThat(third.reason()).contains("fenced");
        assertThat(measure(third, TopologyMeasureKey.REPLICAS).value()).isEqualTo(1.0);
        assertThat(measure(third, TopologyMeasureKey.OUT_OF_SYNC).value()).isEqualTo(1.0);
        assertThat(item(graph, "underReplicated").value()).isEqualTo(1.0);
        assertThat(item(graph, "underReplicated").tone()).isEqualTo(TopologyTone.WARN);
        assertThat(graph.strip().answered()).isEqualTo(2);
        assertThat(graph.strip().total()).isEqualTo(3);
        assertThat(graph.strip().tone()).isEqualTo(TopologyTone.WARN);
        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo("1 of 3 brokers did not answer.");
        assertThat(graph.notes()).doesNotContain("1 of 3 brokers did not answer.");
        assertThat(graph.groups().getLast().quorum().majority()).isTrue();
        // The stopped voter is not counted as caught up, whatever lag it last reported.
        assertThat(graph.groups().getLast().tone()).isEqualTo(TopologyTone.WARN);
        assertThat(graph.groups().getLast().words())
                .isEqualTo("2 of 3 voters caught up, leader 1 (voter 3 not serving)");
        assertThat(measure(third, TopologyMeasureKey.VOTER_LAG).value()).isEqualTo(0.0);
        assertThat(graph.edges())
                .filteredOn(edge -> edge.id().endsWith("|kafka:broker+controller:3"))
                .isNotEmpty()
                .allMatch(edge -> edge.tone() == TopologyTone.WARN
                        && edge.words().equals("1 shared partition, 1 with a copy out of sync"));
        assertThat(graph.edges())
                .filteredOn(
                        edge -> edge.id().equals("co-replication:kafka:broker+controller:1|kafka:broker+controller:2"))
                .allMatch(edge -> edge.tone() == TopologyTone.OK);
        assertThat(graph.attention()).extracting(TopologyAttention::id).contains("broker:3", "topic:orders");
        assertThat(graph.attention())
                .filteredOn(row -> row.id().equals("broker:3"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.tone()).isEqualTo(TopologyTone.WARN);
                    assertThat(row.words()).startsWith("Not reached");
                    assertThat(row.words()).contains("fenced");
                });
    }

    @Test
    void aStoppedBrokerTheClusterNoLongerListsStaysAsABoxWithItsWarningEdges() {
        // Kafka before 4.0 does not list a fenced broker, but the partitions still keep a replica on it.
        describe(kraft("1", true, "3.9"), kraft("2", false, "3.9"));
        partitions(partition("shared", 0, 1, List.of(1, 2, 3), List.of(1, 2)));

        TopologyGraphView graph = read(NAMES);

        TopologyNode third = node(graph, "kafka:broker:3");
        assertThat(third.mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(third.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(third.state()).isEqualTo("Not reached");
        assertThat(third.reason()).isEqualTo(KafkaTopologyGraph.UNLISTED);
        assertThat(measure(third, TopologyMeasureKey.REPLICAS).value()).isEqualTo(1.0);
        assertThat(measure(third, TopologyMeasureKey.OUT_OF_SYNC).value()).isEqualTo(1.0);
        assertThat(graph.edges())
                .filteredOn(edge -> edge.from().endsWith(":3") || edge.to().endsWith(":3"))
                .hasSize(2)
                .allMatch(edge -> edge.tone() == TopologyTone.WARN
                        && edge.words().equals("1 shared partition, 1 with a copy out of sync"));
        assertThat(graph.strip().total()).isEqualTo(3);
        assertThat(graph.strip().answered()).isEqualTo(2);
        assertThat(graph.notes()).anyMatch(note -> note.contains("broker(s) 3"));
        assertThat(item(graph, "underReplicated").value()).isEqualTo(1.0);
        assertThat(graph.attention()).extracting(TopologyAttention::id).contains("broker:3");
    }

    @Test
    void aVoterBehindTheLeaderIsNamedWithItsLagAndTheQuorumIsNeverAllCaughtUp() {
        describe(kraft("1", true), kraft("2", false), behind(kraft("3", false), 4089L));

        TopologyGroup quorum = read(NAMES).groups().getLast();

        assertThat(quorum.words()).isEqualTo("2 of 3 voters caught up, leader 1 (voter 3 behind by 4089 records)");
        assertThat(quorum.tone()).isEqualTo(TopologyTone.WARN);
        assertThat(quorum.quorum().majority()).isTrue();
    }

    @Test
    void withoutAMajorityOfCaughtUpVotersTheQuorumIsDangerInWords() {
        NodeDescription second = serving(kraft("2", false), false, "fenced");
        NodeDescription third = serving(kraft("3", false), false, "fenced");
        describe(kraft("1", true), second, third);

        TopologyGroup quorum = read(NAMES).groups().getLast();

        assertThat(quorum.tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(quorum.quorum().majority()).isFalse();
        assertThat(quorum.words())
                .isEqualTo("Fewer than a majority of the voters are caught up: 1 of 3 voters caught up"
                        + " (voter 2 not serving; voter 3 not serving)");
    }

    @Test
    void everyKraftVoterCarriesTheQuorumGroupAndItsLag() {
        describe(kraft("1", true), kraft("2", false), controller("100"));

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.nodes()).allSatisfy(node -> {
            assertThat(node.groupIds()).contains("quorum:controllers");
            assertThat(node.measures()).anyMatch(m -> m.key() == TopologyMeasureKey.VOTER_LAG);
        });
        assertThat(graph.groups().getLast().kind()).isEqualTo(TopologyGroupKind.QUORUM);
        assertThat(graph.groups().getLast().quorum().leader()).isEqualTo("1");
    }

    @Test
    void aPartitionWithoutALeaderMakesItsEdgesAndBoxesDanger() {
        describe(kraft("1", true), kraft("2", false));
        partitions(partition("orders", 0, null, List.of(1, 2), List.of()));

        TopologyGraphView graph = read(NAMES);

        assertThat(item(graph, "offline").value()).isEqualTo(1.0);
        assertThat(item(graph, "offline").tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.edges()).singleElement().satisfies(edge -> {
            assertThat(edge.tone()).isEqualTo(TopologyTone.DANGER);
            assertThat(edge.broken()).isTrue();
            assertThat(edge.words()).contains("without a leader");
        });
        assertThat(node(graph, "kafka:broker+controller:1").tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.attention())
                .filteredOn(row -> row.id().equals("topic:orders"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.tone()).isEqualTo(TopologyTone.DANGER);
                    assertThat(row.words()).isEqualTo("1 partition without a leader");
                    assertThat(row.path()).isEqualTo("kafka/topics/orders");
                });
    }

    @Test
    void racksAreGroupsAndABrokerWithoutOneIsSaidSo() {
        describe(rack(kraft("1", true), "r1"), rack(kraft("2", false), "r2"), kraft("3", false));

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.groups())
                .filteredOn(g -> g.kind() == TopologyGroupKind.RACK)
                .extracting(TopologyGroup::id, TopologyGroup::label)
                .containsExactly(
                        tuple("rack:r1", "Rack r1"),
                        tuple("rack:r2", "Rack r2"),
                        tuple("rack:unassigned", "No rack reported"));
        assertThat(node(graph, "kafka:broker+controller:1").groupIds())
                .containsExactly("rack:r1", "quorum:controllers");
        assertThat(node(graph, "kafka:broker+controller:3").groupIds().getFirst())
                .isEqualTo("rack:unassigned");
    }

    @Test
    void aZooKeeperClusterDoesNotCountItsQuorumHealthy() {
        describe(broker("1", "zookeeper", false, false));

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.notes()).contains(KafkaTopologyGraph.ZOOKEEPER_QUORUM);
        TopologyGroup quorum = graph.groups().getLast();
        assertThat(quorum.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(quorum.words()).isEqualTo(KafkaTopologyGraph.ZOOKEEPER_QUORUM);
        assertThat(quorum.quorum().majority()).isNull();
        assertThat(quorum.quorum().reason()).isEqualTo(KafkaTopologyGraph.ZOOKEEPER_QUORUM);
        assertThat(graph.strip().tone()).isNotEqualTo(TopologyTone.OK);
        assertThat(node(graph, "kafka:broker:1").kind()).isEqualTo(TopologyNodeKind.BROKER);
    }

    @Test
    void anUnreadModeIsNeverHealthy() {
        describe(broker("1", "mystery", true, true));

        TopologyGroup quorum = read(NAMES).groups().getLast();

        assertThat(quorum.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(quorum.quorum().reason()).isEqualTo(KafkaTopologyGraph.UNKNOWN_QUORUM);
        assertThat(quorum.quorum().majority()).isNull();
    }

    @Test
    void aControllerOnlyNodeIsAControllerWithItsLagAndNoEdge() {
        describe(kraft("1", true), controller("100"));
        partitions(partition("orders", 0, 1, List.of(1), List.of(1)));

        TopologyGraphView graph = read(NAMES);

        TopologyNode controller = node(graph, "kafka:controller:100");
        assertThat(controller.kind()).isEqualTo(TopologyNodeKind.CONTROLLER);
        assertThat(controller.groupIds()).containsExactly("quorum:controllers");
        assertThat(controller.mark()).isEqualTo(TopologyMark.BEHIND);
        assertThat(controller.tone()).isEqualTo(TopologyTone.WARN);
        // A stable word: the lag is in the measure, so the signature does not move with it.
        assertThat(controller.state()).isEqualTo("Behind the quorum leader");
        assertThat(controller.measures()).singleElement().satisfies(m -> {
            assertThat(m.key()).isEqualTo(TopologyMeasureKey.VOTER_LAG);
            assertThat(m.value()).isEqualTo(4.0);
        });
        assertThat(graph.edges()).isEmpty();
        assertThat(graph.strip().total()).isEqualTo(2);
        assertThat(graph.strip().answered()).isEqualTo(2);
        // Two voters, one caught up and no majority of them: the quorum says so.
        assertThat(graph.groups().getLast().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.groups().getLast().quorum().majority()).isFalse();
    }

    @Test
    void aReadThatReachesTheTopicCapIsAFloorNotATotal() {
        describe(kraft("1", true));
        List<Resource> pages = new ArrayList<>();
        for (int i = 0; i < KafkaTopologyGraph.TOPIC_CAP; i++) {
            pages.add(partition("topic-" + i, 0, 1, List.of(1), List.of(1)));
        }
        partitions(pages);

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo(KafkaTopologyGraph.TOPIC_CAP_REASON);
        // The reason is stated once: the notes do not repeat it.
        assertThat(graph.notes()).doesNotContain(KafkaTopologyGraph.TOPIC_CAP_REASON);
        assertThat(item(graph, "topics").atLeast()).isTrue();
        assertThat(item(graph, "topics").value()).isEqualTo((double) KafkaTopologyGraph.TOPIC_CAP);
        assertThat(item(graph, "partitions").atLeast()).isTrue();
        assertThat(item(graph, "offline").atLeast()).isTrue();
    }

    @Test
    void topicNamesNeedDestinationReadAndTheCountsStay() {
        describe(kraft("1", false));
        partitions(partition("orders", 0, 2, List.of(1, 2), List.of(1, 2)));

        TopologyGraphView withheld = read(NO_NAMES);

        assertThat(item(withheld, "preferredLeaderMismatches").value()).isEqualTo(1.0);
        assertThat(withheld.attention()).noneMatch(row -> row.id().startsWith("topic:"));
        assertThat(withheld.withheld()).singleElement().satisfies(w -> {
            assertThat(w.permission()).isEqualTo("destination:read");
            assertThat(w.words()).isEqualTo(KafkaTopologyGraph.TOPICS_WITHHELD);
        });
        assertThat(item(withheld, "topicNamesOmitted").value()).isEqualTo(1.0);

        TopologyGraphView shown = read(NAMES);

        assertThat(shown.attention()).extracting(TopologyAttention::subject).contains("orders");
        assertThat(shown.withheld()).isEmpty();
        assertThat(shown.strip().items()).noneMatch(i -> i.key().equals("topicNamesOmitted"));
    }

    @Test
    void aHealthyClusterWithoutDestinationReadWithholdsNothing() {
        describe(kraft("1", false));
        partitions(partition("orders", 0, 1, List.of(1), List.of(1)));

        TopologyGraphView graph = read(NO_NAMES);

        assertThat(graph.withheld()).isEmpty();
        assertThat(graph.attention()).noneMatch(row -> row.id().startsWith("topic:"));
        assertThat(graph.strip().items()).noneMatch(i -> i.key().equals("topicNamesOmitted"));
    }

    @Test
    void topicNamesPastTheCapSayHowManyWereLeftOut() {
        describe(kraft("1", false));
        List<Resource> sick = new ArrayList<>();
        for (int i = 0; i < KafkaTopologyGraph.TOP + 5; i++) {
            sick.add(partition("t" + i, 0, 2, List.of(1, 2), List.of(1, 2)));
        }
        partitions(sick);

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.attention())
                .filteredOn(row -> row.id().startsWith("topic:"))
                .hasSize(KafkaTopologyGraph.TOP);
        assertThat(item(graph, "topicNamesOmitted").value()).isEqualTo(5.0);
        assertThat(graph.withheld()).isEmpty();
    }

    @Test
    void aPlacementThatCannotBeReadIsUnknownNotZero() {
        describe(kraft("1", true));
        when(resources.read(any(ResourceQuery.class))).thenThrow(new IllegalStateException("Read timed out"));

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).contains(KafkaTopologyGraph.PLACEMENT_UNREAD);
        for (String key : List.of("offline", "underReplicated", "preferredLeaderMismatches", "topics", "partitions")) {
            TopologyStripItem item = item(graph, key);
            assertThat(item.value()).as(key).isNull();
            assertThat(item.tone()).as(key).isEqualTo(TopologyTone.UNKNOWN);
            assertThat(item.reason()).as(key).contains(KafkaTopologyGraph.PLACEMENT_UNREAD);
        }
        // An incomplete read is never better than a warning, and the figures stay unknown, never zero.
        assertThat(graph.strip().tone()).isEqualTo(TopologyTone.WARN);
        assertThat(graph.nodes()).singleElement().satisfies(broker -> {
            assertThat(measure(broker, TopologyMeasureKey.LEADERS).value()).isNull();
            assertThat(measure(broker, TopologyMeasureKey.LEADERS).reason())
                    .contains(KafkaTopologyGraph.PLACEMENT_UNREAD);
            assertThat(measure(broker, TopologyMeasureKey.REPLICAS).value()).isNull();
            assertThat(measure(broker, TopologyMeasureKey.OUT_OF_SYNC).value()).isNull();
        });
    }

    @Test
    void aKraftClusterBefore4DoesNotReadAMissingBrokerAsHealthy() {
        describe(kraft("1", true, "4.0"));
        assertThat(read(NAMES).notes()).doesNotContain(KafkaTopologyGraph.FENCE_GAP);

        describe(kraft("1", true, "3.9"));
        TopologyGraphView graph = read(NAMES);

        assertThat(graph.notes()).contains(KafkaTopologyGraph.FENCE_GAP);
        assertThat(graph.groups().getLast().quorum().majority()).isTrue();
        verify(connection, never()).access();
    }

    @Test
    void aControllerWithoutAVersionDoesNotHideTheBrokerRelease() {
        describe(controller("100"), kraft("1", true, "3.9"));

        assertThat(read(NAMES).notes()).contains(KafkaTopologyGraph.FENCE_GAP);
    }

    @Test
    void aClusterThatReportsNoVersionDoesNotGuessTheFenceGap() {
        describe(controller("100"), kraft("1", true));

        assertThat(read(NAMES).notes()).doesNotContain(KafkaTopologyGraph.FENCE_GAP);
    }

    private static BrokerException failed(String id) {
        return new BrokerException(
                Status.UNAVAILABLE,
                ErrorInfo.of("UNAVAILABLE"),
                Dispatch.NOT_SENT,
                NodeId.of(id),
                "connect to amqp://user:pass@host:9092 failed");
    }

    @Test
    void aNodeThatDidNotAnswerAndIsNotListedIsNotClaimedToBeABroker() {
        when(nodes.describe(Scope.whole()))
                .thenReturn(new Partial<>(List.of(), Map.of(), Map.of(NodeId.of("broker-a"), failed("broker-a"))));

        TopologyGraphView graph = read(NAMES);

        TopologyNode unknown = graph.nodes().getFirst();
        assertThat(unknown.id()).isEqualTo("kafka:controller:broker-a");
        assertThat(unknown.role()).isEqualTo("Node (role not read)");
        assertThat(unknown.state()).isEqualTo("Not reached");
        assertThat(unknown.mark()).isEqualTo(TopologyMark.DOWN);
        // Nobody said it is down: unknown, never ok and not asserted as danger.
        assertThat(unknown.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(unknown.links()).isEmpty();
        assertThat(unknown.reason()).isEqualTo("the broker could not be reached");
        // The driver's own text can carry an address: it is never sent.
        assertThat(graph.toString()).doesNotContain("user:pass").doesNotContain("amqp://");
        assertThat(graph.strip().total()).isEqualTo(1);
        assertThat(graph.strip().answered()).isZero();
        assertThat(graph.complete()).isFalse();
    }

    @Test
    void aNodeThatDidNotAnswerAndHoldsReplicasIsABrokerWithItsBrokerConfiguration() {
        when(nodes.describe(Scope.whole()))
                .thenReturn(new Partial<>(
                        List.of(kraft("1", true), kraft("2", false)), Map.of(), Map.of(NodeId.of("3"), failed("3"))));
        partitions(partition("orders", 0, 1, List.of(1, 2, 3), List.of(1, 2)));

        TopologyGraphView graph = read(NAMES);

        TopologyNode third = node(graph, "kafka:broker:3");
        assertThat(third.kind()).isEqualTo(TopologyNodeKind.BROKER);
        assertThat(third.links())
                .singleElement()
                .satisfies(link -> assertThat(link.path()).isEqualTo("kafka/brokers/3/config"));
        assertThat(graph.nodes()).noneMatch(n -> n.id().equals("kafka:controller:3"));
        assertThat(measure(third, TopologyMeasureKey.REPLICAS).value()).isEqualTo(1.0);
    }

    @Test
    void aControllerOnlyNodeThatDidNotAnswerIsNotReachedNotBehind() {
        when(nodes.describe(Scope.whole()))
                .thenReturn(new Partial<>(
                        List.of(kraft("1", true), controller("100")),
                        Map.of(),
                        Map.of(NodeId.of("100"), failed("100"))));
        partitions(partition("orders", 0, 1, List.of(1), List.of(1)));

        TopologyGraphView graph = read(NAMES);

        TopologyNode controller = node(graph, "kafka:controller:100");
        assertThat(controller.mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(controller.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(controller.state()).isEqualTo("Not reached");
        assertThat(controller.reason()).isEqualTo("the broker could not be reached");
        assertThat(graph.strip().total()).isEqualTo(2);
        assertThat(graph.strip().answered()).isEqualTo(1);
        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo("1 of 2 nodes did not answer.");
        assertThat(graph.attention())
                .filteredOn(row -> row.id().equals("controller:100"))
                .singleElement()
                .satisfies(row -> assertThat(row.tone()).isEqualTo(TopologyTone.WARN));
    }

    @Test
    void aVoterThatAnsweredButIsFencedIsNamedNotServingNotNotReached() {
        describe(kraft("1", true), kraft("2", false), serving(kraft("3", false), false, "fenced"));

        assertThat(read(NAMES).groups().getLast().words())
                .contains("voter 3 not serving")
                .doesNotContain("not reached");
    }

    @Test
    void everyNodeSaysOnceThatKafkaReportsNoMemoryDiskOrDescriptors() {
        describe(kraft("1", true), controller("100"));

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.nodes())
                .allSatisfy(node -> assertThat(node.facts())
                        .filteredOn(f -> f.key().equals("resources"))
                        .singleElement()
                        .satisfies(f -> {
                            assertThat(f.label()).isEqualTo("Memory, disk, file descriptors");
                            assertThat(f.value()).isEqualTo("Not reported");
                            assertThat(f.hint()).isEqualTo("Kafka's administration API does not report them");
                        }));
        assertThat(graph.columns()).anyMatch(c -> c.key().equals("resources"));
    }

    @Test
    void everyBrokerSaysKafkaReportsOneVersionForTheClusterAndNoNoteClaimsEitherWay() {
        describe(kraft("1", true, "4.0.0"), kraft("2", false, "4.0.0"));

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.nodes())
                .filteredOn(n -> n.kind() != TopologyNodeKind.CONTROLLER)
                .isNotEmpty()
                .allSatisfy(node -> assertThat(node.facts())
                        .filteredOn(f -> f.key().equals("version"))
                        .singleElement()
                        .satisfies(f -> {
                            assertThat(f.label()).isEqualTo("Version");
                            assertThat(f.kind()).isEqualTo(TopologyFactKind.STATUS);
                            assertThat(f.value()).isNull();
                            assertThat(f.hint()).isEqualTo("Kafka reports one version for the cluster, not per broker");
                        }));
        assertThat(graph.columns())
                .filteredOn(c -> c.key().equals("version"))
                .singleElement()
                .satisfies(c -> assertThat(c.priority()).isEqualTo(TopologyPriority.NORMAL));
        assertThat(graph.notes()).noneMatch(note -> note.contains("ersion"));
    }

    @Test
    void aMissingRackHasNoHintAndNoSortKey() {
        describe(kraft("1", true));

        TopologyFact rack = node(read(NAMES), "kafka:broker+controller:1").facts().stream()
                .filter(f -> f.key().equals("rack"))
                .findFirst()
                .orElseThrow();

        assertThat(rack.value()).isNull();
        assertThat(rack.hint()).isNull();
        assertThat(rack.sort()).isNull();
    }

    @Test
    void theSignatureIgnoresLagAndCountsAndMovesOnARealChange() {
        describe(kraft("1", true), behind(kraft("2", false), 4L));
        partitions(partition("orders", 0, 1, List.of(1, 2), List.of(1)));
        String before = read(NAMES).signature();

        // Another lag, and more copies out of sync: figures only, the same tones and states.
        describe(kraft("1", true), behind(kraft("2", false), 9000L));
        partitions(
                partition("orders", 0, 1, List.of(1, 2), List.of(1)),
                partition("orders", 1, 1, List.of(1, 2), List.of(1)));
        assertThat(read(NAMES).signature()).isEqualTo(before);

        // A broker that stops is a real change; so is a node that appears.
        describe(kraft("1", true), serving(behind(kraft("2", false), 9000L), false, "fenced"));
        String stopped = read(NAMES).signature();
        assertThat(stopped).isNotEqualTo(before);
        describe(kraft("1", true), behind(kraft("2", false), 4L), kraft("3", false));
        assertThat(read(NAMES).signature()).isNotEqualTo(before).isNotEqualTo(stopped);
    }

    @Test
    void moreThanTwoHundredPairsAreCappedKeepingTheMostTroubledAndSayHowManyWereLeftOut() {
        // 30 brokers, each pair of them sharing one partition: 435 pairs. Broker 29 and 30 share a copy that is out of
        // sync.
        List<NodeDescription> described = new ArrayList<>();
        for (int id = 1; id <= 30; id++) {
            described.add(kraft(Integer.toString(id), id == 1));
        }
        when(nodes.describe(Scope.whole())).thenReturn(Partial.complete(described, List.of()));
        List<Resource> partitions = new ArrayList<>();
        int number = 0;
        for (int a = 1; a <= 30; a++) {
            for (int b = a + 1; b <= 30; b++) {
                boolean sick = a == 29 && b == 30;
                partitions.add(partition("t", number++, a, List.of(a, b), sick ? List.of(a) : List.of(a, b)));
            }
        }
        partitions(partitions);

        TopologyGraphView graph = read(NAMES);

        assertThat(graph.edges()).hasSize(KafkaTopologyGraph.EDGE_CAP);
        assertThat(graph.omittedEdges()).isEqualTo(435 - KafkaTopologyGraph.EDGE_CAP);
        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo(KafkaTopologyGraph.EDGES_CAPPED);
        assertThat(graph.notes()).doesNotContain(KafkaTopologyGraph.EDGES_CAPPED);
        assertThat(graph.edges()).anyMatch(edge -> edge.tone() == TopologyTone.WARN);
    }

    @Test
    void theSignatureMovesWithAStateAndStaysForTheSameCluster() {
        describe(kraft("1", true), kraft("2", false));
        partitions(partition("orders", 0, 1, List.of(1, 2), List.of(1, 2)));
        String before = read(NAMES).signature();
        assertThat(read(NAMES).signature()).isEqualTo(before);

        partitions(partition("orders", 0, 1, List.of(1, 2), List.of(1)));

        assertThat(read(NAMES).signature()).isNotEqualTo(before);
    }

    private TopologyGraphView read(Viewer viewer) {
        return source.graph(CLUSTER, viewer);
    }

    private static TopologyNode node(TopologyGraphView graph, String id) {
        return graph.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
    }

    private static TopologyStripItem item(TopologyGraphView graph, String key) {
        return graph.strip().items().stream()
                .filter(i -> i.key().equals(key))
                .findFirst()
                .orElseThrow();
    }

    private static TopologyMeasure measure(TopologyNode node, TopologyMeasureKey key) {
        return node.measures().stream().filter(m -> m.key() == key).findFirst().orElseThrow();
    }

    private static NodeDescription behind(NodeDescription node, long lag) {
        Attributes merged = node.attributes()
                .merge(Attributes.builder().putRaw("kafka.quorum_lag", lag).build());
        List<Condition> conditions = new ArrayList<>(node.conditions());
        conditions.add(
                new Condition(ConditionTypes.OUT_OF_SYNC, ConditionStatus.TRUE, "BEHIND", "behind", Optional.empty()));
        return new NodeDescription(
                node.node(),
                node.nativeId(),
                node.membership(),
                node.functions(),
                node.endpoints(),
                node.version(),
                conditions,
                merged,
                node.serverTime());
    }

    private static NodeDescription rack(NodeDescription node, String rack) {
        Attributes merged = node.attributes()
                .merge(Attributes.builder().putRaw("kafka.rack", rack).build());
        return new NodeDescription(
                node.node(),
                node.nativeId(),
                node.membership(),
                node.functions(),
                node.endpoints(),
                node.version(),
                node.conditions(),
                merged,
                node.serverTime());
    }

    private void describe(NodeDescription... described) {
        when(nodes.describe(Scope.whole())).thenReturn(Partial.complete(List.of(described), List.of()));
    }

    private void partitions(Resource... items) {
        partitions(List.of(items));
    }

    private void partitions(List<Resource> items) {
        when(resources.read(any(ResourceQuery.class)))
                .thenReturn(Partial.complete(new ResourcePage(items, Optional.empty()), List.of()));
    }

    private static NodeDescription kraft(String id, boolean leader) {
        return kraft(id, leader, null);
    }

    private static NodeDescription kraft(String id, boolean leader, String version) {
        return broker(id, "kraft", true, leader, version);
    }

    private static NodeDescription broker(String id, String mode, boolean voter, boolean leader) {
        return broker(id, mode, voter, leader, null);
    }

    private static NodeDescription broker(String id, String mode, boolean voter, boolean leader, String version) {
        Attributes.Builder attributes = Attributes.builder().putRaw("kafka.cluster_mode", mode);
        if (version != null) {
            attributes.putRaw("kafka.cluster_version", version);
        }
        if (voter) {
            attributes.putRaw("kafka.quorum_voter", true).putRaw("kafka.quorum_lag", 0L);
        }
        if (leader) {
            attributes.putRaw("kafka.quorum_leader", true);
        }
        return node(id, Set.of(NodeFunction.BROKER), attributes.build(), List.of());
    }

    private static NodeDescription controller(String id) {
        Attributes attributes = Attributes.builder()
                .putRaw("kafka.cluster_mode", "kraft")
                .putRaw("kafka.quorum_voter", true)
                .putRaw("kafka.quorum_lag", 4L)
                .build();
        return node(
                id,
                Set.of(NodeFunction.CONTROLLER),
                attributes,
                List.of(new Condition(
                        ConditionTypes.OUT_OF_SYNC, ConditionStatus.TRUE, "BEHIND", "behind", Optional.empty())));
    }

    private static NodeDescription serving(NodeDescription node, boolean serving, String reason) {
        List<Condition> conditions = new ArrayList<>(node.conditions());
        conditions.add(new Condition(
                ConditionTypes.SERVING,
                serving ? ConditionStatus.TRUE : ConditionStatus.FALSE,
                serving ? "" : "FENCED",
                serving ? "" : reason,
                Optional.empty()));
        return new NodeDescription(
                node.node(),
                node.nativeId(),
                node.membership(),
                node.functions(),
                node.endpoints(),
                node.version(),
                conditions,
                node.attributes(),
                node.serverTime());
    }

    private static NodeDescription node(
            String id, Set<NodeFunction> functions, Attributes attributes, List<Condition> conditions) {
        return new NodeDescription(
                NodeId.of(id),
                id,
                new Membership(Optional.empty(), Designation.NONE, Serving.ACTIVE, Optional.empty()),
                functions,
                List.of(Endpoint.of(Plane.DATA, KafkaOptions.PROTOCOL, "k" + id + ":9092")),
                Optional.empty(),
                conditions,
                attributes,
                Optional.empty());
    }

    private static Resource partition(
            String topic, int number, Integer leader, List<Integer> replicas, List<Integer> inSync) {
        Attributes.Builder attributes =
                Attributes.builder().putRaw(KafkaKinds.REPLICAS, replicas).putRaw(KafkaKinds.IN_SYNC_REPLICAS, inSync);
        if (leader != null) {
            attributes.putRaw(KafkaKinds.LEADER, leader.longValue());
        }
        return new Resource(
                ResourceId.of("kafka.partition", topic, Integer.toString(number)),
                attributes.build(),
                List.of(),
                List.of(),
                Instant.EPOCH);
    }
}
