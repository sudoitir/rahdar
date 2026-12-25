package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerCredentialRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerTlsRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** An edited connection may be a different account: what the broker refused the old one is forgotten. */
@ExtendWith(MockitoExtension.class)
class ClusterServiceConnectionEditTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    @Mock
    ClusterRepository clusters;

    @Mock
    BrokerNodeRepository nodes;

    @Mock
    BrokerCredentialRepository credentials;

    @Mock
    BrokerTlsRepository tls;

    @Mock
    ClusterAccessGuard clusterAccess;

    @Mock
    SystemRegistration systemRegistration;

    @Mock
    WriteEvidence writeEvidence;

    @Mock
    CapabilityAssessments capabilityAssessments;

    @Mock
    OperationGate gate;

    @Mock
    DeclaredClusterStore declared;

    @InjectMocks
    ClusterService service;

    /** The job has no signed-in user, so nothing on the way may ask whether one can see the cluster. */
    @Test
    void registeringADeclaredClusterAsksForNoUser() {
        RegisterClusterRequest request = new RegisterClusterRequest("kafka", "orders", null, null, false, null);
        when(systemRegistration.handles("kafka")).thenReturn(true);
        when(systemRegistration.register(request)).thenReturn(CLUSTER);

        assertThat(service.registerDeclared(request)).isEqualTo(CLUSTER);

        verifyNoInteractions(clusterAccess, gate);
    }

    @ParameterizedTest
    @ValueSource(strings = {"activemq", "kafka", "rabbitmq"})
    void editingTheConnectionForgetsWhatTheBrokerRefusedTheOldAccount(String system) {
        ClusterEntity cluster = mock(ClusterEntity.class);
        when(cluster.getSystem()).thenReturn(system);
        when(clusters.findById(CLUSTER)).thenReturn(Optional.of(cluster));
        when(systemRegistration.handles(system)).thenReturn(true);
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        UpdateClusterRequest request = new UpdateClusterRequest("orders", null, null, null);

        service.updateConnection(CLUSTER, request);

        InOrder order = inOrder(systemRegistration, writeEvidence, capabilityAssessments);
        order.verify(systemRegistration).update(eq(CLUSTER), eq(request), any());
        order.verify(writeEvidence).reset(CLUSTER);
        order.verify(capabilityAssessments).invalidate(CLUSTER);
    }
}
