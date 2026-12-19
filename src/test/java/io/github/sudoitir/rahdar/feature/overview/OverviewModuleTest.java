package io.github.sudoitir.rahdar.feature.overview;

import io.github.sudoitir.rahdar.feature.estate.EstateOverviewService;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.TopologyGraphService;
import io.github.sudoitir.rahdar.support.ModuleIntegrationTest;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.ApplicationModuleTest.BootstrapMode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The cluster Overview starts on its own (ADR-0069, ADR-0271): it owns no table, so what it reads from the estate, the
 * clusters and the audit trail is stood in for, and what is under test is that the module wires and its controller maps.
 */
@ApplicationModuleTest(mode = BootstrapMode.STANDALONE)
class OverviewModuleTest extends ModuleIntegrationTest {

    /** The kernel's permission checks walk the scope hierarchy, implemented by the clusters module. */
    @MockitoBean
    ClusterEnvironmentIndex clusterEnvironmentIndex;

    @MockitoBean
    ClusterAccessGuard clusterAccessGuard;

    @MockitoBean
    OperatorHandoff operatorHandoff;

    @MockitoBean
    AuditQueryService auditQueryService;

    @MockitoBean
    EstateOverviewService estateOverviewService;

    @MockitoBean
    ClusterService clusterService;

    @MockitoBean
    ClusterDirectory clusterDirectory;

    @MockitoBean
    ClusterKinds clusterKinds;

    @MockitoBean
    ClusterFeatureService clusterFeatureService;

    @MockitoBean
    TopologyGraphService topologyGraphService;
}
