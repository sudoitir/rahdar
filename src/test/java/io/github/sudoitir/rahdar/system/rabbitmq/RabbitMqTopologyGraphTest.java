package io.github.sudoitir.rahdar.system.rabbitmq;

import static io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqFixtures.resource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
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
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Condition;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.ConditionTypes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Nodes;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.model.RouteEndpoint;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphSource.Viewer;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyEdge;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyEdgeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFact;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyLimitKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasure;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasureKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqTopologyGraph.Links;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** RabbitMQ drawn as the neutral topology: nodes, netsplits, alarms, other brokers and the credentials never shown. */
class RabbitMqTopologyGraphTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private static final String SECRET_URI = "amqps://admin:hunter2@far.example:5671/orders?auth_mechanism=plain";

    private static final String SHOVEL_PREFIX = "rabbitmq.shovel/%2F/";

    private static final String FEDERATION = "rabbitmq.federation-link/%2F/up/exchange/events";

    private static final UUID CLUSTER = UUID.randomUUID();

    // ---- nodes ----------------------------------------------------------------------------------------------------

    @Test
    void aHealthyClusterIsOneGroupOfRunningNodesWithTheirLoad() {
        Attributes load = Attributes.builder()
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(100))
                .put(MetricKeys.NODE_MEMORY_LIMIT, MetricValue.exact(400))
                .put(MetricKeys.NODE_DISK_FREE, MetricValue.exact(9_000))
                .put(MetricKeys.NODE_DISK_FREE_LIMIT, MetricValue.exact(50))
                .put(MetricKeys.NODE_FILE_DESCRIPTORS_USED, MetricValue.exact(20))
                .put(MetricKeys.NODE_FILE_DESCRIPTORS_LIMIT, MetricValue.exact(1024))
                .put(MetricKeys.NODE_UPTIME, MetricValue.exact(3600))
                .build();

        TopologyGraphView graph = build(List.of(
                node("rabbit@a", true, false, "", load), node("rabbit@b", true, false, "", Attributes.empty())));

        assertThat(graph.system()).isEqualTo("rabbitmq");
        assertThat(graph.complete()).isTrue();
        assertThat(graph.groups()).singleElement().satisfies(group -> {
            assertThat(group.id()).isEqualTo("cluster:nodes");
            assertThat(group.label()).isEqualTo("RabbitMQ cluster prod");
            assertThat(group.tone()).isEqualTo(TopologyTone.OK);
            assertThat(group.words()).isNull();
        });
        TopologyNode a = node(graph, "rabbitmq:broker:rabbit@a");
        assertThat(a.state()).isEqualTo("Running");
        assertThat(a.tone()).isEqualTo(TopologyTone.OK);
        assertThat(a.mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(a.role()).isEqualTo("Cluster node");
        assertThat(a.groupIds()).containsExactly("cluster:nodes");
        assertThat(measure(a, TopologyMeasureKey.MEMORY).value()).isEqualTo(100.0);
        assertThat(measure(a, TopologyMeasureKey.MEMORY).limit()).isEqualTo(400.0);
        assertThat(measure(a, TopologyMeasureKey.DISK).label()).isEqualTo("Disk free");
        assertThat(measure(a, TopologyMeasureKey.FDS).limit()).isEqualTo(1024.0);
        assertThat(measure(a, TopologyMeasureKey.UPTIME).value()).isEqualTo(3600.0);
        // The driver does not report connections for a node: not reported, never zero.
        assertThat(measure(a, TopologyMeasureKey.CONNECTIONS).value()).isNull();
        assertThat(measure(a, TopologyMeasureKey.CONNECTIONS).reason()).isNull();
        assertThat(fact(a, "listeners")).isEqualTo("amqp 5672, amqps 5671");
        assertThat(fact(a, "version")).isEqualTo("4.4.0");
        assertThat(graph.strip().tone()).isEqualTo(TopologyTone.OK);
        assertThat(graph.strip().answered()).isEqualTo(2);
        assertThat(graph.strip().total()).isEqualTo(2);
        assertThat(graph.edges()).isEmpty();
        assertThat(graph.attention()).isEmpty();
    }

    @Test
    void aNetsplitIsABrokenDangerEdgeStatedOnceAndNamesTheNodes() {
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", true, false, "The node is partitioned from rabbit@b.", Attributes.empty()),
                node("rabbit@b", true, false, "The node is partitioned from rabbit@a.", Attributes.empty()),
                node("rabbit@c", true, false, "", Attributes.empty())));

        assertThat(graph.edges()).singleElement().satisfies(edge -> {
            assertThat(edge.id()).isEqualTo("partition:rabbitmq:broker:rabbit@a|rabbitmq:broker:rabbit@b");
            assertThat(edge.kind()).isEqualTo(TopologyEdgeKind.PARTITION);
            assertThat(edge.tone()).isEqualTo(TopologyTone.DANGER);
            assertThat(edge.broken()).isTrue();
            assertThat(edge.directed()).isFalse();
            assertThat(edge.words()).isEqualTo("rabbit@a is partitioned from rabbit@b");
        });
        TopologyNode a = node(graph, "rabbitmq:broker:rabbit@a");
        assertThat(a.state()).isEqualTo("Partitioned from rabbit@b");
        assertThat(a.mark()).isEqualTo(TopologyMark.SPLIT);
        assertThat(a.tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(node(graph, "rabbitmq:broker:rabbit@c").tone()).isEqualTo(TopologyTone.OK);
        assertThat(graph.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.strip().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.attention()).extracting(row -> row.id()).contains("rabbitmq:broker:rabbit@a");
    }

    @Test
    void anAlarmIsTheNodesStateAndDanger() {
        TopologyGraphView graph = build(List.of(node("rabbit@a", true, true, "", Attributes.empty())));

        TopologyNode a = graph.nodes().getFirst();
        assertThat(a.state()).isEqualTo("Running, alarm: memory");
        assertThat(a.tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(a.mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(graph.strip().items().stream()
                        .filter(i -> i.key().equals("alarms"))
                        .findFirst()
                        .orElseThrow()
                        .value())
                .isEqualTo(1.0);
    }

    @Test
    void aNodeThatIsNotRunningIsDown() {
        TopologyGraphView graph = build(List.of(node("rabbit@a", false, false, "", Attributes.empty())));

        TopologyNode a = graph.nodes().getFirst();
        assertThat(a.state()).isEqualTo("Not running");
        assertThat(a.mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(a.tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.groups().getFirst().words()).isEqualTo("rabbit@a: Not running");
        assertThat(graph.strip().answered()).isZero();
    }

    @Test
    void aStoppedNodeMakesTheReadIncompleteAndTheStripAtLeastWarn() {
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", true, false, "", Attributes.empty()),
                node("rabbit@b", false, false, "", Attributes.empty()),
                node("rabbit@c", true, false, "", Attributes.empty())));

        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo("1 of 3 nodes is not running or did not answer.");
        assertThat(graph.notes()).doesNotContain("1 of 3 nodes is not running or did not answer.");
        assertThat(graph.strip().answered()).isEqualTo(2);
        assertThat(graph.strip().total()).isEqualTo(3);
        // A majority still runs: a warning, like the cluster's own health, not a critical state.
        assertThat(node(graph, "rabbitmq:broker:rabbit@b").tone()).isEqualTo(TopologyTone.WARN);
        assertThat(graph.strip().tone()).isEqualTo(TopologyTone.WARN);
    }

    @Test
    void fewerThanAMajorityOfNodesRunningIsDanger() {
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", true, false, "", Attributes.empty()),
                node("rabbit@b", false, false, "", Attributes.empty()),
                node("rabbit@c", false, false, "", Attributes.empty())));

        assertThat(node(graph, "rabbitmq:broker:rabbit@b").tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.strip().tone()).isEqualTo(TopologyTone.DANGER);
    }

    @Test
    void aLinkToAnotherBrokerWhoseStateIsNotReadDoesNotLowerTheClusterStrip() {
        Resource unread = resource(
                SHOVEL_PREFIX + "a",
                Map.of(
                        StandardAttributes.ROUTE_SOURCE.name(),
                        local("x"),
                        StandardAttributes.ROUTE_TARGET.name(),
                        new RouteEndpoint.Remote(URI.create("amqp://localhost:5672"), "")),
                List.of());

        TopologyGraphView graph = RabbitMqTopologyGraph.build(
                cluster(), links(TopologyEdgeKind.SHOVEL, unread), none(TopologyEdgeKind.FEDERATION), NOW);

        assertThat(node(graph, "ext:localhost:5672").tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(graph.strip().tone()).isEqualTo(TopologyTone.OK);
        assertThat(graph.complete()).isTrue();
        assertThat(graph.attention()).isEmpty();
    }

    @Test
    void aNodeSaysDiskFreeInBytesAsAFloorWhetherItIsUpDownOrNotReported() {
        Attributes load = Attributes.builder()
                .put(MetricKeys.NODE_DISK_FREE, MetricValue.exact(9_000))
                .put(MetricKeys.NODE_DISK_FREE_LIMIT, MetricValue.exact(50))
                .build();
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", true, false, "", load), node("rabbit@b", false, false, "", Attributes.empty())));

        for (String id : List.of("rabbitmq:broker:rabbit@a", "rabbitmq:broker:rabbit@b")) {
            TopologyMeasure disk = measure(node(graph, id), TopologyMeasureKey.DISK);
            assertThat(disk.label()).as(id).isEqualTo("Disk free");
            assertThat(disk.unit()).as(id).isEqualTo(TopologyUnit.BYTES);
            assertThat(disk.limitKind()).as(id).isEqualTo(TopologyLimitKind.FLOOR);
        }
        assertThat(measure(node(graph, "rabbitmq:broker:rabbit@a"), TopologyMeasureKey.DISK)
                        .value())
                .isEqualTo(9000.0);
        assertThat(measure(node(graph, "rabbitmq:broker:rabbit@b"), TopologyMeasureKey.DISK)
                        .value())
                .isNull();
    }

    @Test
    void aNodeThatDidNotAnswerIsNotReachedAndTheReadIsIncomplete() {
        Partial<List<NodeDescription>> described = new Partial<>(
                List.of(node("rabbit@a", true, false, "", Attributes.empty())),
                Map.of(),
                Map.of(
                        NodeId.of("rabbit@b"),
                        new BrokerException(
                                Status.UNAVAILABLE,
                                ErrorInfo.of("UNAVAILABLE"),
                                Dispatch.NOT_SENT,
                                NodeId.of("rabbit@b"),
                                "did not answer")));

        TopologyGraphView graph = RabbitMqTopologyGraph.build(
                described, none(TopologyEdgeKind.SHOVEL), none(TopologyEdgeKind.FEDERATION), NOW);

        TopologyNode b = node(graph, "rabbitmq:broker:rabbit@b");
        assertThat(b.state()).isEqualTo("Not reached");
        assertThat(b.reason()).isEqualTo("the broker could not be reached");
        assertThat(b.measures()).allSatisfy(m -> assertThat(m.reason()).isEqualTo("Node not reached"));
        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo("1 of 2 nodes is not running or did not answer.");
    }

    // ---- other brokers and the credentials -------------------------------------------------------------------------

    @Test
    void shovelsAndFederationReachOtherBrokersKeyedByHostAndPortAndArrowsCarryTheLinkState() {
        Resource shovel = shovel("orders", SECRET_URI, local("near"), "running");
        Resource shovelB = shovel("billing", SECRET_URI, local("near2"), "starting");
        Resource link = federation(FEDERATION, "amqp://up.example:5672", "running");

        TopologyGraphView graph = RabbitMqTopologyGraph.build(
                cluster(),
                links(TopologyEdgeKind.SHOVEL, shovel, shovelB),
                links(TopologyEdgeKind.FEDERATION, link),
                NOW);

        assertThat(graph.nodes()).extracting(TopologyNode::id).contains("ext:far.example:5671", "ext:up.example:5672");
        TopologyNode far = node(graph, "ext:far.example:5671");
        assertThat(far.kind()).isEqualTo(TopologyNodeKind.EXTERNAL);
        assertThat(far.role()).isEqualTo("Remote broker");
        assertThat(far.groupIds()).containsExactly("external:brokers");
        assertThat(far.measures()).isEmpty();
        assertThat(far.endpointIds()).isEmpty();
        assertThat(far.links())
                .singleElement()
                .satisfies(l -> assertThat(l.path()).isEqualTo("rabbitmq/links"));
        assertThat(fact(far, "address")).isEqualTo("amqps://far.example:5671/orders");
        assertThat(node(graph, "ext:up.example:5672").role()).isEqualTo("Upstream");
        TopologyEdge shovels = edge(graph, "shovel:ext:far.example:5671|rabbitmq:broker:rabbit@a");
        assertThat(shovels.count()).isEqualTo(2);
        assertThat(shovels.directed()).isTrue();
        assertThat(shovels.tone()).isEqualTo(TopologyTone.WARN);
        assertThat(shovels.words()).isEqualTo("2 shovels: orders running, billing starting");
        TopologyEdge federation = edge(graph, "federation:ext:up.example:5672|rabbitmq:broker:rabbit@a");
        assertThat(federation.tone()).isEqualTo(TopologyTone.OK);
        assertThat(federation.words()).isEqualTo("1 federation link: events running");
        assertThat(far.tone()).isEqualTo(TopologyTone.WARN);
        assertThat(node(graph, "ext:up.example:5672").tone()).isEqualTo(TopologyTone.OK);
        assertThat(graph.groups()).extracting(g -> g.id()).containsExactly("cluster:nodes", "external:brokers");
    }

    @Test
    void aLinkWhoseStateIsNotReadIsUnknownAndOneThatStoppedIsBroken() {
        Resource unread = resource(
                SHOVEL_PREFIX + "a",
                Map.of(
                        StandardAttributes.ROUTE_SOURCE.name(),
                        local("x"),
                        StandardAttributes.ROUTE_TARGET.name(),
                        new RouteEndpoint.Remote(URI.create("amqp://one:5672"), "")));
        Resource stopped = shovel("b", "amqp://two:5672", local("y"), "terminated");

        TopologyGraphView graph = RabbitMqTopologyGraph.build(
                cluster(), links(TopologyEdgeKind.SHOVEL, unread, stopped), none(TopologyEdgeKind.FEDERATION), NOW);

        TopologyEdge toOne = edge(graph, "shovel:rabbitmq:broker:rabbit@a|ext:one:5672");
        assertThat(toOne.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(toOne.broken()).isFalse();
        assertThat(node(graph, "ext:one:5672").tone()).isEqualTo(TopologyTone.UNKNOWN);
        TopologyEdge fromTwo = edge(graph, "shovel:ext:two:5672|rabbitmq:broker:rabbit@a");
        assertThat(fromTwo.tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(fromTwo.broken()).isTrue();
    }

    @Test
    void aCredentialInALinkAddressNeverReachesTheOutput() throws Exception {
        String password = "hunter2";
        Resource shovel = shovel("orders", SECRET_URI, local("near"), "running");
        Resource tricky = shovel("tricky", "amqp://svc:p%40ss:word@tricky.example/v", local("q"), "running");
        Resource federated = federation(FEDERATION, "amqps://fed-user:" + password + "@up.example:5671", "running");
        Resource target = resource(
                SHOVEL_PREFIX + "out",
                Map.of(
                        StandardAttributes.ROUTE_SOURCE.name(),
                        local("q"),
                        StandardAttributes.ROUTE_TARGET.name(),
                        new RouteEndpoint.Remote(URI.create("amqp://u:" + password + "@sink.example:5672/v"), "q")),
                List.of(new Condition(ConditionTypes.CONNECTED, ConditionStatus.TRUE, "", "", Optional.empty())));

        TopologyGraphView graph = RabbitMqTopologyGraph.build(
                cluster(),
                links(TopologyEdgeKind.SHOVEL, shovel, tricky, target),
                links(TopologyEdgeKind.FEDERATION, federated),
                NOW);

        String everything = JsonMapper.builder().build().writeValueAsString(graph) + graph;
        assertThat(everything)
                .doesNotContain(password)
                .doesNotContain("admin")
                .doesNotContain("fed-user")
                .doesNotContain("svc")
                .doesNotContain("p%40ss")
                .doesNotContain("auth_mechanism")
                .doesNotContain("@far.example")
                .doesNotContain("@up.example")
                .doesNotContain("@sink.example");
        assertThat(graph.nodes())
                .extracting(TopologyNode::id)
                .contains("ext:far.example:5671", "ext:sink.example:5672");
    }

    /** Each shape of address with the user and the password it carries, none of which may be shown anywhere. */
    private record Address(String uri, String... secrets) {}

    @Test
    void noShapeOfLinkAddressShowsItsUserNameOrPassword() throws Exception {
        List<Address> shapes = List.of(
                new Address("user:pass@host:5672", "user", "pass"),
                new Address("amqp://svcacct:sekret@[::1]:5672/v", "svcacct", "sekret"),
                new Address("amqp://svcacct:sekret@h1,h2", "svcacct", "sekret"),
                new Address("amqp://us%40er:p%3Ass@host", "us%40er", "us@er", "p%3Ass", "p:ss"),
                new Address("amqps://svcacct:sekret@host/%2F?token=abc", "svcacct", "sekret", "token", "abc"),
                new Address("amqp://h1,svcacct:sekret@h2", "svcacct", "sekret"),
                new Address("svcacct:sekret@host", "svcacct", "sekret"),
                new Address("//svcacct:sekret@host:5671", "svcacct", "sekret"));
        for (Address shape : shapes) {
            Resource shovel = resource(
                    SHOVEL_PREFIX + "s",
                    Map.of(
                            StandardAttributes.ROUTE_SOURCE.name(),
                            new RouteEndpoint.Remote(URI.create(shape.uri()), "q"),
                            StandardAttributes.ROUTE_TARGET.name(),
                            local("near")),
                    List.of(connected("running")));
            Resource federated = federation(FEDERATION, shape.uri(), "running");

            TopologyGraphView graph = RabbitMqTopologyGraph.build(
                    cluster(),
                    links(TopologyEdgeKind.SHOVEL, shovel),
                    links(TopologyEdgeKind.FEDERATION, federated),
                    NOW);

            String everything = JsonMapper.builder().build().writeValueAsString(graph) + graph;
            for (String secret : shape.secrets()) {
                assertThat(everything).as(shape.uri() + " leaks " + secret).doesNotContain(secret);
            }
            assertThat(everything).as(shape.uri()).doesNotContain("user://").doesNotContain("svcacct://");
            for (TopologyNode node : graph.nodes()) {
                assertThat(node.id()).as(shape.uri()).matches("[A-Za-z0-9:@._\\-\\[\\]+]+");
            }
        }
    }

    @Test
    void anAddressTheDriverGaveAsAnUnparseableStringIsNoEndAndNeverEchoed() throws Exception {
        Resource odd = resource(
                SHOVEL_PREFIX + "odd",
                Map.of(
                        StandardAttributes.ROUTE_SOURCE.name(),
                        "amqp://svcacct:sekret@ho st:::5672",
                        StandardAttributes.ROUTE_TARGET.name(),
                        local("near")),
                List.of(connected("running")));

        TopologyGraphView graph = RabbitMqTopologyGraph.build(
                cluster(), links(TopologyEdgeKind.SHOVEL, odd), none(TopologyEdgeKind.FEDERATION), NOW);

        assertThat(graph.edges()).isEmpty();
        assertThat(graph.notes())
                .contains("1 link names no readable end, so it is not listed as a link between nodes.");
        assertThat(JsonMapper.builder().build().writeValueAsString(graph) + graph)
                .doesNotContain("svcacct")
                .doesNotContain("sekret");
    }

    @Test
    void aLinkWithinTheClusterIsNotAnEdgeAndIsCounted() {
        Resource within = resource(
                SHOVEL_PREFIX + "inner",
                Map.of(
                        StandardAttributes.ROUTE_SOURCE.name(),
                        local("a"),
                        StandardAttributes.ROUTE_TARGET.name(),
                        local("b")),
                List.of());

        TopologyGraphView graph = RabbitMqTopologyGraph.build(
                cluster(), links(TopologyEdgeKind.SHOVEL, within), none(TopologyEdgeKind.FEDERATION), NOW);

        assertThat(graph.edges()).isEmpty();
        assertThat(graph.notes())
                .contains(
                        "1 link joins queues or exchanges of this cluster, so it is not listed as a link between nodes.");
    }

    @Test
    void morePastTheLinkCapAreCountedAndTheReadIsIncomplete() {
        List<Resource> shovels = new ArrayList<>();
        for (int i = 0; i < RabbitMqTopologyGraph.LINK_CAP + 37; i++) {
            shovels.add(shovel("s" + i, "amqp://far.example:5672", local("q" + i), "running"));
        }

        TopologyGraphView graph = RabbitMqTopologyGraph.build(
                cluster(),
                new Links(TopologyEdgeKind.SHOVEL, shovels, false, null, null),
                none(TopologyEdgeKind.FEDERATION),
                NOW);

        assertThat(graph.omittedEdges()).isEqualTo(37);
        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo(RabbitMqTopologyGraph.LINKS_CAPPED);
        assertThat(graph.notes()).doesNotContain(RabbitMqTopologyGraph.LINKS_CAPPED);
        assertThat(graph.edges())
                .singleElement()
                .satisfies(e -> assertThat(e.count()).isEqualTo(RabbitMqTopologyGraph.LINK_CAP));
    }

    @Test
    void aLinkReadThatFailedNeverEchoesTheExceptionText() throws Exception {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        Nodes nodes = mock(Nodes.class);
        Resources resources = mock(Resources.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.nodes()).thenReturn(nodes);
        when(connection.resources()).thenReturn(resources);
        when(nodes.describe(Scope.whole()))
                .thenReturn(
                        Partial.complete(List.of(node("rabbit@a", true, false, "", Attributes.empty())), List.of()));
        when(resources.read(any(ResourceQuery.class)))
                .thenThrow(new BrokerException(
                        Status.UNAVAILABLE,
                        ErrorInfo.of("UNAVAILABLE"),
                        Dispatch.NOT_SENT,
                        NodeId.of("rabbit@a"),
                        "GET amqp://user:pass@host:5672/api/shovels failed"));

        TopologyGraphView graph =
                new RabbitMqTopologyGraph(gateway, mock(ListGaps.class)).graph(CLUSTER, new Viewer(true));

        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo("Links could not be read: the broker could not be reached");
        assertThat(JsonMapper.builder().build().writeValueAsString(graph) + graph)
                .doesNotContain("user:pass")
                .doesNotContain("amqp://");
    }

    @Test
    void theLinkSignalMovesWithALinkStateAndNotWithAnythingElse() {
        Resource running = shovel("orders", "amqp://far.example:5672", local("near"), "running");
        Resource stopped = shovel("orders", "amqp://far.example:5672", local("near"), "terminated");

        String before = RabbitMqTopologyGraph.linkSignal(List.of(links(TopologyEdgeKind.SHOVEL, running)));

        assertThat(RabbitMqTopologyGraph.linkSignal(List.of(links(TopologyEdgeKind.SHOVEL, running))))
                .isEqualTo(before);
        assertThat(RabbitMqTopologyGraph.linkSignal(List.of(links(TopologyEdgeKind.SHOVEL, stopped))))
                .isNotEqualTo(before);
        assertThat(RabbitMqTopologyGraph.linkSignal(List.of(none(TopologyEdgeKind.SHOVEL))))
                .isNotEqualTo(before);
        assertThat(before).doesNotContain("far.example").doesNotContain("amqp");
    }

    @Test
    void theSignatureIgnoresLoadAndUptimeAndMovesOnARealChange() {
        Attributes first = Attributes.builder()
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(100))
                .put(MetricKeys.NODE_UPTIME, MetricValue.exact(60))
                .build();
        Attributes later = Attributes.builder()
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(900))
                .put(MetricKeys.NODE_UPTIME, MetricValue.exact(3600))
                .build();

        String before = build(List.of(node("rabbit@a", true, false, "", first))).signature();

        assertThat(build(List.of(node("rabbit@a", true, false, "", later))).signature())
                .isEqualTo(before);
        assertThat(build(List.of(node("rabbit@a", true, true, "", later))).signature())
                .isNotEqualTo(before);
        assertThat(build(List.of(node("rabbit@a", true, false, "", later), node("rabbit@b", true, false, "", later)))
                        .signature())
                .isNotEqualTo(before);
    }

    @Test
    void aMissingPluginIsANoteNotAFailure() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        Nodes nodes = mock(Nodes.class);
        Resources resources = mock(Resources.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.nodes()).thenReturn(nodes);
        when(connection.resources()).thenReturn(resources);
        when(nodes.describe(Scope.whole()))
                .thenReturn(
                        Partial.complete(List.of(node("rabbit@a", true, false, "", Attributes.empty())), List.of()));
        when(resources.read(any(ResourceQuery.class)))
                .thenThrow(new BrokerException(
                        Status.NOT_FOUND,
                        ErrorInfo.of("NOT_FOUND"),
                        Dispatch.NOT_SENT,
                        NodeId.of("rabbit@a"),
                        "no such plugin"));

        TopologyGraphView graph =
                new RabbitMqTopologyGraph(gateway, mock(ListGaps.class)).graph(CLUSTER, new Viewer(true));

        assertThat(graph.complete()).isTrue();
        assertThat(graph.notes()).contains(RabbitMqShovels.REMEDY, RabbitMqFederation.REMEDY);
        assertThat(graph.edges()).isEmpty();
        assertThat(graph.strip().items()).extracting(i -> i.key()).doesNotContain("shovels", "federationLinks");
    }

    @Test
    void theSignatureMovesWithAStateAndStaysForTheSameCluster() {
        TopologyGraphView ok = build(List.of(node("rabbit@a", true, false, "", Attributes.empty())));
        TopologyGraphView again = build(List.of(node("rabbit@a", true, false, "", Attributes.empty())));
        TopologyGraphView alarm = build(List.of(node("rabbit@a", true, true, "", Attributes.empty())));

        assertThat(again.signature()).isEqualTo(ok.signature());
        assertThat(alarm.signature()).isNotEqualTo(ok.signature());
    }

    @Test
    void nodesOnDifferentVersionsMakeTheClusterWarnAndTheNoteNamesTheVersionsAndCounts() {
        Attributes none = Attributes.empty();
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", "4.0.9", true, false, "", none),
                node("rabbit@b", "4.1.0", true, false, "", none),
                node("rabbit@c", "4.1.0", true, false, "", none)));

        assertThat(graph.notes())
                .containsExactly("Mixed versions: 4.0.9 on 1 node, 4.1.0 on 2 nodes. An upgrade may be in progress.");
        assertThat(graph.groups()).singleElement().satisfies(group -> {
            assertThat(group.words()).isEqualTo("Mixed versions: 4.0.9 and 4.1.0");
            assertThat(group.tone()).isEqualTo(TopologyTone.WARN);
        });
    }

    @Test
    void threeVersionsAreListedInNaturalOrder() {
        Attributes none = Attributes.empty();
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", "4.10.0", true, false, "", none),
                node("rabbit@b", "4.9.0", true, false, "", none),
                node("rabbit@c", "4.1.0", true, false, "", none)));

        assertThat(graph.groups().getFirst().words()).endsWith("Mixed versions: 4.1.0, 4.9.0 and 4.10.0");
    }

    @Test
    void equalVersionsAndANodeWithoutOneAddNoNote() {
        Attributes none = Attributes.empty();
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", "4.4.0", true, false, "", none), node("rabbit@b", null, true, false, "", none)));

        assertThat(graph.notes()).isEmpty();
        assertThat(graph.groups().getFirst().words()).isNull();
        assertThat(graph.groups().getFirst().tone()).isEqualTo(TopologyTone.OK);
    }

    @Test
    void aNodeThatIsDownDoesNotCountItsVersion() {
        Attributes none = Attributes.empty();
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", "4.0.9", true, false, "", none), node("rabbit@b", "4.1.0", false, false, "", none)));

        assertThat(graph.notes()).noneMatch(note -> note.contains("Mixed versions"));
        assertThat(graph.groups().getFirst().words()).isEqualTo("rabbit@b: Not running");
    }

    @Test
    void aClusterAlreadyInDangerKeepsDangerWhenItsVersionsDiffer() {
        Attributes none = Attributes.empty();
        TopologyGraphView graph = build(List.of(
                node("rabbit@a", "4.0.9", true, true, "", none), node("rabbit@b", "4.1.0", true, false, "", none)));

        assertThat(graph.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.groups().getFirst().words()).contains("Mixed versions: 4.0.9 and 4.1.0");
    }

    // ---- fixtures --------------------------------------------------------------------------------------------------

    private static TopologyGraphView build(List<NodeDescription> nodes) {
        return RabbitMqTopologyGraph.build(
                Partial.complete(nodes, List.of()),
                none(TopologyEdgeKind.SHOVEL),
                none(TopologyEdgeKind.FEDERATION),
                NOW);
    }

    private static Partial<List<NodeDescription>> cluster() {
        return Partial.complete(List.of(node("rabbit@a", true, false, "", Attributes.empty())), List.of());
    }

    private static Links none(TopologyEdgeKind kind) {
        return new Links(kind, List.of(), false, null, null);
    }

    private static Links links(TopologyEdgeKind kind, Resource... items) {
        return new Links(kind, List.of(items), false, null, null);
    }

    private static RouteEndpoint local(String queue) {
        return new RouteEndpoint.Local(ResourceId.of(RabbitMqIds.CLASSIC_QUEUE, "/", queue));
    }

    private static Resource shovel(String name, String remote, RouteEndpoint local, String state) {
        return resource(
                SHOVEL_PREFIX + name,
                Map.of(
                        StandardAttributes.ROUTE_SOURCE.name(),
                        new RouteEndpoint.Remote(URI.create(remote), "q"),
                        StandardAttributes.ROUTE_TARGET.name(),
                        local),
                List.of(connected(state)));
    }

    private static Resource federation(String id, String upstream, String state) {
        return resource(
                id,
                Map.of(
                        StandardAttributes.ROUTE_SOURCE.name(),
                        new RouteEndpoint.Remote(URI.create(upstream), "events")),
                List.of(connected(state)));
    }

    private static Condition connected(String state) {
        return new Condition(
                ConditionTypes.CONNECTED,
                state.equals("running") ? ConditionStatus.TRUE : ConditionStatus.FALSE,
                state.equals("running") ? "" : state,
                "",
                Optional.empty());
    }

    private static NodeDescription node(
            String name, boolean running, boolean memoryAlarm, String split, Attributes load) {
        return node(name, "4.4.0", running, memoryAlarm, split, load);
    }

    private static NodeDescription node(
            String name, String version, boolean running, boolean memoryAlarm, String split, Attributes load) {
        return new NodeDescription(
                NodeId.of(name),
                name,
                new Membership(Optional.of("prod"), Designation.NONE, Serving.ACTIVE, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(
                        Endpoint.of(Plane.DATA, "amqp", "host:5672"),
                        Endpoint.of(Plane.DATA, "amqps", "host:5671"),
                        Endpoint.of(Plane.MANAGEMENT, "http", "http://host:15672")),
                Optional.ofNullable(version),
                List.of(
                        new Condition(
                                ConditionTypes.FULL,
                                memoryAlarm ? ConditionStatus.TRUE : ConditionStatus.FALSE,
                                memoryAlarm ? "mem_alarm" : "",
                                "",
                                Optional.empty()),
                        new Condition(
                                ConditionTypes.SERVING,
                                running ? ConditionStatus.TRUE : ConditionStatus.FALSE,
                                "",
                                "",
                                Optional.empty()),
                        new Condition(
                                ConditionTypes.OUT_OF_SYNC,
                                split.isEmpty() ? ConditionStatus.FALSE : ConditionStatus.TRUE,
                                "",
                                split,
                                Optional.empty())),
                load,
                Optional.of(NOW));
    }

    private static TopologyNode node(TopologyGraphView graph, String id) {
        return graph.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
    }

    private static TopologyEdge edge(TopologyGraphView graph, String id) {
        return graph.edges().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    private static TopologyMeasure measure(TopologyNode node, TopologyMeasureKey key) {
        return node.measures().stream().filter(m -> m.key() == key).findFirst().orElseThrow();
    }

    private static String fact(TopologyNode node, String key) {
        return node.facts().stream()
                .filter(f -> f.key().equals(key))
                .map(TopologyFact::value)
                .findFirst()
                .orElseThrow();
    }
}
