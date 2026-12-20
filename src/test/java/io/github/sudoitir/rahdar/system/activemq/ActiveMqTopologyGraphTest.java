package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Nodes;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource.Viewer;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyGroupKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasure;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasureKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.system.activemq.ActiveMqTopologyGraph.Seen;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** The pair is one group; each node shows what it reported, and a split or a silent pair is drawn as one. */
class ActiveMqTopologyGraphTest {

    private static final Instant AT = Instant.parse("2026-12-16T12:00:00Z");

    private static Seen node(String name, Serving serving) {
        Attributes attributes = Attributes.builder()
                .put(MetricKeys.NODE_STORE_USED, MetricValue.estimate(400.0))
                .put(MetricKeys.NODE_STORE_LIMIT, MetricValue.exact(1000))
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.estimate(50.0))
                .put(MetricKeys.NODE_MEMORY_LIMIT, MetricValue.exact(100))
                .build();
        NodeDescription description = new NodeDescription(
                NodeId.of(name),
                "broker",
                new Membership(Optional.of("shared-store"), Designation.NONE, serving, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(),
                Optional.of("6.4.0"),
                List.of(),
                attributes,
                Optional.empty());
        return new Seen(
                name, UUID.nameUUIDFromBytes(name.getBytes()), "tcp://" + name + ":61616", description, null, STORE);
    }

    private static final String STORE = "store@tcp://a:61616,tcp://b:61616";

    /** A broker of a network: its own store, and the broker name it answers to. */
    private static Seen broker(String name, Serving serving) {
        Seen shared = node(name, serving);
        NodeDescription d = shared.description();
        NodeDescription named = new NodeDescription(
                d.node(),
                name,
                d.membership(),
                d.functions(),
                d.endpoints(),
                d.version(),
                d.conditions(),
                d.attributes(),
                d.serverTime());
        return new Seen(name, shared.id(), shared.address(), named, null, null);
    }

    private static Seen silent(String name) {
        return new Seen(
                name,
                UUID.nameUUIDFromBytes(name.getBytes()),
                "tcp://" + name + ":61616",
                null,
                "the broker could not be reached",
                STORE);
    }

    private static TopologyNode named(TopologyGraphView view, String name) {
        return view.nodes().stream()
                .filter(n -> n.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aHealthyPairIsOneGroupWithOneServingAndOneStandby() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(
                List.of(node("a", Serving.ACTIVE), node("b", Serving.STANDBY)), List.of(), AT);

        assertThat(view.system()).isEqualTo("activemq");
        assertThat(view.groups()).singleElement().satisfies(group -> {
            assertThat(group.kind()).isEqualTo(TopologyGroupKind.PAIR);
            assertThat(group.tone()).isEqualTo(TopologyTone.OK);
        });
        assertThat(named(view, "a").mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(named(view, "a").state()).isEqualTo("Serving");
        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.STANDBY);
        assertThat(view.complete()).isTrue();
        assertThat(view.attention()).isEmpty();
        assertThat(view.edges()).isEmpty();
    }

    @Test
    void theServingNodeShowsItsStoreAndMemoryLoad() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(
                List.of(node("a", Serving.ACTIVE), node("b", Serving.STANDBY)), List.of(), AT);

        List<TopologyMeasure> serving = named(view, "a").measures();
        TopologyMeasure store = serving.stream()
                .filter(m -> m.key() == TopologyMeasureKey.DISK)
                .findFirst()
                .orElseThrow();
        assertThat(store.label()).isEqualTo("Store used");
        assertThat(store.value()).isEqualTo(400.0);
        assertThat(store.limit()).isEqualTo(1000.0);
        TopologyMeasure memory = serving.stream()
                .filter(m -> m.key() == TopologyMeasureKey.MEMORY)
                .findFirst()
                .orElseThrow();
        assertThat(memory.value()).isEqualTo(50.0);
        assertThat(memory.limit()).isEqualTo(100.0);
        // A standby serves no client: its figures say nothing about the pair.
        assertThat(named(view, "b").measures().stream()
                        .filter(m -> m.key() == TopologyMeasureKey.DISK)
                        .findFirst()
                        .orElseThrow()
                        .value())
                .isNull();
    }

    @Test
    void twoServingNodesAreADangerousSplitPair() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(
                List.of(node("a", Serving.ACTIVE), node("b", Serving.ACTIVE)), List.of(), AT);

        assertThat(view.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(view.groups().getFirst().words()).isEqualTo("Two nodes serve one store");
        assertThat(named(view, "a").mark()).isEqualTo(TopologyMark.SPLIT);
        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.SPLIT);
        assertThat(view.strip().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(view.attention()).extracting(a -> a.id()).contains("store:a");
    }

