package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService.ClusterDeleteParams;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService.ClusterUpdateParams;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService.NodeOverrideParams;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService.ClusterAssignParams;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService.EnvironmentCreateParams;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService.EnvironmentDeleteParams;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentService.EnvironmentUpdateParams;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerCredentialEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerCredentialRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.AccountUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.NodeOverrideRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.Credentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ArtemisConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.EnvironmentViews.EnvironmentRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.EnvironmentViews.EnvironmentView;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.Registrations;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

/**
 * The cluster and environment operations through the approval gate (ADR-0179): authorized and validated before they
 * are gated, held without a change, replayed through the same public method, estimated, pinned to the target, and
 * showing their secrets redacted. The gate is a stand-in; the engine's own tests prove what it does with each answer.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class ClusterGateTest extends PostgresIntegrationTest {

    @MockitoBean
    OperationGate gate;

    @Autowired
    EnvironmentService environmentService;

    @Autowired
    ClusterService clusterService;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    EnvironmentRepository environments;

    @Autowired
    GatedOperation<EnvironmentCreateParams> environmentCreateOperation;

    @Autowired
    GatedOperation<EnvironmentUpdateParams> environmentUpdateOperation;

    @Autowired
    GatedOperation<EnvironmentDeleteParams> environmentDeleteOperation;

    @Autowired
    GatedOperation<ClusterAssignParams> clusterAssignEnvironmentOperation;

    @Autowired
    GatedOperation<RegisterClusterRequest> clusterRegisterOperation;

    @Autowired
    GatedOperation<ClusterUpdateParams> clusterUpdateOperation;

    @Autowired
    GatedOperation<ClusterDeleteParams> clusterDeleteOperation;

    @Autowired
    GatedOperation<NodeOverrideParams> clusterNodeOverrideOperation;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    BrokerCredentialRepository credentials;

    @Autowired
    JdbcTemplate jdbc;

    private String name;
    private UUID clusterId;

    @BeforeEach
    void cluster() {
        name = "env-" + UUID.randomUUID().toString().substring(0, 8);
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
        environments.findAll().stream()
                .filter(e -> e.getName().startsWith("env-"))
                .forEach(environments::delete);
    }

    @SuppressWarnings("unchecked")
    private void allows() {
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(1)).get());
    }

    private void holds() {
        doThrow(new OperationHeldException(
                        UUID.randomUUID(), "held", Instant.now().plus(Duration.ofHours(1))))
                .when(gate)
                .run(any(), any());
    }

    private Operation gated() {
        ArgumentCaptor<Operation> operation = ArgumentCaptor.forClass(Operation.class);
        verify(gate).run(operation.capture(), any());
        return operation.getValue();
    }

    private EnvironmentView createdEnvironment() {
        return createdEnvironmentNamed(name);
    }

    private EnvironmentView createdEnvironmentNamed(String called) {
        allows();
        EnvironmentView created = environmentService.create(new EnvironmentRequest(called, "teal", 3));
        Mockito.reset(gate);
        return created;
    }

    // ---- environments --------------------------------------------------------------------------------------

    @Test
    void aHeldEnvironmentCreateChangesNothingAndReplaysOnce() {
        holds();
        EnvironmentRequest request = new EnvironmentRequest(name, "teal", 3);

        assertThatThrownBy(() -> environmentService.create(request)).isInstanceOf(OperationHeldException.class);

        assertThat(environments.existsByName(name)).isFalse();
        assertThat(gated().params()).isEqualTo(new EnvironmentCreateParams(name, "teal", 3));
        Mockito.reset(gate);

        allows();
        environmentCreateOperation.replay(new EnvironmentCreateParams(name, "teal", 3));

        assertThat(environments.findAll().stream().filter(e -> e.getName().equals(name)))
                .hasSize(1);
    }

    @Test
    void aNameInUseIsRefusedBeforeTheGate() {
        createdEnvironment();
        EnvironmentRequest request = new EnvironmentRequest(name, null, 0);

        assertThatThrownBy(() -> environmentService.create(request)).isInstanceOf(ConflictException.class);

        verify(gate, never()).run(any(), any());
    }

    @Test
    void aHeldEnvironmentEditAndDeleteChangeNothing() {
        EnvironmentView env = createdEnvironment();
        holds();
        UUID envId = env.id();
        EnvironmentRequest edit = new EnvironmentRequest(name + "-b", "red", 9);

        assertThatThrownBy(() -> environmentService.update(envId, edit)).isInstanceOf(OperationHeldException.class);
        assertThatThrownBy(() -> environmentService.delete(envId)).isInstanceOf(OperationHeldException.class);

        assertThat(environmentService.list()).anySatisfy(e -> {
            assertThat(e.id()).isEqualTo(env.id());
            assertThat(e.name()).isEqualTo(name);
            assertThat(e.colour()).isEqualTo("teal");
        });
    }

    @Test
    void anApprovedEnvironmentEditAndDeleteReplayThroughThePublicMethods() {
        EnvironmentView env = createdEnvironment();
        allows();

        environmentUpdateOperation.replay(new EnvironmentUpdateParams(env.id(), name + "-b", "red", 9, null));
        assertThat(environmentService.list())
                .anySatisfy(e -> assertThat(e.name()).isEqualTo(name + "-b"));

        environmentDeleteOperation.replay(new EnvironmentDeleteParams(env.id(), null));
        assertThat(environmentService.list())
                .noneSatisfy(e -> assertThat(e.id()).isEqualTo(env.id()));
    }

    @Test
    void anEnvironmentDeleteCountsTheClustersItWouldLeaveAndIsPinnedToTheEnvironment() {
        EnvironmentView env = createdEnvironment();
        allows();
        environmentService.assignCluster(clusterId, env.id());

        Effect effect = environmentDeleteOperation.estimate(new EnvironmentDeleteParams(env.id(), null));

        assertThat(effect.count()).isEqualTo(1);
        assertThat(effect.unit()).isEqualTo("clusters");
        assertThat(environmentDeleteOperation.display(new EnvironmentDeleteParams(env.id(), null)))
                .anySatisfy(row -> assertThat(row.from()).startsWith("c-"));
        environmentService.assignCluster(clusterId, null);
        assertThat(environmentDeleteOperation
                        .estimate(new EnvironmentDeleteParams(env.id(), null))
                        .etag())
                .as("a cluster that left it since is another state")
                .isNotEqualTo(effect.etag());
        assertThat(environmentDeleteOperation.traits(new EnvironmentDeleteParams(env.id(), null)))
                .as("its clusters leave the policies of the environment")
                .isEqualTo(Set.of(Trait.ACCESS_CONTROL, Trait.DESTRUCTIVE, Trait.GATE_INTEGRITY));
    }

    @Test
    void anEnvironmentEditShowsWhatChangesAndIsPinnedToWhatItWas() {
        EnvironmentView env = createdEnvironment();
        allows();
        EnvironmentUpdateParams params = new EnvironmentUpdateParams(env.id(), name + "-b", "red", 9, null);
        String before = environmentUpdateOperation.estimate(params).etag();

        assertThat(environmentUpdateOperation.summary(params)).isEqualTo("Edit environment " + name);
        assertThat(environmentUpdateOperation.display(params))
                .containsExactly(
                        new DisplayRow("Name", name, name + "-b"),
                        new DisplayRow("Colour", "teal", "red"),
                        new DisplayRow("Order", "3", "9"));
        assertThat(environmentUpdateOperation.display(new EnvironmentUpdateParams(env.id(), name, "red", 3, null)))
                .as("what stays as it is is not sent")
                .containsExactly(new DisplayRow("Colour", "teal", "red"));
        environmentService.update(env.id(), new EnvironmentRequest(name, "blue", 3));

        assertThat(environmentUpdateOperation.estimate(params).etag()).isNotEqualTo(before);
    }

    @Test
    void movingAClusterIsPinnedToTheEnvironmentItIsIn() {
        EnvironmentView env = createdEnvironment();
        allows();
        ClusterAssignParams params = new ClusterAssignParams(clusterId, env.id(), null);
        String before = clusterAssignEnvironmentOperation.estimate(params).etag();

        environmentService.assignCluster(clusterId, env.id());

        assertThat(clusterAssignEnvironmentOperation.estimate(params).etag()).isNotEqualTo(before);
    }

    @Test
    void anEnvironmentThatIsGoneCannotBeEstimatedSoARequestForItIsRefusedWhenItWouldRun() {
        EnvironmentView env = createdEnvironment();
        allows();
        environmentService.delete(env.id());

        var params = new EnvironmentDeleteParams(env.id(), null);

        assertThatThrownBy(() -> environmentDeleteOperation.estimate(params)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void movingAClusterIsHeldUnchangedAndReplaysOnce() {
        EnvironmentView env = createdEnvironment();
        holds();
        UUID envId = env.id();

        assertThatThrownBy(() -> environmentService.assignCluster(clusterId, envId))
                .isInstanceOf(OperationHeldException.class);

        assertThat(clusters.findById(clusterId).orElseThrow().getEnvironmentId())
                .isNull();
        assertThat(gated().params())
                .usingRecursiveComparison()
                .ignoringFields("seen")
                .isEqualTo(new ClusterAssignParams(clusterId, env.id(), null));
        Mockito.reset(gate);

        allows();
        clusterAssignEnvironmentOperation.replay(new ClusterAssignParams(clusterId, env.id(), null));

        assertThat(clusters.findById(clusterId).orElseThrow().getEnvironmentId())
                .isEqualTo(env.id());
        assertThat(clusterAssignEnvironmentOperation.scope(new ClusterAssignParams(clusterId, env.id(), null)))
                .isEqualTo(OperationScope.cluster(clusterId, env.id()));
        assertThat(clusterAssignEnvironmentOperation.traits(new ClusterAssignParams(clusterId, env.id(), null)))
                .as("it leaves the policies of the environment it was in")
                .isEqualTo(Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY));
    }

    /** Lets the change through, once {@code meanwhile} has happened. */
    @SuppressWarnings("unchecked")
    private void allowsAfter(Runnable meanwhile) {
        when(gate.run(any(), any())).thenAnswer(call -> {
            meanwhile.run();
            return ((Supplier<Object>) call.getArgument(1)).get();
        });
    }

    @Test
    void whatChangesWhileTheGateDecidesIsNotOverwritten() {
        EnvironmentView env = createdEnvironment();
        UUID envId = env.id();
        EnvironmentRequest edit = new EnvironmentRequest(name + "-b", "red", 9);

        allowsAfter(() -> {
            EnvironmentEntity stored = environments.findById(envId).orElseThrow();
            stored.setColour("blue");
            environments.save(stored);
        });
        assertThatThrownBy(() -> environmentService.update(envId, edit)).isInstanceOf(StalePreviewException.class);
        assertThat(environments.findById(envId).orElseThrow().getColour()).isEqualTo("blue");

        Mockito.reset(gate);
        allowsAfter(() -> {
            ClusterEntity stored = clusters.findById(clusterId).orElseThrow();
            stored.setEnvironmentId(envId);
            clusters.save(stored);
        });
        assertThatThrownBy(() -> environmentService.delete(envId)).isInstanceOf(StalePreviewException.class);
        assertThat(environments.existsById(envId)).isTrue();

        Mockito.reset(gate);
        allowsAfter(() -> {
            ClusterEntity stored = clusters.findById(clusterId).orElseThrow();
            stored.setEnvironmentId(null);
            clusters.save(stored);
        });
        assertThatThrownBy(() -> environmentService.assignCluster(clusterId, envId))
                .isInstanceOf(StalePreviewException.class);
        assertThat(clusters.findById(clusterId).orElseThrow().getEnvironmentId())
                .isNull();
    }

    @Test
    void aConnectionThatChangesWhileTheGateDecidesIsNotOverwritten() {
        UpdateClusterRequest edit = new UpdateClusterRequest("mine-" + name, null, null, null);
        allowsAfter(() -> {
            ClusterEntity stored = clusters.findById(clusterId).orElseThrow();
            stored.edit("theirs-" + name, "moved", "http://{host}:8161/console/jolokia");
            clusters.save(stored);
        });

        assertThatThrownBy(() -> clusterService.updateConnection(clusterId, edit))
                .isInstanceOf(StalePreviewException.class);

        assertThat(clusters.findById(clusterId).orElseThrow().getName()).isEqualTo("theirs-" + name);
    }

    @Test
    void anEditIsPinnedToTheConnectionAndToEachStoredSecret() {
        ClusterUpdateParams rename = new ClusterUpdateParams(
                clusterId, "renamed", null, null, null, null, null, null, false, null, null, null);
        String first = clusterUpdateOperation.estimate(rename).etag();
        credentials.save(new BrokerCredentialEntity(clusterId, "MANAGEMENT", "admin", sealed(1)));
        String withAccount = clusterUpdateOperation.estimate(rename).etag();
        BrokerCredentialEntity stored =
                credentials.findByClusterIdAndKind(clusterId, "MANAGEMENT").orElseThrow();
        stored.replaceSecret("admin", sealed(2));
        credentials.save(stored);

        assertThat(withAccount).isNotEqualTo(first);
        assertThat(clusterUpdateOperation.estimate(rename).etag()).isNotEqualTo(withAccount);
    }

    @Test
    void anEditIsPinnedToTheRegistryAndConnectCredentialsOfAKafkaCluster() {
        UUID kafka = clusters.save(new ClusterEntity("kafka", "k-" + UUID.randomUUID(), null, null))
                .getId();
        jdbc.update("""
                INSERT INTO kafka_connection (bootstrap_servers, security_protocol, registry_kind, registry_url,
                                              registry_secret, connect_url, connect_secret, cluster_id)
                VALUES ('k:9092', 'PLAINTEXT', 'confluent', 'https://registry', ?, 'https://connect', ?, ?)""", sealed(1), sealed(1), kafka);
        try {
            String first = clusterService.connectionState(kafka);
            jdbc.update("UPDATE kafka_connection SET registry_secret = ? WHERE cluster_id = ?", sealed(2), kafka);
            String otherRegistry = clusterService.connectionState(kafka);
            jdbc.update("UPDATE kafka_connection SET connect_secret = ? WHERE cluster_id = ?", sealed(2), kafka);

            assertThat(otherRegistry).isNotEqualTo(first);
            assertThat(clusterService.connectionState(kafka)).isNotIn(first, otherRegistry);
        } finally {
            clusters.deleteById(kafka);
        }
    }

    private static byte[] sealed(int fill) {
        byte[] blob = new byte[96];
        Arrays.fill(blob, (byte) fill);
        return blob;
    }

    @Test
    void anEditShowsEachAddressBesideTheStoredOne() {
        BrokerNodeEntity seeded = BrokerNodeEntity.fromSeed(
                clusterId, "a", "PRIMARY", UUID.randomUUID().toString());
        seeded.attachSeedUrl("http://a:8161/console/jolokia");
        nodes.save(seeded);
        ClusterUpdateParams move = new ClusterUpdateParams(
                clusterId,
                null,
                null,
                List.of("http://b:8161/console/jolokia"),
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null);

        assertThat(clusterUpdateOperation.display(move))
                .contains(
                        new DisplayRow("Seed URLs", "http://a:8161/console/jolokia", "http://b:8161/console/jolokia"));
    }

    @Test
    void aNodeOverrideSaysThatTheStoredAccountIsUsedAtTheNewAddress() {
        BrokerNodeEntity seeded = BrokerNodeEntity.fromSeed(
                clusterId, "a", "PRIMARY", UUID.randomUUID().toString());
        seeded.attachSeedUrl("http://a:8161/console/jolokia");
        UUID nodeId = nodes.save(seeded).getId();
        NodeOverrideParams move =
                new NodeOverrideParams(clusterId, nodeId, "http://elsewhere:8161/console/jolokia", null);
        assertThat(clusterNodeOverrideOperation.estimate(move).detail()).isNull();

        credentials.save(new BrokerCredentialEntity(clusterId, "MANAGEMENT", "admin", sealed(1)));

        assertThat(clusterNodeOverrideOperation.estimate(move).detail())
                .contains("at the new address with the account stored");
        assertThat(clusterNodeOverrideOperation
                        .estimate(new NodeOverrideParams(clusterId, nodeId, "http://a:8161/console/jolokia", null))
                        .detail())
                .isNull();
    }

    // ---- clusters ------------------------------------------------------------------------------------------

    @Test
    void aHeldClusterDeleteLeavesTheClusterAndAnApprovedOneRemovesIt() {
        holds();

        assertThatThrownBy(() -> clusterService.delete(clusterId)).isInstanceOf(OperationHeldException.class);

        assertThat(clusters.existsById(clusterId)).isTrue();
        assertThat(gated().params()).isEqualTo(new ClusterDeleteParams(clusterId));
        Mockito.reset(gate);

        allows();
        clusterDeleteOperation.replay(new ClusterDeleteParams(clusterId));

        assertThat(clusters.existsById(clusterId)).isFalse();
    }

    @Test
    void aClusterDeleteIsAccessControlAndDestructiveAndPinnedToTheClusterAsRegistered() {
        Effect effect = clusterDeleteOperation.estimate(new ClusterDeleteParams(clusterId));

        assertThat(effect.etag()).startsWith(clusterId + "|");
        assertThat(clusterDeleteOperation.traits(new ClusterDeleteParams(clusterId)))
                .as("its brokers can be registered again as a cluster no policy names")
                .isEqualTo(Set.of(Trait.ACCESS_CONTROL, Trait.DESTRUCTIVE, Trait.GATE_INTEGRITY));
        assertThat(clusterDeleteOperation.summary(new ClusterDeleteParams(clusterId)))
                .startsWith("Delete cluster c-");
    }

    @Test
    void aClusterDeletedAfterTheRequestCannotBeEstimatedSoItIsRefusedWhenItWouldRun() {
        clusters.deleteById(clusterId);

        var params = new ClusterDeleteParams(clusterId);

        assertThatThrownBy(() -> clusterDeleteOperation.estimate(params)).isInstanceOf(NotFoundException.class);
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @Test
    void aHeldNodeOverrideLeavesTheNodeAndAnApprovedOneRepointsItOnce() {
        BrokerNodeEntity seeded = BrokerNodeEntity.fromSeed(
                clusterId, "a", "PRIMARY", UUID.randomUUID().toString());
        seeded.attachSeedUrl("http://a:8161/console/jolokia");
        UUID nodeId = nodes.save(seeded).getId();
        NodeOverrideParams params = new NodeOverrideParams(clusterId, nodeId, null, "tcp://10.0.0.7:61616");
        holds();
        NodeOverrideRequest override = new NodeOverrideRequest(null, "tcp://10.0.0.7:61616");

        assertThatThrownBy(() -> clusterService.overrideNodeUrl(clusterId, nodeId, override))
                .isInstanceOf(OperationHeldException.class);

        assertThat(nodes.findById(nodeId).orElseThrow().getDataUrl()).isNotEqualTo("tcp://10.0.0.7:61616");
        assertThat(gated().params()).isEqualTo(params);
        assertThat(clusterNodeOverrideOperation.traits(params))
                .isEqualTo(Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY));
        assertThat(clusterNodeOverrideOperation.display(params))
                .contains(new DisplayRow("Data URL", seeded.getDataUrl(), "tcp://10.0.0.7:61616"));
        String before = clusterNodeOverrideOperation.estimate(params).etag();
        Mockito.reset(gate);

        allows();
        clusterNodeOverrideOperation.replay(params);

        assertThat(nodes.findById(nodeId).orElseThrow().getDataUrl()).isEqualTo("tcp://10.0.0.7:61616");
        assertThat(clusterNodeOverrideOperation.estimate(params).etag())
                .as("a node pointed elsewhere since the request is a different target")
                .isNotEqualTo(before);
        verify(gate).run(any(), any());
    }

    @Test
    void aRegistrationShowsItsAccountsWithoutTheirPasswords() {
        var request = Registrations.artemis(
                List.of("http://a:8161/console/jolokia"),
                "prod-eu",
                null,
                new Credentials("admin", "s3cret-management"),
                new Credentials("core", "s3cret-core"),
                null,
                null,
                null,
                true);

        List<DisplayRow> rows = clusterRegisterOperation.display(request);

        assertThat(rows.toString()).contains("admin", "core").doesNotContain("s3cret");
        assertThat(clusterRegisterOperation.redactedPaths())
                .containsExactlyInAnyOrder(
                        "/connection/credentials/password",
                        "/connection/credentials/token",
                        "/connection/credentials/oauth/clientSecret",
                        "/connection/credentials/oauth/tokenUrl",
                        "/connection/coreCredentials/password",
                        "/connection/registryCredentials",
                        "/connection/connectCredentials",
                        "/connection/seedUrls",
                        "/connection/managementUrlPattern",
                        "/connection/bootstrapServers",
                        "/connection/registryUrl",
                        "/connection/connectUrl",
                        "/connection/managementUrls",
                        "/connection/amqpEndpoints",
                        "/connection/nodes");
        assertThat(clusterRegisterOperation.summary(request)).isEqualTo("Register cluster prod-eu");
        assertThat(clusterRegisterOperation.summary(Registrations.artemis(
                        List.of("http://ops:exa^mple@artemis_1:8161/jolokia"),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        true)))
                .as("without a name it is named after its address, which may have an account in it")
                .isEqualTo("Register cluster http://artemis_1:8161/jolokia");
        assertThat(clusterRegisterOperation.traits(request)).isEqualTo(Set.of(Trait.ACCESS_CONTROL));
        assertThat(clusterRegisterOperation.estimate(request).etag())
                .as("the addresses it goes to, which the key does not spell out")
                .matches("[0-9a-f]{64}");
    }

    @Test
    void aHeldRegistrationIsTheRequestItselfAndAnInvalidOneIsRefusedBeforeTheGate() {
        holds();
        var request = Registrations.artemis(
                List.of("http://a:8161/console/jolokia"),
                "prod-eu",
                null,
                null,
                null,
                null,
                null,
                UUID.randomUUID(),
                null);

        assertThatThrownBy(() -> clusterService.register(request)).isInstanceOf(NotFoundException.class);

        verify(gate, never()).run(any(), any());
    }

    @Test
    void aConnectionEditRoundTripsItsClearedCoreAccountAndRedactsBothPasswords() {
        var request = new UpdateClusterRequest(
                "renamed",
                null,
                null,
                new ArtemisConnectionUpdate(
                        ArtemisModule.SYSTEM,
                        List.of("http://a:8161/console/jolokia"),
                        null,
                        null,
                        new AccountUpdate("admin", "s3cret"),
                        AccountUpdate.CLEAR));
        ClusterUpdateParams params = new ClusterUpdateParams(
                clusterId,
                request.name(),
                request.description(),
                request.seedUrls(),
                request.managementUrlPattern(),
                request.tlsBundle(),
                request.management(),
                null,
                true,
                null,
                null,
                clusterService.connectionState(clusterId));

        ClusterUpdateParams back =
                JsonMapper.builder().build().readValue(CanonicalJson.write(params), ClusterUpdateParams.class);

        assertThat(back).isEqualTo(params);
        assertThat(back.toRequest().core()).isSameAs(AccountUpdate.CLEAR);
        assertThat(clusterUpdateOperation.redactedPaths())
                .containsExactlyInAnyOrder(
                        "/management/password",
                        "/core/password",
                        "/connection/management/password",
                        "/connection/core/password",
                        "/connection/credentials/password",
                        "/connection/credentials/token",
                        "/connection/credentials/oauth/clientSecret",
                        "/connection/credentials/oauth/tokenUrl",
                        "/connection/registryCredentials",
                        "/connection/connectCredentials",
                        "/seedUrls",
                        "/managementUrlPattern",
                        "/connection/seedUrls",
                        "/connection/managementUrlPattern",
                        "/connection/bootstrapServers",
                        "/connection/registryUrl",
                        "/connection/connectUrl",
                        "/connection/managementUrls",
                        "/connection/amqpEndpoints",
                        "/connection/nodes");
        assertThat(clusterUpdateOperation.display(params).toString())
                .doesNotContain("s3cret")
                .contains("cleared");
        assertThat(clusterUpdateOperation.traits(params))
                .as("it names an address")
                .isEqualTo(Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY));
    }

    private Set<Trait> traitsOfEdit(String newName, List<String> seedUrls, UUID environmentId) {
        return clusterUpdateOperation.traits(new ClusterUpdateParams(
                clusterId, newName, null, seedUrls, null, null, null, null, false, null, environmentId, null));
    }

    @Test
    void anEditThatMovesTheClusterOrItsAddressCouldTakeItOutOfAPolicysReachAndANewNameCouldNot() {
        EnvironmentView env = createdEnvironment();
        EnvironmentView other = createdEnvironmentNamed(name + "-other");
        allows();
        environmentService.assignCluster(clusterId, env.id());
        Set<Trait> outOfReach = Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);

        assertThat(traitsOfEdit("renamed", null, null)).isEqualTo(Set.of(Trait.ACCESS_CONTROL));
        assertThat(traitsOfEdit(null, null, env.id())).as("where it is").isEqualTo(Set.of(Trait.ACCESS_CONTROL));
        assertThat(traitsOfEdit(null, null, other.id())).isEqualTo(outOfReach);
        assertThat(traitsOfEdit(null, List.of("http://b:8161/console/jolokia"), null))
                .isEqualTo(outOfReach);
    }
}
