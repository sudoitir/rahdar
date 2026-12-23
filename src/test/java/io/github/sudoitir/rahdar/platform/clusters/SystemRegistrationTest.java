package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.Checked;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.DiscoveredNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.Resolved;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerIdentityClaims;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqNode;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.ActiveMqConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ConnectionCheck;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.Failure;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A cluster whose brokers did not report its id yet (a broker still starting, which a real broker does for a moment
 * after it answers) passes the connection check with no cluster id. Registering it used to throw a bare
 * NullPointerException from Set.of at the identity claim, after the cluster row was written.
 */
class SystemRegistrationTest {

    private final ClusterRegistrar registrar = mock(ClusterRegistrar.class);
    private final ClusterRepository clusters = mock(ClusterRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final BrokerIdentityClaims claims = mock(BrokerIdentityClaims.class);
    private final AuditEvent event = mock(AuditEvent.class);

    @Test
    void aReachedClusterThatReportsNoIdIsRefusedBeforeAnythingIsStored() {
        when(registrar.system()).thenReturn("kafka");
        when(registrar.defaultName(any())).thenReturn("orders");
        when(registrar.auditParams(any())).thenReturn(Map.of());
        ConnectionCheck view = mock(ConnectionCheck.class);
        when(view.failure()).thenReturn(null);
        when(view.clusterId()).thenReturn(null);
        when(registrar.check(any())).thenReturn(new Checked(view, List.of()));
        when(audit.begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(event);
        SystemRegistration registration = registration(mock(BrokerSystems.class), mock(TransactionTemplate.class));
        RegisterClusterRequest request = new RegisterClusterRequest(
                "kafka",
                null,
                null,
                null,
                false,
                new KafkaConnection(
                        "kafka", List.of("localhost:9092"), "PLAINTEXT", null, null, null, null, null, null, null));

        assertThatThrownBy(() -> registration.register(request))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("did not report its id");

        verify(audit).fail(org.mockito.ArgumentMatchers.eq(event), anyString());
        verify(clusters, never()).saveAndFlush(any());
        verify(claims, never()).claim(any(), any());
        verify(claims, never()).holder(anyString(), any());
    }

    @Test
    void anEditedClusterThatReportsNoIdIsRefusedBeforeAnythingIsStored() {
        UUID clusterId = UUID.randomUUID();
        ClusterEntity cluster = mock(ClusterEntity.class);
        when(cluster.getName()).thenReturn("orders");
        when(clusters.findById(clusterId)).thenReturn(Optional.of(cluster));
        BrokerSystems systems = mock(BrokerSystems.class);
        when(systems.idOf(clusterId)).thenReturn("kafka");
        when(registrar.system()).thenReturn("kafka");
        when(registrar.edited(any(), any())).thenReturn(new Resolved(null, null));
        when(registrar.auditParams(any())).thenReturn(Map.of());
        ConnectionCheck view = mock(ConnectionCheck.class);
        when(view.failure()).thenReturn(null);
        when(view.clusterId()).thenReturn(null);
        when(registrar.check(any())).thenReturn(new Checked(view, List.of()));
        when(audit.begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(event);
        TransactionTemplate transactions = mock(TransactionTemplate.class);
        SystemRegistration registration = registration(systems, transactions);

        assertThatThrownBy(() ->
                        registration.update(clusterId, new UpdateClusterRequest("orders", null, null, null), () -> {}))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("cluster-identity-unknown"))
                .hasMessageContaining("did not report its id");

        verify(audit).fail(org.mockito.ArgumentMatchers.eq(event), anyString());
        verifyNoInteractions(transactions);
        verify(claims, never()).claim(any(), any());
        verify(claims, never()).holder(anyString(), any());
    }

    private final RahdarBus bus = mock(RahdarBus.class);

    @Test
    void aSavedEditHasEveryReplicaConnectAgainAsTheNewAccount() {
        UUID clusterId = UUID.randomUUID();
        when(clusters.findById(clusterId)).thenReturn(Optional.of(mock(ClusterEntity.class)));
        BrokerSystems systems = mock(BrokerSystems.class);
        when(systems.idOf(clusterId)).thenReturn("kafka");
        when(registrar.system()).thenReturn("kafka");
        when(registrar.edited(any(), any()))
                .thenReturn(new Resolved(kafka("localhost:9092").connection(), null));
        ConnectionCheck view = mock(ConnectionCheck.class);
        when(view.clusterId()).thenReturn("id-1");
        when(registrar.check(any())).thenReturn(new Checked(view, List.of()));
        when(claims.claim(any(), any())).thenReturn(Optional.empty());
        TransactionTemplate transactions = mock(TransactionTemplate.class);
        doAnswer(call -> {
                    call.<Consumer<TransactionStatus>>getArgument(0).accept(mock(TransactionStatus.class));
                    return null;
                })
                .when(transactions)
                .executeWithoutResult(any());

        registration(systems, transactions)
                .update(clusterId, new UpdateClusterRequest(null, null, null, null), () -> {});

        verify(bus).publish(new ReplicaSignal("broker-reread", clusterId.toString()));
    }

    private EndpointPolicy policy = new EndpointPolicy(
            () -> new EndpointPolicy.Rules(List.of(), List.of(), List.of()),
            host -> List.of(InetAddress.getByName(host)));

    private static RegisterClusterRequest kafka(String bootstrap) {
        return new RegisterClusterRequest(
                "kafka",
                null,
                null,
                null,
                false,
                new KafkaConnection(
                        "kafka", List.of(bootstrap), "PLAINTEXT", null, null, null, null, null, null, null));
    }

    private Checked twoOfAPair(String second) {
        ConnectionCheck view = mock(ConnectionCheck.class);
        when(view.failure()).thenReturn(null);
        ConnectionCheck failed = mock(ConnectionCheck.class);
        when(view.withFailure(any())).thenReturn(failed);
        when(failed.failure()).thenReturn(new Failure("two-serving", "More than one node serves.", "Stop one."));
        return new Checked(
                view,
                List.of(
                        new DiscoveredNode("a", "a", List.of(), "ACTIVE", "group-1"),
                        new DiscoveredNode("b", "b", List.of(), second, "group-1"),
                        new DiscoveredNode("c", "c", List.of(), "ACTIVE", null)));
    }

    @Test
    void aCheckThatFindsTwoServingNodesOfOneGroupFails() {
        when(registrar.system()).thenReturn("kafka");
        Checked pair = twoOfAPair("ACTIVE");
        when(registrar.check(any())).thenReturn(pair);
        SystemRegistration registration = registration(mock(BrokerSystems.class), mock(TransactionTemplate.class));

        ConnectionCheck result = registration.check(kafka("h:9092"));

        assertThat(result.failure().cause()).isEqualTo("two-serving");
    }

    @Test
    void aCheckWithOneServingNodePerGroupPasses() {
        when(registrar.system()).thenReturn("kafka");
        Checked pair = twoOfAPair("STANDBY");
        when(registrar.check(any())).thenReturn(pair);
        SystemRegistration registration = registration(mock(BrokerSystems.class), mock(TransactionTemplate.class));

        assertThat(registration.check(kafka("h:9092")).failure()).isNull();
    }

    @Test
    void registeringTwoServingNodesIsRefusedWithItsOwnProblem() {
        when(registrar.system()).thenReturn("kafka");
        when(registrar.defaultName(any())).thenReturn("orders");
        when(registrar.auditParams(any())).thenReturn(Map.of());
        Checked pair = twoOfAPair("ACTIVE");
        when(registrar.check(any())).thenReturn(pair);
        when(audit.begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(event);
        SystemRegistration registration = registration(mock(BrokerSystems.class), mock(TransactionTemplate.class));
        RegisterClusterRequest request = new RegisterClusterRequest(
                "kafka",
                null,
                null,
                null,
                false,
                new KafkaConnection("kafka", List.of("h:9092"), "PLAINTEXT", null, null, null, null, null, null, null));

        assertThatThrownBy(() -> registration.register(request))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("two-serving-nodes"));

        verify(clusters, never()).saveAndFlush(any());
    }

    @Test
    void aClassicCheckWithOneRefusedNodeContactsNothingAndAnswersEndpointRefusedNamingTheField() {
        when(registrar.system()).thenReturn("activemq");
        when(registrar.endpoints(any()))
                .thenReturn(Map.of(
                        "nodes[0].jolokiaUrl", "http://10.0.0.1:8161/api/jolokia",
                        "nodes[1].jolokiaUrl", "http://169.254.169.254:8161/api/jolokia"));
        SystemRegistration registration = registration(mock(BrokerSystems.class), mock(TransactionTemplate.class));
        RegisterClusterRequest request = new RegisterClusterRequest(
                "activemq",
                null,
                null,
                null,
                false,
                new ActiveMqConnection(
                        "activemq",
                        List.of(
                                new ActiveMqNode("a", "tcp://10.0.0.1:61616", "http://10.0.0.1:8161/api/jolokia", null),
                                new ActiveMqNode(
                                        "b", "tcp://10.0.0.2:61616", "http://169.254.169.254:8161/api/jolokia", null)),
                        new ActiveMqCredentials("admin", "pw"),
                        null,
                        null));

        assertThatThrownBy(() -> registration.check(request))
                .isInstanceOfSatisfying(EndpointRefusedException.class, e -> {
                    assertThat(e.field()).isEqualTo("nodes[1].jolokiaUrl");
                    assertThat(e.rule()).isEqualTo("link-local");
                });

        verify(registrar, never()).check(any());
    }

    @Test
    void aCheckOfALinkLocalAddressIsRefusedAndNothingIsContacted() {
        when(registrar.system()).thenReturn("kafka");
        when(registrar.endpoints(any())).thenReturn(Map.of("bootstrapServers[0]", "169.254.169.254:9092"));
        SystemRegistration registration = registration(mock(BrokerSystems.class), mock(TransactionTemplate.class));

        assertThatThrownBy(() -> registration.check(kafka("169.254.169.254:9092")))
                .isInstanceOfSatisfying(EndpointRefusedException.class, e -> {
                    assertThat(e.field()).isEqualTo("bootstrapServers[0]");
                    assertThat(e.rule()).isEqualTo("link-local");
                });

        verify(registrar, never()).check(any());
    }

    @Test
    void aRegistrationAndAnEditOfARefusedAddressAreRefusedBeforeTheCheck() {
        UUID clusterId = UUID.randomUUID();
        ClusterEntity cluster = mock(ClusterEntity.class);
        when(clusters.findById(clusterId)).thenReturn(Optional.of(cluster));
        BrokerSystems systems = mock(BrokerSystems.class);
        when(systems.idOf(clusterId)).thenReturn("kafka");
        when(registrar.system()).thenReturn("kafka");
        when(registrar.endpoints(any())).thenReturn(Map.of("bootstrapServers[0]", "0.0.0.0:9092"));
        when(registrar.edited(any(), any())).thenReturn(new Resolved(null, null));
        SystemRegistration registration = registration(systems, mock(TransactionTemplate.class));

        assertThatThrownBy(() -> registration.register(kafka("0.0.0.0:9092")))
                .isInstanceOfSatisfying(
                        EndpointRefusedException.class,
                        e -> assertThat(e.rule()).isEqualTo("unspecified"));
        UpdateClusterRequest edit = new UpdateClusterRequest("orders", null, null, null);
        assertThatThrownBy(() -> registration.checkUpdate(clusterId, edit))
                .isInstanceOf(EndpointRefusedException.class);
        assertThatThrownBy(() -> registration.update(clusterId, edit, () -> {}))
                .isInstanceOf(EndpointRefusedException.class);

        verify(registrar, never()).check(any());
    }

    private SystemRegistration registration(BrokerSystems systems, TransactionTemplate transactions) {
        return registration(systems, transactions, registrar);
    }

    private SystemRegistration registration(
            BrokerSystems systems, TransactionTemplate transactions, ClusterRegistrar withRegistrar) {
        return new SystemRegistration(
                List.of(withRegistrar),
                systems,
                clusters,
                mock(BrokerNodeRepository.class),
                mock(StoredClusterAccount.class),
                claims,
                audit,
                mock(ActorResolver.class),
                mock(PermissionResolver.class),
                mock(ApplicationEventPublisher.class),
                mock(ClusterEnvironmentIndex.class),
                transactions,
                mock(BrokerGateway.class),
                policy,
                bus);
    }
}