    @Test
    void aStandbyThatIsDownIsAWarningAndTheViewIsIncomplete() {
        TopologyGraphView view =
                ActiveMqTopologyGraph.build(List.of(node("a", Serving.ACTIVE), silent("b")), List.of(), AT);

        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(named(view, "b").tone()).isEqualTo(TopologyTone.WARN);
        assertThat(view.complete()).isFalse();
        assertThat(view.incompleteReason()).isEqualTo("1 of 2 nodes did not answer.");
        assertThat(view.strip().answered()).isEqualTo(1);
        assertThat(view.strip().total()).isEqualTo(2);
    }

    @Test
    void aPairWhereNothingServesIsDanger() {
        TopologyGraphView view =
                ActiveMqTopologyGraph.build(List.of(node("a", Serving.STANDBY), silent("b")), List.of(), AT);

        assertThat(view.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(named(view, "b").tone()).isEqualTo(TopologyTone.DANGER);
    }

    @Test
    void aSingleBrokerIsNotCalledAPair() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(List.of(node("a", Serving.ACTIVE)), List.of(), AT);

        assertThat(view.groups().getFirst().label()).isEqualTo("Broker");
    }

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

    private final BrokerGateway gateway = Mockito.mock(BrokerGateway.class);
    private final ClusterDirectory clusters = Mockito.mock(ClusterDirectory.class);
    private final ClusterConnection connection = Mockito.mock(ClusterConnection.class);
    private final Nodes nodes = Mockito.mock(Nodes.class);
    private final Resources resources = Mockito.mock(Resources.class);
    private final ActiveMqTopologyGraph graph = new ActiveMqTopologyGraph(gateway, clusters);

    private ClusterNode stored(String name, List<Endpoint> endpoints) {
        ClusterNode node = Mockito.mock(ClusterNode.class);
        Mockito.when(node.getName()).thenReturn(name);
        Mockito.when(node.getId()).thenReturn(UUID.nameUUIDFromBytes(name.getBytes()));
        Mockito.when(node.getEndpoints()).thenReturn(endpoints);
        return node;
    }

    private static Scope scopeOf(String name) {
        return Scope.node(BrokerGateway.idOf(UUID.nameUUIDFromBytes(name.getBytes())));
    }

    private void wire(ClusterNode... declared) {
        Mockito.when(gateway.cluster(CLUSTER)).thenReturn(connection);
        Mockito.when(connection.nodes()).thenReturn(nodes);
        Mockito.when(connection.resources()).thenReturn(resources);
        Mockito.when(resources.read(Mockito.any(ResourceQuery.class)))
                .thenReturn(Partial.complete(new ResourcePage(List.of(), Optional.empty()), List.of()));
        Mockito.when(clusters.nodes(CLUSTER)).thenReturn(List.of(declared));
    }

