package io.github.sudoitir.rahdar.feature.resources;

import static io.github.sudoitir.rahdar.support.Targets.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.resources.ConnectionControlService.CloseResult;
import io.github.sudoitir.rahdar.feature.resources.ConnectionControlService.ConnectionCloseParams;
import io.github.sudoitir.rahdar.feature.resources.ConnectionOperations.ConnectionSnapshot;
import io.github.sudoitir.rahdar.feature.resources.ResourcePublishedOperations.ConnectionCloseInput;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventEntity;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
import io.github.sudoitir.rahdar.platform.broker.BrokerTarget;
import io.github.sudoitir.rahdar.platform.broker.BulkCapExceededException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeOutcome;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeStatus;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets.Target;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity.HaObservation;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.OperationRecords;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.Targets;
import io.github.sudoitir.rahdar.support.Unanswered;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The close contract (ADR-0057): what is read before a close, what a vanished
 * target reports, and what the audit row carries afterwards.
 *
 * <p>The broker layer is mocked. What is under test is the service — the
 * pre-close read, the already-gone verdict, the cap on the address-scoped fan-out
 * and the audit row — not Jolokia, which {@code ConnectionOperations} owns.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class ConnectionControlServiceTest extends PostgresIntegrationTest {

    private static final String LIVE_URL = "http://live:8161/console/jolokia";
    private static final String DEAD_URL = "http://dead:8161/console/jolokia";
    private static final String CONNECTION = "a3f1c9de";

    @Autowired
    ConnectionControlService control;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    AuditEventRepository auditEvents;

    @Autowired
    SettingsService settings;

    @MockitoBean
    BrokerConnections connections;

    @MockitoBean
    BrokerGateway gateway;

    @MockitoBean
    ConnectionOperations ops;

    private UUID clusterId;
    private UUID liveId;
    private UUID deadId;
    private BrokerTarget client;

    @BeforeEach
    void setUp() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        liveId = node("live", LIVE_URL, true);
        deadId = node("dead", DEAD_URL, false);

        client = Targets.target();
        when(gateway.node(eq(clusterId), any(UUID.class))).thenReturn(client);
    }

    private UUID node(String name, String url, boolean active) {
        BrokerNodeEntity n = BrokerNodeEntity.fromSeed(
                clusterId, name, "PRIMARY", UUID.randomUUID().toString());
        n.attachSeedUrl(url);
        n.applyHaState(new HaObservation(active, "STARTED", "PRIMARY", null, "2.56.0", null), 1L, Instant.now());
        return nodes.save(n).getId();
    }

    @AfterEach
    void cleanUp() {
        if (clusterId != null) {
            clusters.deleteById(clusterId);
        }
    }

    private static final ResourceId CONNECTION_ID = id("artemis.connection", CONNECTION);

    private static ConnectionSnapshot snapshot() {
        return new ConnectionSnapshot(CONNECTION, "orders-worker-7", "10.4.2.9:53160", "apps", "CORE", 2, 3, 41L);
    }

    // ---- close by id -----------------------------------------------------

    @Test
    void closesTheConnectionOnTheNamedNodeAndReportsItApplied() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());
        when(ops.close(client, CONNECTION_ID)).thenReturn(true);

        CloseResult result = ok(control.closeConnection(clusterId, liveId, CONNECTION, false));

        assertThat(result.outcome().nodes()).singleElement().satisfies(n -> {
            assertThat(n.nodeId()).isEqualTo(liveId);
            assertThat(n.status()).isEqualTo(NodeStatus.APPLIED);
        });
        assertThat(result.target().clientId()).isEqualTo("orders-worker-7");
        // A close by id is not a fan-out: the other node is never asked.
        verify(gateway, never()).node(clusterId, deadId);
    }

    @Test
    void aPreviewReadsTheTargetAndClosesNothing() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());

        CloseResult result = ok(control.closeConnection(clusterId, liveId, CONNECTION, true));

        assertThat(result.outcome().dryRun()).isTrue();
        assertThat(result.outcome().nodes().get(0).status()).isEqualTo(NodeStatus.WOULD_APPLY);
        assertThat(result.target().messagesInTransit()).isEqualTo(41L);
        verify(ops, never()).close(any(), any());
    }

    /** D2: the requested state — that connection is not open — holds. Not an error. */
    @Test
    void aConnectionThatHasAlreadyGoneIsASuccess() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(null);

        CloseResult result = ok(control.closeConnection(clusterId, liveId, CONNECTION, false));

        assertThat(result.outcome().nodes().get(0).status()).isEqualTo(NodeStatus.ALREADY);
        assertThat(result.outcome().anyFailed()).isFalse();
        assertThat(result.target()).isNull();
        assertThat(latestAudit().getOutcome()).isEqualTo("SUCCESS");
        verify(ops, never()).close(any(), any());
    }

    /**
     * The broker answers {@code false} for an id it no longer has, without an
     * error — so a connection that vanished between the read and the close is
     * still reported as already gone rather than as a failure.
     */
    @Test
    void aConnectionThatVanishesBetweenTheReadAndTheCloseIsAlreadyGone() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());
        when(ops.close(client, CONNECTION_ID)).thenReturn(false);

        CloseResult result = ok(control.closeConnection(clusterId, liveId, CONNECTION, false));

        assertThat(result.outcome().nodes().get(0).status()).isEqualTo(NodeStatus.ALREADY);
        assertThat(result.outcome().anyFailed()).isFalse();
    }

    /** D3: after the close the id resolves to nothing, so the row has to name the application. */
    @Test
    void theAuditRowCarriesTheIdentityReadImmediatelyBeforeTheClose() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());
        when(ops.close(client, CONNECTION_ID)).thenReturn(true);

        control.closeConnection(clusterId, liveId, CONNECTION, false);

        AuditEventEntity event = latestAudit();
        assertThat(event.getAction()).isEqualTo("CLOSE_CONNECTION");
        assertThat(event.getNodeId()).isEqualTo(liveId);
        assertThat(event.getOutcomeDetail())
                .contains("orders-worker-7")
                .contains("10.4.2.9:53160")
                .contains("apps");
    }

    /** A session is closed through the connection the broker says it belongs to, never a client-supplied one. */
    @Test
    void closingASessionUsesTheConnectionTheBrokerReportsForIt() {
        when(ops.readSession(client, "sess-1"))
                .thenReturn(new ConnectionSnapshot(CONNECTION, "orders-worker-7", null, "apps", null, 1, 2, 7L));
        when(ops.close(client, id("artemis.session", "sess-1"))).thenReturn(true);

        CloseResult result = ok(control.closeSession(clusterId, liveId, "sess-1", false));

        assertThat(result.outcome().nodes().get(0).status()).isEqualTo(NodeStatus.APPLIED);
        verify(ops).close(client, id("artemis.session", "sess-1"));
    }

    /** A consumer row names its session, so the connection is walked to, not guessed. */
    @Test
    void closingAConsumerWalksToItsConnectionAndClosesThat() {
        when(ops.sessionOfConsumer(client, "1849")).thenReturn("sess-1");
        when(ops.connectionOfSession(client, "sess-1")).thenReturn(CONNECTION);
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());
        when(ops.close(client, CONNECTION_ID)).thenReturn(true);

        CloseResult result = ok(control.closeConsumerConnection(clusterId, liveId, "1849", false));

        assertThat(result.outcome().nodes().get(0).status()).isEqualTo(NodeStatus.APPLIED);
        verify(ops).close(client, CONNECTION_ID);
    }

    /**
     * A preview of a target that has already gone must not also claim it "would
     * apply": the two statements reach the same screen, and the MCP result carries
     * both in one object.
     */
    @Test
    void aPreviewOfAnAlreadyGoneTargetReportsItGoneRatherThanWouldApply() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(null);

        CloseResult result = ok(control.closeConnection(clusterId, liveId, CONNECTION, true));

        assertThat(result.outcome().dryRun()).isTrue();
        assertThat(result.outcome().nodes().get(0).status()).isEqualTo(NodeStatus.ALREADY);
    }

    @Test
    void aNodeThatIsNotPartOfTheClusterIsNotFound() {
        UUID unknownNode = UUID.randomUUID();
        assertThatThrownBy(() -> control.closeConnection(clusterId, unknownNode, CONNECTION, false))
                .isInstanceOf(NotFoundException.class);
    }

    /**
     * A session row carries no remote address and, for a CORE client, usually a
     * blank client id — so the identity has to come from its connection. Without
     * it the confirmation token falls through to the opaque connection id, which
     * ADR-0057 D3 exists to prevent.
     */
    @Test
    void aSessionCloseNeverConfirmsAgainstTheOpaqueConnectionId() {
        when(ops.readSession(client, "sess-1"))
                .thenReturn(new ConnectionSnapshot(CONNECTION, "", "10.4.2.9:53160", "apps", "CORE", 1, 2, 7L));

        CloseResult result = ok(control.closeSession(clusterId, liveId, "sess-1", true));

        assertThat(result.target().label()).isEqualTo("10.4.2.9:53160").isNotEqualTo(CONNECTION);
    }

    // ---- address-scoped close --------------------------------------------

    @Test
    void anAddressPreviewCountsPerNodeAndClosesNothing() {
        when(ops.countConsumersForAddress(client, "orders")).thenReturn(4L);

        CloseResult result = ok(control.closeAddressConsumers(clusterId, "orders", true, false));

        assertThat(result.outcome().dryRun()).isTrue();
        assertThat(result.outcome().totalAffected()).isEqualTo(4);
        assertThat(statusOf(result, liveId)).isEqualTo(NodeStatus.WOULD_APPLY);
        // The node that is not live never received the command, so it is skipped.
        assertThat(statusOf(result, deadId)).isEqualTo(NodeStatus.SKIPPED_NOT_LIVE);
        verify(ops, never()).close(any(), any());
    }

    @Test
    void anAddressCloseOverTheCapIsRefusedUntilOverridden() {
        long cap = settings.intValue(BrokerSettings.BULK_CAP);
        when(ops.countConsumersForAddress(client, "orders")).thenReturn(cap + 1);

        assertThatThrownBy(() -> control.closeAddressConsumers(clusterId, "orders", false, false))
                .isInstanceOf(BulkCapExceededException.class);
        verify(ops, never()).close(any(), any());

        when(ops.close(client, id("artemis.address", "orders"))).thenReturn(true);
        CloseResult result = ok(control.closeAddressConsumers(clusterId, "orders", false, true));
        assertThat(statusOf(result, liveId)).isEqualTo(NodeStatus.APPLIED);
    }

    @Test
    void anAddressWithNoConsumersOnANodeReportsThatNodeAsAlready() {
        when(ops.countConsumersForAddress(client, "orders")).thenReturn(0L);
        when(ops.close(client, id("artemis.address", "orders"))).thenReturn(false);

        CloseResult result = ok(control.closeAddressConsumers(clusterId, "orders", false, false));

        assertThat(statusOf(result, liveId)).isEqualTo(NodeStatus.ALREADY);
        assertThat(result.outcome().anyFailed()).isFalse();
    }

    /**
     * A node that could not be counted makes the total a floor, not a figure.
     * Passing the cap on the nodes that happened to answer would wave through
     * exactly the close whose blast radius is unknown.
     */
    @Test
    void anEstimateNoNodeCouldCompleteStillDemandsTheOverride() {
        BrokerTarget mute = Targets.target();
        when(gateway.node(eq(clusterId), any(UUID.class))).thenReturn(mute);
        when(ops.countConsumersForAddress(mute, "orders"))
                .thenThrow(new BrokerConnectionException(
                        BrokerConnectionException.Kind.UNREACHABLE, "node did not answer"));

        // Well under the cap on the nodes that answered — which is nothing at all here.
        CloseResult preview = ok(control.closeAddressConsumers(clusterId, "orders", true, false));
        assertThat(preview.outcome().overCap()).isTrue();
        assertThat(preview.outcome().nodes().stream().map(NodeOutcome::error))
                .anySatisfy(e -> assertThat(e).contains("consumer count is unknown"));

        assertThatThrownBy(() -> control.closeAddressConsumers(clusterId, "orders", false, false))
                .isInstanceOf(BulkCapExceededException.class);
        verify(ops, never()).close(any(), any());
    }

    // ---- the approval gate -----------------------------------------------

    @Autowired
    List<GatedOperation<?>> operations;

    @Autowired
    JdbcTemplate jdbc;

    private ConnectionCloseParams connection(String client) {
        return new ConnectionCloseParams(
                clusterId, liveId, ConnectionCloseKind.CONNECTION, CONNECTION, client, "apps", false);
    }

    private ConnectionCloseParams destination() {
        return new ConnectionCloseParams(clusterId, null, ConnectionCloseKind.DESTINATION, "orders", null, null, false);
    }

    @Test
    void aCloseIsRecordedOnceNamingTheClientAndAPreviewIsNot() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());
        when(ops.close(client, CONNECTION_ID)).thenReturn(true);

        control.closeConnection(clusterId, liveId, CONNECTION, true);
        assertThat(OperationRecords.of(jdbc, clusterId)).isEmpty();

        control.closeConnection(clusterId, liveId, CONNECTION, false);
        assertThat(OperationRecords.of(jdbc, clusterId)).containsExactly("connection.close SUCCEEDED");
        assertThat(jdbc.queryForObject(
                        "SELECT summary FROM operation_run WHERE cluster_id = ?", String.class, clusterId))
                .startsWith("Close the connection of orders-worker-7 on c-");
    }

    @Test
    void aCloseANodeDidNotAnswerIsRecordedAsFailed() {
        when(ops.readConnection(client, CONNECTION))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "no answer"));

        assertThat(control.closeConnection(clusterId, liveId, CONNECTION, false))
                .isInstanceOf(Attempt.Failed.class);

        assertThat(OperationRecords.of(jdbc, clusterId)).containsExactly("connection.close FAILED");
    }

    @Test
    void closingTheConsumersOfADestinationIsPartialWhenOneNodeRefuses() {
        UUID secondId = node("live-2", "http://live2:8161/console/jolokia", true);
        BrokerTarget second = Targets.target();
        when(gateway.node(clusterId, secondId)).thenReturn(second);
        when(ops.countConsumersForAddress(any(), eq("orders"))).thenReturn(2L);
        when(ops.close(client, id("artemis.address", "orders"))).thenReturn(true);
        when(ops.close(second, id("artemis.address", "orders")))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "no answer"));

        control.closeAddressConsumers(clusterId, "orders", false, false);

        assertThat(OperationRecords.of(jdbc, clusterId)).containsExactly("connection.close PARTIAL");
    }

    @Test
    void aCloseWithoutThePermissionIsNeitherRecordedNorEstimated() {
        OperationRecords.signInWithoutGrants();
        ConnectionCloseParams params = connection("orders-worker-7");

        assertThatThrownBy(() -> control.closeConnection(clusterId, liveId, CONNECTION, false))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> control.close(params)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> OperationRecords.estimate(operations, params)).isInstanceOf(NotFoundException.class);

        assertThat(OperationRecords.of(jdbc, clusterId)).isEmpty();
        verify(ops, never()).close(any(), any());
    }

    @Test
    void anIdThatWasReissuedOrIsGoneHasAnotherStateKeyAndTrafficDoesNotChangeIt() {
        ConnectionCloseParams params = connection("orders-worker-7");
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());
        String asked = OperationRecords.estimate(operations, params).etag();

        when(ops.readConnection(client, CONNECTION))
                .thenReturn(new ConnectionSnapshot(
                        CONNECTION, "orders-worker-7", "10.4.2.9:53160", "apps", "CORE", 2, 3, 900L));
        assertThat(OperationRecords.estimate(operations, params).etag()).isEqualTo(asked);

        when(ops.readConnection(client, CONNECTION))
                .thenReturn(new ConnectionSnapshot(CONNECTION, "billing", "10.4.2.7:1", "apps", "CORE", 2, 3, 41L));
        assertThat(OperationRecords.estimate(operations, params).etag()).isNotEqualTo(asked);

        when(ops.readConnection(client, CONNECTION)).thenReturn(null);
        assertThat(OperationRecords.estimate(operations, params)).satisfies(gone -> {
            assertThat(gone.count()).isZero();
            assertThat(gone.etag()).isNotEqualTo(asked);
        });
    }

    @Test
    void closingADestinationsConsumersIsBulkAndKeyedToHowManyThereAre() {
        when(ops.countConsumersForAddress(client, "orders")).thenReturn(4L);
        Effect asked = OperationRecords.estimate(operations, destination());
        when(ops.countConsumersForAddress(client, "orders")).thenReturn(40L);

        assertThat(asked.count()).isEqualTo(4);
        assertThat(OperationRecords.estimate(operations, destination()).etag()).isNotEqualTo(asked.etag());
        @SuppressWarnings("unchecked")
        var operation = (GatedOperation<ConnectionCloseParams>) OperationRecords.operationOf(operations, destination());
        assertThat(operation.traits(destination())).containsExactlyInAnyOrder(Trait.DESTRUCTIVE, Trait.BULK);
        assertThat(operation.traits(connection(null))).containsExactly(Trait.DESTRUCTIVE);
    }

    @Test
    void byItsTypeACloseNamesTheNodeAndWhomItDisconnects() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());
        ResourceTargets targets = mock(ResourceTargets.class);
        when(targets.require(eq(clusterId), any(), any(), any(ResourceClass[].class)))
                .thenReturn(new Target(CONNECTION_ID, ResourceClass.CONNECTION));
        var close = new ResourcePublishedOperations()
                .publishedConnectionClose(control, targets, mock(ClusterFeatureGuard.class));
        var input = new ConnectionCloseInput(clusterId, "artemis.connection", CONNECTION, liveId, null);
        var nowhere = new ConnectionCloseInput(clusterId, "artemis.connection", CONNECTION, null, null);

        assertThat(close.resolve(input)).isEqualTo(connection("orders-worker-7"));
        assertThatThrownBy(() -> close.resolve(nowhere)).hasMessageContaining("nodeId");
    }

    // ---- helpers ---------------------------------------------------------

    private static CloseResult ok(Attempt<CloseResult> attempt) {
        return ((Attempt.Ok<CloseResult>) attempt).value();
    }

    private static NodeStatus statusOf(CloseResult result, UUID nodeId) {
        return result.outcome().nodes().stream()
                .filter(n -> n.nodeId().equals(nodeId))
                .findFirst()
                .orElseThrow()
                .status();
    }

    private AuditEventEntity latestAudit() {
        return auditEvents.findAll().stream()
                .filter(e -> clusterId.equals(e.getClusterId()))
                .max(Comparator.comparing(AuditEventEntity::getId))
                .orElseThrow();
    }

    @Test
    void aCloseTheBrokerDidNotConfirmIsInDoubt() {
        when(ops.readConnection(client, CONNECTION)).thenReturn(snapshot());
        when(ops.close(client, CONNECTION_ID)).thenThrow(Unanswered.change());

        CloseResult result = ok(control.closeConnection(clusterId, liveId, CONNECTION, false));

        assertThat(result.outcome().nodes().getFirst().status()).isEqualTo(NodeStatus.IN_DOUBT);
        assertThat(latestAudit().getOutcome()).isEqualTo("IN_DOUBT");
        assertThat(latestAudit().getError()).contains(Unanswered.ADVICE);
    }
}
