package io.github.sudoitir.rahdar.feature.sets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import jakarta.validation.Validation;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** The engine for tests of the kinds, with one cluster that the caller may see. */
public final class SetPlanners {

    private SetPlanners() {}

    public static SetPlanner of(UUID clusterId, String name, String system, SetKind<?>... kinds) {
        RegisteredCluster cluster = mock(RegisteredCluster.class);
        when(cluster.getId()).thenReturn(clusterId);
        when(cluster.getName()).thenReturn(name);
        ClusterDirectory clusters = mock(ClusterDirectory.class);
        when(clusters.clusters()).thenAnswer(_ -> List.of(cluster));
        ClusterAccessGuard access = mock(ClusterAccessGuard.class);
        when(access.mayVisible(clusterId)).thenReturn(true);
        BrokerSystems systems = mock(BrokerSystems.class);
        when(systems.idOf(clusterId)).thenReturn(system);
        when(systems.nameOf(system)).thenReturn(system);
        OperatorHandoff handoff = mock(OperatorHandoff.class);
        when(handoff.callAs(any(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        SetBinder binder =
                new SetBinder(Validation.buildDefaultValidatorFactory().getValidator());
        return new SetPlanner(
                new SetReader(List.of(kinds), binder, clusters, mock(ClusterEnvironmentIndex.class), access, systems),
                handoff);
    }
}
