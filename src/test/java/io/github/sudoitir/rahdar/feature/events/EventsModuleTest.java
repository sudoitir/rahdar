package io.github.sudoitir.rahdar.feature.events;

import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerNotifications;
import io.github.sudoitir.rahdar.platform.broker.BrokerSessions;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.DataPlaneCheck;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService;
import io.github.sudoitir.rahdar.support.ModuleIntegrationTest;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.ApplicationModuleTest.BootstrapMode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Events starts with its direct dependencies only (task 5.14). */
@ApplicationModuleTest(mode = BootstrapMode.DIRECT_DEPENDENCIES)
class EventsModuleTest extends ModuleIntegrationTest {

    /**
     * The kernel's permission checks walk the scope hierarchy the clusters module implements; mocked as the clusters
     * module's own type, which its gated operations also take, now that events depends on that module.
     */
    @MockitoBean
    ClusterEnvironmentIndex clusterEnvironmentIndex;

    /** The Overview's broker-event signal asks the cluster's features, which the clusters module owns. */
    @MockitoBean
    ClusterFeatureService clusterFeatureService;

    /** The clusters module's environments reach into the plugin host, which this test does not start. */
    @MockitoBean
    EnvironmentService environmentService;

    /**
     * Events implements the Overview's signal source, so this test boots the clusters module, which reaches the broker
     * platform; that module is not started here, so what the clusters module takes from it is mocked.
     */
    @MockitoBean
    BrokerGateway brokerGateway;

    @MockitoBean
    BrokerSystems brokerSystems;

    @MockitoBean
    SystemExtensions systemExtensions;

    @MockitoBean
    BrokerConnections brokerConnections;

    @MockitoBean
    BrokerNotifications brokerNotifications;

    @MockitoBean
    DataPlaneCheck dataPlaneCheck;

    @MockitoBean
    EndpointPolicy endpointPolicy;

    @MockitoBean
    BrokerSessions brokerSessions;
}
