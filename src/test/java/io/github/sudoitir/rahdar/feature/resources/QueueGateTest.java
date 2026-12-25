package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.AddressDeleteParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.QueueDeleteParams;
import io.github.sudoitir.rahdar.feature.resources.QueueLifecycleService.Reach;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerTarget;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity.HaObservation;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.Targets;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Queue and address deletes through the approval gate (ADR-0179): authorized first, a dry run never gated, a real run
 * gated as {@code subscription.delete} or {@code destination.delete}, held without a broker call, estimated from the scrape and
 * pinned to the queue's identity. The gate is a stand-in; the engine's own tests prove what it does with each answer.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class QueueGateTest extends PostgresIntegrationTest {

    private static final String QUEUE = "orders";

    @Autowired
    QueueLifecycleService lifecycle;

    @Autowired
    GatedOperation<QueueDeleteParams> queueDeleteOperation;

    @Autowired
    GatedOperation<AddressDeleteParams> addressDeleteOperation;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    QueueSnapshotUpsert upsert;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    OperationGate gate;

    @MockitoBean
    BrokerConnections connections;

    @MockitoBean
    ArtemisNodes artemisNodes;

    @MockitoBean
    BrokerGateway gateway;

    @MockitoBean
    BrokerMessages messages;

    @MockitoBean
    DeclaredDiverts declaredDiverts;

    @MockitoBean
    CaptureTaps captureTaps;

    private UUID clusterId;
    private UUID nodeId;
    private BrokerTarget target;

    @BeforeEach
    void seed() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(
                clusterId, "live", "PRIMARY", UUID.randomUUID().toString());
        node.attachSeedUrl("http://live:8161/console/jolokia");
        node.applyHaState(new HaObservation(true, "STARTED", "PRIMARY", null, "2.44.0", null), 1L, Instant.now());
        nodeId = nodes.save(node).getId();
        target = Targets.target();
        when(gateway.node(any(UUID.class), any(UUID.class))).thenReturn(target);
        // No node has a queue the scrape does not show.
        when(gateway.cluster(clusterId)).thenReturn(target.connection());
        upsert.upsertBatch(List.of(new QueueRow(
                clusterId,
                nodeId,
                "orders.addr",
                QUEUE,
                "ANYCAST",
                true,
                5L,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                "artemis.queue",
                Map.of())));
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private void holds() {
        doThrow(new OperationHeldException(
                        UUID.randomUUID(), "Delete queue orders", Instant.now().plus(Duration.ofHours(1))))
                .when(gate)
                .run(any(), any());
    }

    @Test
    void aDryRunIsNeverGated() {
        lifecycle.deleteQueue(clusterId, QUEUE, true, false, false);
        lifecycle.deleteAddress(clusterId, "orders.addr", true);

        verify(gate, never()).run(any(), any());
    }

    @Test
    void aRealQueueDeletePassesTheGateWithItsParameters() {
        holds();

        assertThatThrownBy(() -> lifecycle.deleteQueue(clusterId, QUEUE, false, true, true))
                .isInstanceOf(OperationHeldException.class);

        ArgumentCaptor<Operation> operation = ArgumentCaptor.forClass(Operation.class);
        verify(gate).run(operation.capture(), any());
        assertThat(operation.getValue().params()).isEqualTo(new QueueDeleteParams(clusterId, QUEUE, null, true, true));
    }

    @Test
    void aHeldQueueDeleteTouchesNoBroker() {
        holds();

        assertThatThrownBy(() -> lifecycle.deleteQueue(clusterId, QUEUE, false, false, false))
                .isInstanceOf(OperationHeldException.class);

        verify(Targets.operations(target), never()).execute(any(), any(), any());
    }

    @Test
    void aRealAddressDeletePassesTheGateWithItsParameters() {
        holds();

        assertThatThrownBy(() -> lifecycle.deleteAddress(clusterId, "orders.addr", false))
                .isInstanceOf(OperationHeldException.class);

        ArgumentCaptor<Operation> operation = ArgumentCaptor.forClass(Operation.class);
        verify(gate).run(operation.capture(), any());
        assertThat(operation.getValue().params()).isEqualTo(new AddressDeleteParams(clusterId, "orders.addr", null));
    }

    @Test
    void aQueueDeleteIsEstimatedFromTheScrapeAndPinnedToTheQueuesIdentity() {
        when(messages.identity(clusterId, QUEUE)).thenReturn("etag-1");
        assertThat(lifecycle.reachOfQueueDelete(clusterId, QUEUE)).isEqualTo(new Reach(5, "etag-1"));

        Effect effect = queueDeleteOperation.estimate(new QueueDeleteParams(clusterId, QUEUE, null, false, false));

        assertThat(effect)
                .isEqualTo(new Effect(5, "messages", "etag-1", "Its 5 messages will be deleted with it, for good."));
        assertThat(queueDeleteOperation.traits(new QueueDeleteParams(clusterId, QUEUE, null, false, false)))
                .isEqualTo(Set.of(Trait.DESTRUCTIVE));
    }

    @Test
    void aQueueWithANodeWhoseCountIsMissingIsOfUnknownSizeAndNotOfTheOthersSize() {
        BrokerNodeEntity silent = BrokerNodeEntity.fromSeed(
                clusterId, "silent", "PRIMARY", UUID.randomUUID().toString());
        silent.attachSeedUrl("http://silent:8161/console/jolokia");
        silent.applyHaState(new HaObservation(true, "STARTED", "PRIMARY", null, "2.44.0", null), 1L, Instant.now());
        upsert.upsertBatch(List.of(new QueueRow(
                clusterId,
                nodes.save(silent).getId(),
                "orders.addr",
                QUEUE,
                "ANYCAST",
                true,
                null,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                "artemis.queue",
                Map.of())));
        when(messages.identity(clusterId, QUEUE)).thenReturn("etag-1");

        Effect effect = queueDeleteOperation.estimate(new QueueDeleteParams(clusterId, QUEUE, null, false, false));

        assertThat(effect.count()).isZero();
        assertThat(effect.detail()).contains("not known");
    }

    @Test
    void aQueueRecreatedAfterTheRequestHasAnotherStateKey() {
        when(messages.identity(clusterId, QUEUE)).thenReturn("etag-1", "etag-2");
        String asked = queueDeleteOperation
                .estimate(new QueueDeleteParams(clusterId, QUEUE, null, false, false))
                .etag();

        String now = queueDeleteOperation
                .estimate(new QueueDeleteParams(clusterId, QUEUE, null, false, false))
                .etag();

        assertThat(now).isNotEqualTo(asked);
    }

    @Test
    void aQueueThatIsGoneCannotBeEstimated() {
        QueueDeleteParams params = new QueueDeleteParams(clusterId, "gone", null, false, false);

        assertThatThrownBy(() -> queueDeleteOperation.estimate(params)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theOperatorReadsTheClusterByNameAndWhatIsDeleted() {
        assertThat(queueDeleteOperation.summary(new QueueDeleteParams(clusterId, QUEUE, null, false, false)))
                .startsWith("Delete queue orders on c-");
        assertThat(addressDeleteOperation.summary(new AddressDeleteParams(clusterId, "orders.addr", null)))
                .startsWith("Delete address orders.addr on c-");
    }

    @Test
    void aReplayThatFailedOnANodeFailsTheRequest() {
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        when(Targets.operations(target).execute(any(), any(), any()))
                .thenThrow(Targets.failure(ErrorReasons.HAS_CHILDREN, Map.of(), "bound"));

        AddressDeleteParams params = new AddressDeleteParams(clusterId, "orders.addr", null);

        assertThatThrownBy(() -> addressDeleteOperation.replay(params))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed on");
    }
}
