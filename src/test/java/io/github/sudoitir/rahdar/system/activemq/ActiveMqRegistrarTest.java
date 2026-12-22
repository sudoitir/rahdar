package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.ConnectionReport;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.access.AccessSnapshot;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.access.Capability;
import io.github.sudoitir.openbroker.access.Remedy;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.openbroker.activemq.ActiveMqRemedies;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.broker.NodeDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.Checked;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqNode;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.ActiveMqConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ActiveMqConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeReach;
import io.github.sudoitir.rahdar.system.activemq.internal.persistence.ActiveMqConnectionEntity;
import io.github.sudoitir.rahdar.system.activemq.internal.persistence.ActiveMqConnectionRepository;
import java.net.ConnectException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Every declared node is asked on its own, and the check says which serve, which stand by and which did not answer. */
class ActiveMqRegistrarTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final ActiveMqCredentials LOGIN = new ActiveMqCredentials("admin", "pw");

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final BrokerDrivers drivers = mock(BrokerDrivers.class);
    private final ActiveMqConnectionRepository connections = mock(ActiveMqConnectionRepository.class);
    private final ConnectionSettingsSource settings = mock(ConnectionSettingsSource.class);
    private final NodeDirectory directory = mock(NodeDirectory.class);
    private final ActiveMqRegistrar registrar =
            new ActiveMqRegistrar(gateway, drivers, connections, settings, directory);

    private static ActiveMqNode node(String name, int port) {
        return node(name, port, null);
    }

    private static ActiveMqNode node(String name, int port, String storeGroup) {
        return new ActiveMqNode(name, "tcp://" + name + ":" + port, "http://" + name + ":8161/api/jolokia", storeGroup);
    }

    private static ActiveMqConnection connection(ActiveMqNode... nodes) {
        return new ActiveMqConnection(ActiveMqModule.SYSTEM, List.of(nodes), LOGIN, null, null);
    }

    /** Two nodes that share one message store. */
    private static ActiveMqConnection pair() {
        return connection(node("a", 61616, "s"), node("b", 61616, "s"));
    }

    private static NodeDirectory.KnownNode known(String name, String nativeId) {
        return new NodeDirectory.KnownNode(
                UUID.nameUUIDFromBytes(name.getBytes()),
                CLUSTER,
                name,
                List.of(
                        new Endpoint(Plane.MANAGEMENT, ActiveMqOptions.JOLOKIA, "http://" + name + ":8161/api/jolokia"),
                        new Endpoint(Plane.DATA, ActiveMqOptions.OPENWIRE, "tcp://" + name + ":61616")),
                nativeId);
    }

    private static NodeDescription described(String name, Serving serving) {
        return new NodeDescription(
                NodeId.of(name),
                "broker",
                new Membership(Optional.of("shared-store"), Designation.NONE, serving, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(),
                Optional.of("6.4.0"),
                List.of(),
                Attributes.builder().build(),
                Optional.empty());
    }

    private static ConnectionReport report(NodeDescription description) {
        return new ConnectionReport(
                Partial.complete(List.of(description), List.of(description.node())),
                new AccessSnapshot(Map.of(), Instant.now()));
    }

    private static BrokerException refused() {
        return new BrokerException(
                Status.UNAVAILABLE,
                ErrorInfo.of(ErrorReasons.UNREACHABLE),
                Dispatch.NOT_SENT,
                null,
                "Connection refused",
                new ConnectException("Connection refused"));
    }

    /** Answers each node's verify with what {@code answers} holds for the one node of the spec. */
    private void answer(Map<String, Object> answers) {
        when(gateway.verify(any(), any(ClusterSpec.class), any(), any())).thenAnswer(call -> {
            ClusterSpec spec = call.getArgument(1);
            String name = spec.nodes().getFirst().id().value();
            Object answer = answers.get(name);
            if (answer instanceof BrokerException failure) {
                throw failure;
            }
            return report((NodeDescription) answer);
        });
    }

    private AccessFinding write(Assessment assessment) {
        return registrar.access(Map.of(Capability.MANAGEMENT_WRITE, assessment)).getFirst();
    }

    @Test
    void onlyAConsoleThatRefusedThePasswordOrTheRoleRefusesTheAccount() {
        for (Remedy remedy : List.of(ActiveMqRemedies.WEB_CREDENTIALS, ActiveMqRemedies.JOLOKIA_ADMIN_ROLE)) {
            assertThat(write(Assessment.unavailable("No.", Optional.of(remedy))).cause())
                    .isEqualTo(FeatureLedger.ACCOUNT);
        }
    }

    /** Stopped, timed out, bound to loopback, or refusing the origin: none of them is about the account. */
    @Test
    void aConsoleThatCouldNotBeReachedOrRefusedTheOriginRefusesNoAccount() {
        for (Optional<Remedy> remedy : List.of(
                Optional.<Remedy>empty(),
                Optional.of(ActiveMqRemedies.JETTY_REMOTE_ACCESS),
                Optional.of(ActiveMqRemedies.jolokiaOrigin("http://rahdar")),
                Optional.of(ActiveMqRemedies.JOLOKIA_OPERATIONS))) {
            AccessFinding finding = write(Assessment.unavailable("Not available.", remedy));

            assertThat(finding.cause()).isNull();
            assertThat(finding.remedy() == null).isEqualTo(remedy.isEmpty());
        }
    }

    @Test
    void aPairWithOneServingNodeAndOneStandbyPasses() {
        answer(Map.of("a", described("a", Serving.ACTIVE), "b", described("b", Serving.STANDBY)));

        Checked checked = registrar.check(pair());

        assertThat(checked.passed()).isTrue();
        assertThat(checked.nodes())
                .extracting(ClusterRegistrar.DiscoveredNode::name)
                .containsExactly("a", "b");
        assertThat(checked.view().nodes()).extracting(NodeReach::outcome).containsExactly("OK", "OK");
        assertThat(checked.view().nodes()).extracting(NodeReach::serving).containsExactly("ACTIVE", "STANDBY");
        assertThat(checked.nodes())
                .extracting(ClusterRegistrar.DiscoveredNode::serving)
                .containsExactly("ACTIVE", "STANDBY");
        assertThat(checked.nodes())
                .extracting(ClusterRegistrar.DiscoveredNode::pair)
                .containsOnly("store@tcp://a:61616,tcp://b:61616");
        assertThat(checked.view().version().mode()).isEqualTo("Shared-store pair");
        assertThat(checked.view().nodes().get(1).message()).contains("standby");
        assertThat(checked.view().clusterId()).isEqualTo("tcp://a:61616,tcp://b:61616");
        assertThat(checked.nodes())
                .extracting(ClusterRegistrar.DiscoveredNode::nativeId)
                .containsOnly("store@tcp://a:61616,tcp://b:61616");
        assertThat(checked.nodes().getFirst().endpoints())
                .extracting(e -> e.plane() + ":" + e.protocol())
                .containsExactly("MANAGEMENT:" + ActiveMqOptions.JOLOKIA, "DATA:" + ActiveMqOptions.OPENWIRE);
        assertThat(checked.view().nodes().getFirst().address()).isEqualTo("tcp://a:61616");
    }

    @Test
    void twoServingNodesFailTheCheckAndStoreNothing() {
        answer(Map.of("a", described("a", Serving.ACTIVE), "b", described("b", Serving.ACTIVE)));

        Checked checked = registrar.check(pair());

        assertThat(checked.passed()).isFalse();
        assertThat(checked.view().failure().cause()).isEqualTo(ClusterRegistrar.TWO_SERVING);
        assertThat(checked.view().failure().message())
                .isEqualTo(
                        "Nodes a and b both serve, but they share one store, in which only one node holds the lock.");
        assertThat(checked.view().failure().next()).contains("give each its own store");
        assertThat(checked.nodes()).isEmpty();
        assertThat(checked.view().nodes()).hasSize(2);
    }

    @Test
    void aNetworkOfBrokersWithTheirOwnStoresPassesWithEveryBrokerServing() {
        answer(Map.of("a", described("a", Serving.ACTIVE), "b", described("b", Serving.ACTIVE)));

        Checked checked = registrar.check(connection(node("a", 61616), node("b", 61616)));

        assertThat(checked.passed()).isTrue();
        assertThat(checked.view().failure()).isNull();
        assertThat(checked.view().version().mode()).isEqualTo("Network of 2 brokers");
        assertThat(checked.nodes())
                .extracting(ClusterRegistrar.DiscoveredNode::nativeId)
                .containsExactly("node@tcp://a:61616", "node@tcp://b:61616");
        assertThat(checked.nodes())
                .extracting(ClusterRegistrar.DiscoveredNode::pair)
                .containsOnlyNulls();
    }

    @Test
    void aNetworkWithAPairPassesWithOneServingNodePerStore() {
        answer(Map.of(
                "a1", described("a1", Serving.ACTIVE),
                "a2", described("a2", Serving.STANDBY),
                "b", described("b", Serving.ACTIVE)));

        Checked checked = registrar.check(connection(node("a1", 61616, "x"), node("a2", 61616, "x"), node("b", 61616)));

        assertThat(checked.passed()).isTrue();
        assertThat(checked.view().version().mode()).isEqualTo("Network of 2 brokers, one with a shared-store standby");
        assertThat(checked.nodes())
                .extracting(ClusterRegistrar.DiscoveredNode::nativeId)
                .containsExactly(
                        "store@tcp://a1:61616,tcp://a2:61616",
                        "store@tcp://a1:61616,tcp://a2:61616",
                        "node@tcp://b:61616");
    }

    @Test
    void twoServingNodesInOneStoreOfANetworkFailOnlyThatStore() {
        answer(Map.of(
                "a1", described("a1", Serving.ACTIVE),
                "a2", described("a2", Serving.ACTIVE),
                "b", described("b", Serving.ACTIVE)));

        Checked checked = registrar.check(connection(node("a1", 61616, "x"), node("a2", 61616, "x"), node("b", 61616)));

        assertThat(checked.passed()).isFalse();
        assertThat(checked.view().failure().message()).startsWith("Nodes a1 and a2 both serve");
    }

    @Test
    void aStoreGroupHeldByOneNodeOrMalformedIsRefused() {
        assertThatThrownBy(() -> registrar.check(connection(node("a", 61616, "x"), node("b", 61616))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("nodes[0].storeGroup: No other node shares this store. Choose a node to share with, or"
                        + " give this node its own store.");
        assertThatThrownBy(() -> registrar.check(connection(node("a", 61616, "x\ty"), node("b", 61616, "x\ty"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("nodes[0].storeGroup: Use at most 255 characters, with no control characters.");
    }

    @Test
    void aStoreGroupMayBeLabelledByAnyNodeName() {
        // The form and an edit label a group by its first node's name, spaces and all.
        answer(Map.of(
                "a1", described("a1", Serving.ACTIVE),
                "a2", described("a2", Serving.STANDBY),
                "b", described("b", Serving.ACTIVE)));
        Checked checked = registrar.check(
                connection(node("a1", 61616, "Broker A"), node("a2", 61616, "Broker A"), node("b", 61616)));

        assertThat(checked.view().failure()).isNull();
    }

    @Test
    void aClusterRegisteredBeforeStoresWereNamedStaysOneSharedStoreGroup() {
        when(connections.findById(CLUSTER)).thenReturn(Optional.of(new ActiveMqConnectionEntity(CLUSTER, 10)));
        when(settings.coreSettings(CLUSTER))
                .thenReturn(new CoreConnectionSettings(CLUSTER, "admin", "stored", null, true));
        String legacy = "shared-store@tcp://a:61616,tcp://b:61616";
        when(directory.nodes())
                .thenReturn(List.of(known("a", legacy), known("b", legacy), known("c", "node@tcp://c:61616")));

        assertThat(registrar.detail(CLUSTER).nodes())
                .extracting(n -> n.name() + ":" + n.storeGroup())
                .containsExactly("a:a", "b:a", "c:null");
    }

    @Test
    void aStandbyThatIsDownIsStillDeclaredAndNamedUnreachable() {
        answer(Map.of("a", described("a", Serving.ACTIVE), "b", refused()));

        Checked checked = registrar.check(pair());

        assertThat(checked.passed()).isTrue();
        assertThat(checked.nodes())
                .extracting(ClusterRegistrar.DiscoveredNode::name)
                .containsExactly("a", "b");
        NodeReach down = checked.view().nodes().get(1);
        assertThat(down.outcome()).isEqualTo("UNREACHABLE");
        assertThat(down.cause()).isEqualTo("REFUSED");
    }

    @Test
    void noNodeAnsweringFailsWithTheCauseOfTheFirst() {
        answer(Map.of("a", refused(), "b", refused()));

        Checked checked = registrar.check(pair());

        assertThat(checked.passed()).isFalse();
        assertThat(checked.view().failure().cause()).isEqualTo("REFUSED");
        assertThat(checked.view().nodes()).extracting(NodeReach::outcome).containsExactly("UNREACHABLE", "UNREACHABLE");
        assertThat(checked.nodes()).isEmpty();
    }

    @Test
    void everyDeclaredAddressIsOfferedToTheEndpointPolicyByItsField() {
        assertThat(registrar.endpoints(pair()))
                .containsExactly(
                        Map.entry("nodes[0].jolokiaUrl", "http://a:8161/api/jolokia"),
                        Map.entry("nodes[0].openwireUrl", "tcp://a:61616"),
                        Map.entry("nodes[1].jolokiaUrl", "http://b:8161/api/jolokia"),
                        Map.entry("nodes[1].openwireUrl", "tcp://b:61616"));
    }

    @Test
    void aRefusalByThePolicyInsideOneNodesCheckSurfacesAsItself() {
        when(gateway.verify(any(), any(ClusterSpec.class), any(), any()))
                .thenThrow(new EndpointRefusedException(
                        "jolokia endpoint of node b",
                        new EndpointPolicy.Refusal("link-local", "169.254.169.254", "169.254.169.254", "refused")));

        assertThatThrownBy(() -> registrar.check(pair())).isInstanceOf(EndpointRefusedException.class);
    }

    @Test
    void aNodeWithoutAJolokiaUrlIsRefusedBeforeAnythingIsAsked() {
        ActiveMqConnection connection = new ActiveMqConnection(
                ActiveMqModule.SYSTEM, List.of(new ActiveMqNode("a", "tcp://a:61616", " ", null)), LOGIN, null, null);

        assertThatThrownBy(() -> registrar.check(connection))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Jolokia URL")
                .hasMessageContaining("every node");
    }

    @Test
    void anAccountNeedsBothItsUserNameAndItsPassword() {
        ActiveMqConnection connection = new ActiveMqConnection(
                ActiveMqModule.SYSTEM, List.of(node("a", 61616)), new ActiveMqCredentials("admin", null), null, null);

        assertThatThrownBy(() -> registrar.check(connection))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("password");
    }

    @Test
    void anEditThatMovesTheNodesAsksForThePasswordAgain() {
        when(connections.findById(CLUSTER)).thenReturn(Optional.of(new ActiveMqConnectionEntity(CLUSTER, 10)));
        when(settings.coreSettings(CLUSTER))
                .thenReturn(new CoreConnectionSettings(CLUSTER, "admin", "stored", null, true));
        when(directory.nodes())
                .thenReturn(List.of(new NodeDirectory.KnownNode(
                        UUID.randomUUID(),
                        CLUSTER,
                        "a",
                        List.of(
                                new Endpoint(Plane.MANAGEMENT, ActiveMqOptions.JOLOKIA, "http://a:8161/api/jolokia"),
                                new Endpoint(Plane.DATA, ActiveMqOptions.OPENWIRE, "tcp://a:61616")),
                        null)));

        ActiveMqConnectionUpdate keep = new ActiveMqConnectionUpdate(ActiveMqModule.SYSTEM, null, null, null, 30);
        ClusterRegistrar.Resolved kept = registrar.edited(CLUSTER, keep);
        assertThat(kept.account()).isNull();
        assertThat(((ActiveMqConnection) kept.connection()).watchIntervalSeconds())
                .isEqualTo(30);
        assertThat(((ActiveMqConnection) kept.connection()).credentials().password())
                .isEqualTo("stored");

        ActiveMqConnectionUpdate moved = new ActiveMqConnectionUpdate(
                ActiveMqModule.SYSTEM, List.of(node("elsewhere", 61616)), null, null, null);
        assertThatThrownBy(() -> registrar.edited(CLUSTER, moved))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Enter the password again");
    }
}
