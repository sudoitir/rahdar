package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Nodes;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a review of a Kafka cluster reads, and what it says when a part is refused. */
class KafkaSetupChecksTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final Map<KindId, List<Resource>> held = new HashMap<>();
    private final Map<KindId, BrokerException> refused = new HashMap<>();
    private final KafkaSetupChecks checks = new KafkaSetupChecks(gateway);

    private String mode = "kraft";

    @BeforeEach
    void answer() {
        ClusterConnection connection = mock(ClusterConnection.class);
        Resources resources = mock(Resources.class);
        Nodes nodes = mock(Nodes.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.resources()).thenReturn(resources);
        when(connection.nodes()).thenReturn(nodes);
        when(nodes.describe(any())).thenAnswer(call -> Partial.complete(List.of(broker(mode)), List.of()));
        when(resources.read(any(ResourceQuery.class))).thenAnswer(call -> {
            KindId kind = call.<ResourceQuery>getArgument(0).kind().orElseThrow();
            if (refused.containsKey(kind)) {
                throw refused.get(kind);
            }
            return Partial.complete(new ResourcePage(held.get(kind), Optional.empty()), List.of());
        });
        Map<String, Object> broker =
                Map.of("kafka.config.authorizer.class.name", "A", "kafka.config.listeners", "SSL://:9");
        held.put(
                KafkaKinds.BROKER_CONFIG,
                List.of(
                        resource(KafkaKinds.BROKER_CONFIG, Map.of(), "*"),
                        resource(KafkaKinds.BROKER_CONFIG, broker, "1"),
                        resource(KafkaKinds.BROKER_CONFIG, broker, "2")));
        held.put(
                KafkaKinds.TOPIC,
                List.of(resource(
                        KafkaKinds.TOPIC,
                        Map.of("kafka.replication_factor", 2L, "kafka.config.min.insync.replicas", "2"),
                        "orders")));
        held.put(
                KafkaKinds.PARTITION,
                List.of(resource(
                        KafkaKinds.PARTITION,
                        Map.of("kafka.replicas", List.of(1, 2), "kafka.isr", List.of(1)),
                        "orders",
                        "0")));
    }

    @Test
    void readsBrokersTopicsAndPartitions() {
        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, List.of(node("one", "1"), node("two", "2")));

        assertThat(reviewed.nodes()).allMatch(SetupChecks.Node::reviewed);
        assertThat(reviewed.clusterEvaluated()).isTrue();
        assertThat(reviewed.notAssessed()).isEmpty();
        assertThat(reviewed.findings())
                .extracting(SetupFinding::code)
                .containsExactly(KafkaSetupRules.NO_SPARE_REPLICA, KafkaSetupRules.BELOW_MIN_ISR);
        assertThat(reviewed.findings().getLast().evidence().getFirst().node()).isEqualTo("orders/0");
    }

    @Test
    void aRefusedPartLeavesTheOthersJudged() {
        refused.put(
                KafkaKinds.BROKER_CONFIG,
                new BrokerException(
                        Status.PERMISSION_DENIED,
                        ErrorInfo.of("refused"),
                        Dispatch.REJECTED,
                        null,
                        "DescribeConfigs is refused"));

        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, List.of(node("one", "1"), node("two", "2")));

        assertThat(reviewed.clusterEvaluated()).isFalse();
        assertThat(reviewed.nodes()).extracting(SetupChecks.Node::unread).containsOnly("DescribeConfigs is refused");
        assertThat(reviewed.findings()).hasSize(2);
        // A finding about the brokers from an earlier review is not taken for fixed.
        assertThat(reviewed.skipped()).contains(KafkaSetupRules.NO_AUTHORIZER);
    }

    @Test
    void aNodeTheClusterDoesNotListIsNotReviewed() {
        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, List.of(node("one", "1"), node("gone", "9")));

        assertThat(reviewed.nodes())
                .extracting(SetupChecks.Node::unread)
                .containsExactly(null, "The cluster does not list it as a running broker.");
    }

    @Test
    void aBrokerThatIsDownDoesNotMakeTheClusterSmaller() {
        held.put(
                KafkaKinds.BROKER_CONFIG,
                List.of(resource(KafkaKinds.BROKER_CONFIG, Map.of("kafka.config.listeners", "SSL://:9"), "1")));

        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, List.of(node("one", "1"), node("two", "2")));

        assertThat(reviewed.findings()).extracting(SetupFinding::code).doesNotContain(KafkaSetupRules.ONE_BROKER);
        // What an earlier review found on it still stands.
        assertThat(reviewed.unread()).containsExactly("two");
    }

    @Test
    void topicsThatWereNotReadAreNamed() {
        held.put(
                KafkaKinds.TOPIC,
                List.of(
                        resource(KafkaKinds.TOPIC, Map.of("kafka.replication_factor", 2L), "orders"),
                        resource(
                                KafkaKinds.TOPIC,
                                Map.of("kafka.replication_factor", 2L, "kafka.configs_unavailable", "refused"),
                                "secret")));

        assertThat(checks.review(CLUSTER, List.of(node("one", "1"), node("two", "2")))
                        .unread())
                .containsExactly("secret");
    }

    @Test
    void aModeThatIsNotKnownIsNotTakenForZooKeeper() {
        mode = "unknown";
        assertThat(checks.review(CLUSTER, List.of()).skipped()).contains(KafkaSetupRules.ZOOKEEPER);

        mode = "zookeeper";
        assertThat(checks.review(CLUSTER, List.of()).findings())
                .extracting(SetupFinding::code)
                .contains(KafkaSetupRules.ZOOKEEPER);
    }

    private static NodeDescription broker(String mode) {
        return new NodeDescription(
                NodeId.of("1"),
                "1",
                new Membership(Optional.empty(), Designation.NONE, Serving.ACTIVE, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(),
                Optional.empty(),
                List.of(),
                Attributes.builder().putRaw("kafka.cluster_mode", mode).build(),
                Optional.empty());
    }

    private static ClusterNode node(String name, String broker) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        when(node.getName()).thenReturn(name);
        when(node.getNativeNodeId()).thenReturn(broker);
        when(node.getActive()).thenReturn(true);
        return node;
    }

    private static Resource resource(KindId kind, Map<String, Object> values, String... path) {
        Attributes.Builder attributes = Attributes.builder();
        values.forEach(attributes::putRaw);
        return new Resource(
                new ResourceId(kind, ResourcePath.of(path)),
                attributes.build(),
                List.of(),
                List.of(),
                Instant.parse("2026-12-22T10:00:00Z"));
    }
}