    @Test
    void theGraphReadsEveryDeclaredNodeInNameOrderAndDrawsWhatEachAnswered() {
        List<Endpoint> endpoints = List.of(
                new Endpoint(Plane.MANAGEMENT, "jolokia", "http://a:8161"),
                new Endpoint(Plane.DATA, ActiveMqOptions.OPENWIRE, "tcp://a:61616"));
        ClusterNode b = stored("b", List.of());
        ClusterNode a = stored("a", endpoints);
        wire(b, a);
        Seen seenA = node("a", Serving.ACTIVE);
        Mockito.when(nodes.describe(scopeOf("a")))
                .thenReturn(Partial.complete(
                        List.of(seenA.description()),
                        List.of(BrokerGateway.idOf(UUID.nameUUIDFromBytes("a".getBytes())))));
        Mockito.when(nodes.describe(scopeOf("b")))
                .thenThrow(new BrokerException(
                        Status.UNAVAILABLE,
                        ErrorInfo.of("UNAVAILABLE"),
                        Dispatch.NOT_SENT,
                        null,
                        "connect to tcp://user:secret@b failed"));

        TopologyGraphView view = graph.graph(CLUSTER, new Viewer(false));

        assertThat(graph.system()).isEqualTo(ActiveMqModule.SYSTEM);
        assertThat(view.nodes()).extracting(TopologyNode::name).containsExactly("a", "b");
        assertThat(named(view, "a").mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(named(view, "a").facts())
                .anySatisfy(fact -> assertThat(fact.value()).isEqualTo("tcp://a:61616"));
        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(named(view, "b").reason()).isEqualTo("the broker could not be reached");
        assertThat(view.complete()).isFalse();
    }

    @Test
    void aBrokerThatDescribesNothingIsNotReachedAndHasNoOpenWireAddress() {
        ClusterNode a = stored("a", List.of());
        wire(a);
        Mockito.when(nodes.describe(scopeOf("a"))).thenReturn(Partial.complete(List.of(), List.of()));

        TopologyGraphView view = graph.graph(CLUSTER, new Viewer(false));

        TopologyNode only = named(view, "a");
        assertThat(only.mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(only.reason()).isEqualTo("the broker did not describe itself");
        assertThat(only.facts()).anySatisfy(fact -> {
            assertThat(fact.key()).isEqualTo("address");
            assertThat(fact.value()).isNull();
            assertThat(fact.sort()).isEqualTo("");
        });
        assertThat(view.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
    }

    @Test
    void aReadThatFailsForAnyOtherReasonFailsTheGraph() {
        ClusterNode a = stored("a", List.of());
        wire(a);
        IllegalArgumentException cause = new IllegalArgumentException("bad scope");
        Mockito.when(nodes.describe(scopeOf("a"))).thenThrow(cause);

        assertThatThrownBy(() -> graph.graph(CLUSTER, new Viewer(false)))
                .isInstanceOf(IllegalStateException.class)
                .hasCause(cause);
    }

    @Test
    void aNodeWhoseServingStateIsUnknownIsDrawnAsUnknownNotAsServing() {
        Seen unknown = node("a", Serving.UNKNOWN);

        TopologyGraphView view = ActiveMqTopologyGraph.build(List.of(unknown), List.of(), AT);

        TopologyNode only = named(view, "a");
        assertThat(only.state()).isEqualTo("State unknown");
        assertThat(only.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(only.mark()).isEqualTo(TopologyMark.STANDBY);
        assertThat(view.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(view.groups().getFirst().words()).isEqualTo("No node serves");
    }

    @Test
    void aStoreThePairReportsNoFiguresForIsDrawnWithItsReason() {
        List<TopologyMeasure> measures = ActiveMqTopologyGraph.measures(Attributes.empty());

        TopologyMeasure store = measures.stream()
                .filter(m -> m.key() == TopologyMeasureKey.DISK)
                .findFirst()
                .orElseThrow();
        assertThat(store.label()).isEqualTo("Store used");
        assertThat(store.value()).isNull();
        assertThat(store.limit()).isNull();
    }

    @Test
    void aNetworkOfTwoBrokersIsOneGroupEachJoinedByTheirBridge() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(
                List.of(broker("a", Serving.ACTIVE), broker("b", Serving.ACTIVE)),
                List.of(new ActiveMqTopologyGraph.Bridge("a", "b", "nc", true)),
                AT);

        assertThat(view.groups()).extracting(g -> g.id()).containsExactly("store:a", "store:b");
        assertThat(view.groups()).allSatisfy(g -> {
            assertThat(g.label()).isEqualTo("Broker");
            assertThat(g.tone()).isEqualTo(TopologyTone.OK);
        });
        assertThat(named(view, "a").mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(view.edges()).singleElement().satisfies(edge -> {
            assertThat(edge.kind()).isEqualTo(TopologyGraphView.TopologyEdgeKind.NETWORK);
            assertThat(edge.from()).isEqualTo("activemq:node:a");
            assertThat(edge.to()).isEqualTo("activemq:node:b");
            assertThat(edge.directed()).isFalse();
            assertThat(edge.words()).isEqualTo("Network connector nc, duplex");
        });
        assertThat(view.strip().items()).anySatisfy(item -> {
            assertThat(item.label()).isEqualTo("Network links");
            assertThat(item.value()).isEqualTo(1.0);
        });
        assertThat(view.strip().tone()).isEqualTo(TopologyTone.OK);
    }

    @Test
    void aNetworkWithNoBridgeWarnsThatNothingFlowsBetweenTheBrokers() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(
                List.of(broker("a", Serving.ACTIVE), broker("b", Serving.ACTIVE)), List.of(), AT);

        assertThat(view.edges()).isEmpty();
        assertThat(view.strip().items()).anySatisfy(item -> {
            assertThat(item.label()).isEqualTo("Network links");
            assertThat(item.tone()).isEqualTo(TopologyTone.WARN);
        });
    }

    @Test
    void aBridgeToABrokerThatIsNotANodeDrawsNoEdgeAndSaysSo() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(
                List.of(broker("a", Serving.ACTIVE), broker("b", Serving.ACTIVE)),
                List.of(new ActiveMqTopologyGraph.Bridge("a", "elsewhere", "nc", false)),
                AT);

        assertThat(view.edges()).isEmpty();
        assertThat(named(view, "a").facts())
                .anySatisfy(fact -> assertThat(fact.label()).isEqualTo("Network link to elsewhere"));
    }

    @Test
    void aServingNodeInEachStoreOfANetworkWithAPairIsNotASplit() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(
                List.of(node("a1", Serving.ACTIVE), node("a2", Serving.STANDBY), broker("b", Serving.ACTIVE)),
                List.of(),
                AT);

        assertThat(view.groups()).extracting(g -> g.label()).containsExactly("Shared-store pair", "Broker");
        assertThat(view.groups()).allSatisfy(g -> assertThat(g.tone()).isEqualTo(TopologyTone.OK));
        assertThat(named(view, "a1").mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.LIVE);
    }
}
