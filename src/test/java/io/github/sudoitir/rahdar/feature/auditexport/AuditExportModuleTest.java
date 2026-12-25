package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.gate.PolicyOperationTypes;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.support.ModuleIntegrationTest;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.ApplicationModuleTest.BootstrapMode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The audit export starts with its direct dependencies only (ADR-0069, ADR-0306). */
@ApplicationModuleTest(mode = BootstrapMode.DIRECT_DEPENDENCIES)
class AuditExportModuleTest extends ModuleIntegrationTest {

    /** The kernel's permission checks walk the scope hierarchy, implemented by the clusters module. */
    @MockitoBean
    ClusterEnvironmentIndex clusterEnvironmentIndex;

    /** The approval policies are in a module that this one does not know. */
    @MockitoBean
    PolicyOperationTypes policyOperationTypes;
}
