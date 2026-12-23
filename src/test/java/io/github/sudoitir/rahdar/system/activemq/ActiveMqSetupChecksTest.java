package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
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
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Nodes;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding.Evidence;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a review of ActiveMQ Classic brokers finds, and what it leaves open when one of them is silent. */
class ActiveMqSetupChecksTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final Nodes nodes = mock(Nodes.class);
    private final List<ClusterNode> stored = new ArrayList<>();
    private final ActiveMqSetupChecks checks = new ActiveMqSetupChecks(gateway);

    @BeforeEach
    void connect() {
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.nodes()).thenReturn(nodes);
    }

    @Test
    void aPairThatKeepsItsMessagesAndEncryptsHasNoFindings() {
        broker("one", "store", true, "ssl://one:61617");
        broker("two", "store", true, "amqp+ssl://two:5671");

        assertThat(checks.review(CLUSTER, stored).findings()).isEmpty();
    }

    @Test
    void aBrokerThatKeepsNothingAloneAndInTheClear() {
        broker("one", "a", false, "tcp://one:61616");

        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, stored);

        assertThat(reviewed.findings())
                .extracting(SetupFinding::code)
                .containsExactly(
                        ActiveMqSetupChecks.NOT_PERSISTENT,
                        ActiveMqSetupChecks.PLAINTEXT,
                        ActiveMqSetupChecks.NO_STANDBY);
        assertThat(reviewed.findings().get(1).evidence())
                .containsExactly(new Evidence("one", "openwire", "tcp://one:61616"));
    }

    @Test
    void aSilentNodeMayBeTheStandbyAndEndsNothing() {
        broker("one", "store", true, "ssl://one:61617");
        ClusterNode silent = node("two");
        when(nodes.describe(Scope.node(BrokerGateway.idOf(silent.getId()))))
                .thenThrow(new BrokerException(
                        Status.UNAVAILABLE, ErrorInfo.of("silent"), Dispatch.NOT_SENT, null, "connection refused"));

        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, stored);

        assertThat(reviewed.findings()).isEmpty();
        assertThat(reviewed.skipped()).containsExactly(ActiveMqSetupChecks.NO_STANDBY);
        assertThat(reviewed.unread()).containsExactly("two");
        assertThat(reviewed.nodes()).extracting(SetupChecks.Node::unread).containsExactly(null, "connection refused");
    }

    @Test
    void aNodeThatDoesNotSayIsNotAPass() {
        broker("one", "store", null, "ssl://one:61617");
        broker("two", "store", true, "ssl://two:61617");

        SetupChecks.Reviewed reviewed = checks.review(CLUSTER, stored);

        assertThat(reviewed.findings()).isEmpty();
        assertThat(reviewed.skipped()).containsExactly(ActiveMqSetupChecks.NOT_PERSISTENT);
        assertThat(reviewed.notAssessed().getFirst().reason()).isEqualTo("Not reported by one.");
    }

    @Test
    void theSchemeTellsWhetherAConnectorEncrypts() {
        assertThat(List.of("ssl://a:1", "nio+ssl://a:1", "wss://a:1", "vm://localhost"))
                .allMatch(ActiveMqSetupChecks::encrypted);
        assertThat(List.of("tcp://a:1", "nio://a:1", "stomp://a:1", "ws://a:1", "auto://a:1"))
                .noneMatch(ActiveMqSetupChecks::encrypted);
    }

    private void broker(String name, String store, Boolean persistent, String connector) {
        Attributes.Builder said =
                Attributes.builder().putRaw("activemq.transport_connectors", Map.of("openwire", connector));
        if (persistent != null) {
            said.putRaw("activemq.persistent", persistent);
        }
        ClusterNode node = node(name);
        NodeDescription described = new NodeDescription(
                NodeId.of(name),
                name,
                new Membership(Optional.of(store), Designation.NONE, Serving.ACTIVE, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(),
                Optional.of("6.4.0"),
                List.of(),
                said.build(),
                Optional.empty());
        when(nodes.describe(Scope.node(BrokerGateway.idOf(node.getId()))))
                .thenReturn(Partial.complete(List.of(described), List.of()));
    }

    private ClusterNode node(String name) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        when(node.getName()).thenReturn(name);
        when(node.getActive()).thenReturn(true);
        stored.add(node);
        return node;
    }
}
