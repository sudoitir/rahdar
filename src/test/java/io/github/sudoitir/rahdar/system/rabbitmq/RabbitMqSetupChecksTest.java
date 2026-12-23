package io.github.sudoitir.rahdar.system.rabbitmq;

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
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Condition;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.ConditionTypes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Nodes;
import io.github.sudoitir.openbroker.model.Placement;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.openbroker.rabbitmq.admin.RabbitMqKinds;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a review of a RabbitMQ cluster reads, and what it says when a part is refused. */
class RabbitMqSetupChecksTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final Map<KindId, List<Resource>> held = new HashMap<>();
    private final Map<KindId, BrokerException> refused = new HashMap<>();
    private final List<ResourceQuery> asked = new ArrayList<>();
    private String closed = "";
    private final RabbitMqSetupChecks checks = new RabbitMqSetupChecks(gateway);

    @BeforeEach
    void answer() {
        ClusterConnection connection = mock(ClusterConnection.class);
        Resources resources = mock(Resources.class);
        Nodes nodes = mock(Nodes.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.resources()).thenReturn(resources);
        when(connection.nodes()).thenReturn(nodes);
        when(nodes.describe(any()))
                .thenReturn(Partial.complete(
                        Stream.of("rabbit@a", "rabbit@b", "rabbit@c")
                                .map(RabbitMqSetupChecksTest::running)
                                .toList(),
                        List.of()));
        when(resources.read(any(ResourceQuery.class))).thenAnswer(call -> {
            ResourceQuery query = call.getArgument(0);
            asked.add(query);
            KindId kind = query.kind().orElse(RabbitMqKinds.CLASSIC_QUEUE);
            if (closed.equals(query.fieldSelector().get("vhost"))) {
                throw refusal("not authorised");
            }
            if (refused.containsKey(kind)) {
                throw refused.get(kind);
            }
            return Partial.complete(new ResourcePage(held.getOrDefault(kind, List.of()), Optional.empty()), List.of());
        });
        held.put(
                RabbitMqKinds.CLASSIC_QUEUE,
                List.of(resource(
                        RabbitMqKinds.CLASSIC_QUEUE,
                        Map.of(StandardAttributes.DURABLE.name(), true, StandardAttributes.TEMPORARY.name(), false),
                        "/",
                        "orders")));
        held.put(
                RabbitMqKinds.USER,
                List.of(resource(RabbitMqKinds.USER, Map.of(RabbitMqKinds.TAGS, "monitoring,administrator"), "guest")));
        held.put(
                RabbitMqKinds.FEATURE_FLAG,
                List.of(
                        flag("on", "enabled", "stable"),
                        flag("off", "disabled", "stable"),
                        flag("new", "disabled", "experimental")));
        held.put(
                RabbitMqKinds.DEPRECATED_FEATURE,
                List.of(
                        resource(
                                RabbitMqKinds.DEPRECATED_FEATURE, Map.of(RabbitMqKinds.IN_USE, false), "ram_node_type"),
                        resource(RabbitMqKinds.DEPRECATED_FEATURE, Map.of(RabbitMqKinds.IN_USE, true), "global_qos")));
    }

    @Test
    void readsQueuesUsersFlagsAndDeprecatedFeatures() {
        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, List.of(node("rabbit@a"), node("rabbit@z")));

        assertThat(reviewed.findings())
                .extracting(SetupFinding::code)
                .containsExactly(
                        RabbitMqSetupRules.ONE_COPY,
                        RabbitMqSetupRules.GUEST,
                        RabbitMqSetupRules.FLAGS_OFF,
                        RabbitMqSetupRules.DEPRECATED);
        assertThat(reviewed.findings().get(2).evidence())
                .extracting(SetupFinding.Evidence::node)
                .containsExactly("off");
        assertThat(reviewed.nodes())
                .extracting(SetupChecks.Node::unread)
                .containsExactly(null, "The node is not running, or does not say its release.");
    }

    @Test
    void theQueuesAreReadInOnePassWithoutStatistics() {
        checks.review(CLUSTER, List.of());

        assertThat(asked)
                .filteredOn(q -> q.resourceClass().isPresent())
                .singleElement()
                .satisfies(q -> assertThat(q.projection())
                        .containsExactlyInAnyOrder(
                                StandardAttributes.DURABLE.name(), StandardAttributes.TEMPORARY.name()));
    }

    @Test
    void theQueuesOfAVirtualHostTheAccountMayNotEnterAreNotTakenForRepaired() {
        held.put(
                RabbitMqKinds.VHOST,
                List.of(
                        resource(RabbitMqKinds.VHOST, Map.of(), "/"),
                        resource(RabbitMqKinds.VHOST, Map.of(), "empty"),
                        resource(RabbitMqKinds.VHOST, Map.of(), "closed")));
        closed = "closed";

        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, List.of());

        assertThat(reviewed.unread()).containsExactly("closed");
        assertThat(reviewed.notAssessed())
                .anySatisfy(n ->
                        assertThat(n.reason()).isEqualTo("The account may not enter these virtual hosts: closed."));
        // Only a virtual host without a queue is asked for.
        assertThat(asked)
                .extracting(q -> q.fieldSelector().get("vhost"))
                .filteredOn(Objects::nonNull)
                .containsExactly("closed", "empty");
    }

    @Test
    void anAccountThatMayNotSeeTheUsersStillGetsTheRest() {
        refused.put(RabbitMqKinds.USER, refusal("The administrator tag is needed."));

        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, List.of(node("rabbit@a")));

        assertThat(reviewed.findings()).extracting(SetupFinding::code).doesNotContain(RabbitMqSetupRules.GUEST);
        assertThat(reviewed.notAssessed().getFirst().reason()).isEqualTo("The administrator tag is needed.");
        assertThat(reviewed.skipped()).containsExactly(RabbitMqSetupRules.GUEST);
    }

    private static BrokerException refusal(String message) {
        return new BrokerException(Status.PERMISSION_DENIED, ErrorInfo.of("refused"), Dispatch.REJECTED, null, message);
    }

    private static NodeDescription running(String name) {
        return new NodeDescription(
                NodeId.of(name),
                name,
                new Membership(Optional.of("rabbit"), Designation.NONE, Serving.ACTIVE, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(),
                Optional.of("4.4.0"),
                List.of(new Condition(ConditionTypes.SERVING, ConditionStatus.TRUE, "", "", Optional.empty())),
                Attributes.empty(),
                Optional.empty());
    }

    private static ClusterNode node(String name) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        when(node.getName()).thenReturn(name);
        when(node.getNativeNodeId()).thenReturn(name);
        when(node.getActive()).thenReturn(true);
        return node;
    }

    private static Resource flag(String name, String state, String stability) {
        return resource(
                RabbitMqKinds.FEATURE_FLAG,
                Map.of(RabbitMqKinds.FLAG_STATE, state, RabbitMqKinds.STABILITY, stability),
                name);
    }

    private static Resource resource(KindId kind, Map<String, Object> values, String... path) {
        Attributes.Builder attributes = Attributes.builder();
        values.forEach(attributes::putRaw);
        return new Resource(
                ResourceId.of(kind.value(), path),
                attributes.build(),
                List.of(),
                List.of(Placement.instance(NodeId.of("rabbit@a"), Attributes.empty())),
                Instant.parse("2026-12-22T10:00:00Z"));
    }
}
