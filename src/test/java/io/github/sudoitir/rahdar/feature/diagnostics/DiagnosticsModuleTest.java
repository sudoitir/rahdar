package io.github.sudoitir.rahdar.feature.diagnostics;

import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerNotifications;
import io.github.sudoitir.rahdar.platform.broker.BrokerSessions;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.DataPlaneCheck;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.NodeCallLimiter;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.outbound.OutboundClients;
import io.github.sudoitir.rahdar.support.ModuleIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.ApplicationModuleTest.BootstrapMode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Diagnostics starts with its direct dependencies only (ADR-0069). The clusters module, which it reads for the
 * cluster list, reaches brokers through the broker module; that is not bootstrapped, so its beans are mocked.
 */
@ApplicationModuleTest(mode = BootstrapMode.DIRECT_DEPENDENCIES)
class DiagnosticsModuleTest extends ModuleIntegrationTest {

    /** Cluster registration, pulled in through a dependency, checks every broker address against the endpoint policy. */
    @MockitoBean
    EndpointPolicy endpointPolicy;

    @MockitoBean
    BrokerConnections brokerConnections;

    @MockitoBean
    ArtemisNodes clientFactory;

    @MockitoBean
    BrokerSessions sessions;

    @MockitoBean
    BrokerSystems systems;

    @MockitoBean
    DataPlaneCheck dataPlaneCheck;

    @MockitoBean
    BrokerNotifications coreSubscriptions;

    @MockitoBean
    NodeCallLimiter limiter;

    @MockitoBean
    BrokerGateway gateway;

    /** The clusters module, a direct dependency, asks each system what its lists leave out. */
    @MockitoBean
    SystemExtensions systemExtensions;

    /** The clusters module, a direct dependency, names each cluster's kinds. */
    @MockitoBean
    ClusterKinds clusterKinds;

    /** The plugin clusters module, a direct dependency, reaches what a plugin's cluster is through it. */
    @MockitoBean
    OutboundClients outboundClients;
}
