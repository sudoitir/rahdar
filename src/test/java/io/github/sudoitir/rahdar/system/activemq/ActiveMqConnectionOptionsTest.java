package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.Credentials;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.NodeSpec;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ConnectionOptions.Entry;
import io.github.sudoitir.rahdar.platform.broker.ConnectionOptions.TlsBundle;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.platform.broker.NodeDirectory;
import io.github.sudoitir.rahdar.system.activemq.internal.persistence.ActiveMqConnectionEntity;
import io.github.sudoitir.rahdar.system.activemq.internal.persistence.ActiveMqConnectionRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A Classic cluster is its stored nodes, read at the interval it was registered with, with one account for both planes. */
class ActiveMqConnectionOptionsTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000b1");

    private final ActiveMqConnectionRepository connections = mock(ActiveMqConnectionRepository.class);
    private final ConnectionSettingsSource settings = mock(ConnectionSettingsSource.class);
    private final NodeDirectory directory = mock(NodeDirectory.class);
    private final ActiveMqConnectionOptions options = new ActiveMqConnectionOptions(connections, settings, directory);

    private static NodeSpec node(String name) {
        return new NodeSpec(
                NodeId.of(name),
                List.of(
                        new Endpoint(Plane.MANAGEMENT, ActiveMqOptions.JOLOKIA, "http://" + name + ":8161/api/jolokia"),
                        new Endpoint(Plane.DATA, ActiveMqOptions.OPENWIRE, "tcp://" + name + ":61616")));
    }

    @Test
    void theClientIsToldItIsRegisteredFromDeclaredNodes() {
        assertThat(options.system()).isEqualTo("activemq");
        assertThat(options.entry()).isEqualTo(Entry.DECLARED_NODES);
        assertThat(Entry.DECLARED_NODES.wire()).isEqualTo("declared-nodes");
    }

    @Test
    void theSpecIsTheStoredNodesWithTheStoredWatchInterval() {
        when(connections.findById(CLUSTER)).thenReturn(Optional.of(new ActiveMqConnectionEntity(CLUSTER, 30)));

        ClusterSpec spec = options.spec(CLUSTER, List.of(node("a"), node("b")));

        assertThat(spec.nodes()).extracting(n -> n.id().value()).containsExactly("a", "b");
        assertThat(spec.clusterEndpoints()).isEmpty();
        assertThat(ActiveMqOptions.watchInterval(spec).toSeconds()).isEqualTo(30);
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes());
    }

    private static NodeSpec spec(String name) {
        NodeSpec n = node(name);
        return new NodeSpec(BrokerGateway.idOf(id(name)), n.endpoints());
    }

    private static NodeDirectory.KnownNode known(String name, String nativeId) {
        return new NodeDirectory.KnownNode(id(name), CLUSTER, name, node(name).endpoints(), nativeId);
    }

    @Test
    void nodesThatShareAStoreAreNamedAsAGroupAndNodesAloneAreNot() {
        when(connections.findById(CLUSTER)).thenReturn(Optional.of(new ActiveMqConnectionEntity(CLUSTER, 10)));
        when(directory.nodes())
                .thenReturn(List.of(
                        known("a1", "store@x"),
                        known("a2", "store@x"),
                        known("b", "node@b"),
                        known("c1", "shared-store@y"),
                        known("c2", "shared-store@y")));

        ClusterSpec spec = options.spec(CLUSTER, List.of(spec("a1"), spec("a2"), spec("b"), spec("c1"), spec("c2")));

        assertThat(spec.options().get(ActiveMqOptions.STORE_GROUPS))
                .isEqualTo(String.join(
                        ";",
                        BrokerGateway.idOf(id("a1")).value() + ","
                                + BrokerGateway.idOf(id("a2")).value(),
                        BrokerGateway.idOf(id("c1")).value() + ","
                                + BrokerGateway.idOf(id("c2")).value()));
    }

    @Test
    void aClusterOfSeparateBrokersSetsNoStoreGroups() {
        when(connections.findById(CLUSTER)).thenReturn(Optional.of(new ActiveMqConnectionEntity(CLUSTER, 10)));
        when(directory.nodes()).thenReturn(List.of(known("a", "node@a"), known("b", "node@b")));

        ClusterSpec spec = options.spec(CLUSTER, List.of(spec("a"), spec("b")));

        assertThat(spec.options()).doesNotContainKey(ActiveMqOptions.STORE_GROUPS);
    }

    @Test
    void aClusterWithNoStoredConnectionIsNotFound() {
        when(connections.findById(CLUSTER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> options.spec(CLUSTER, List.of(node("a")))).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theAccountSignsInOnEveryPlaneAndNoAccountMeansNone() {
        when(settings.coreSettings(CLUSTER)).thenReturn(new CoreConnectionSettings(CLUSTER, "admin", "pw", null, true));

        assertThat(options.credentials(CLUSTER).forPlane(Plane.DATA)).isNotInstanceOf(Credentials.None.class);
        assertThat(options.credentials(CLUSTER).forPlane(Plane.MANAGEMENT)).isNotInstanceOf(Credentials.None.class);

        when(settings.coreSettings(CLUSTER)).thenReturn(CoreConnectionSettings.anonymous(CLUSTER));
        assertThat(options.credentials(CLUSTER).forPlane(Plane.DATA)).isInstanceOf(Credentials.None.class);
    }

    @Test
    void theTlsBundleIsUsedOnlyWhenOneWasRegistered() {
        when(settings.coreSettings(CLUSTER))
                .thenReturn(new CoreConnectionSettings(CLUSTER, "a", "p", "corp-ca", false));
        assertThat(options.tls(CLUSTER)).contains(new TlsBundle("corp-ca", false));

        when(settings.coreSettings(CLUSTER)).thenReturn(CoreConnectionSettings.anonymous(CLUSTER));
        assertThat(options.tls(CLUSTER)).isEmpty();
    }
}
