package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerSystem;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.messaging.BulkOutcome;
import io.github.sudoitir.openbroker.messaging.MessageAction;
import io.github.sudoitir.openbroker.messaging.MessageFilter;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BulkResult;
import io.github.sudoitir.rahdar.platform.broker.RahdarNames;
import io.github.sudoitir.rahdar.platform.broker.TransferStaging.TransferSource;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** A selection is staged by moving ids in bounded batches, because Classic's move-matching takes no maximum. */
class ActiveMqTransferStagingTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    private static final UUID NODE = UUID.fromString("00000000-0000-0000-0000-0000000000f2");
    private static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-0000000000f3");
    private static final String STAGING = RahdarNames.stagingQueue(RUN);
    private static final Instant T0 = Instant.parse("2026-12-16T12:00:00Z");
    private static final TransferSource SOURCE = new TransferSource("orders", "orders", "ANYCAST");

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final ClusterConnection connection = mock(ClusterConnection.class);
    private final Resources resources = mock(Resources.class);
    private final ActiveMqTransferStaging staging = new ActiveMqTransferStaging(gateway, messages);

    private static ResourceId queue(String name) {
        return new ResourceId(ActiveMqKinds.QUEUE, ResourcePath.of(name));
    }

    private static List<String> ids(int count) {
        return IntStream.range(0, count).mapToObj(i -> "ID:" + i).toList();
    }

    private void moves() {
        when(messages.queueId(eq(CLUSTER), any())).thenAnswer(call -> queue(call.getArgument(1)));
    }

    private void queueExists(boolean exists) {
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.resources()).thenReturn(resources);
        Resource held = mock(Resource.class);
        when(held.id()).thenReturn(queue(STAGING));
        when(resources.read(any(ResourceQuery.class)))
                .thenReturn(Partial.complete(
                        new ResourcePage(exists ? List.of(held) : List.of(), Optional.empty()), List.of()));
    }

    @Test
    void aLongListOfIdsIsMovedInBoundedBatches() {
        moves();
        when(messages.byIds(eq(CLUSTER), eq(NODE), eq("orders"), anyList(), any(MessageAction.class)))
                .thenAnswer(call -> BulkOutcome.of(((List<?>) call.getArgument(3)).size()));

        BulkResult result = staging.moveIds(CLUSTER, NODE, SOURCE, ids(450), STAGING);

        ArgumentCaptor<List<String>> batches = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<MessageAction> action = ArgumentCaptor.forClass(MessageAction.class);
        verify(messages, times(3)).byIds(eq(CLUSTER), eq(NODE), eq("orders"), batches.capture(), action.capture());
        assertThat(batches.getAllValues()).extracting(List::size).containsExactly(200, 200, 50);
        assertThat(action.getValue()).isEqualTo(new MessageAction.Move(queue(STAGING)));
        assertThat(result.affected()).isEqualTo(450);
        assertThat(result.notDone()).isEmpty();
        assertThat(result.partial()).isFalse();
    }

    @Test
    void messagesTheBrokerDidNotTakeAreNamedByTheirIds() {
        moves();
        ResourceId orders = queue("orders");
        when(messages.byIds(eq(CLUSTER), eq(NODE), eq("orders"), anyList(), any(MessageAction.class)))
                .thenReturn(new BulkOutcome(
                        1, List.of(new MessageRef(orders, Shard.node(NodeId.of("n")), "ID:gone")), "gone"));

        BulkResult result = staging.moveIds(CLUSTER, NODE, SOURCE, List.of("ID:1", "ID:gone"), STAGING);

        assertThat(result.affected()).isEqualTo(1);
        assertThat(result.notDone()).containsExactly("ID:gone");
        assertThat(result.partial()).isFalse();
    }

    @Test
    void aBatchThatFailsPartWayNamesEverythingNotYetMovedWithTheReason() {
        moves();
        when(messages.byIds(eq(CLUSTER), eq(NODE), eq("orders"), anyList(), any(MessageAction.class)))
                .thenReturn(BulkOutcome.of(200))
                .thenThrow(new IllegalStateException("the broker went away"));

        BulkResult result = staging.moveIds(CLUSTER, NODE, SOURCE, ids(450), STAGING);

        assertThat(result.affected()).isEqualTo(200);
        assertThat(result.notDone()).hasSize(250).startsWith("ID:200").endsWith("ID:449");
        assertThat(result.error()).isEqualTo("the broker went away");
        assertThat(result.partial()).isTrue();
    }

    @Test
    void aFirstBatchThatFailsIsThrownBecauseNothingWasDone() {
        moves();
        when(messages.byIds(eq(CLUSTER), eq(NODE), eq("orders"), anyList(), any(MessageAction.class)))
                .thenThrow(new IllegalStateException("refused"));

        assertThatThrownBy(() -> staging.moveIds(CLUSTER, NODE, SOURCE, ids(10), STAGING))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("refused");
    }

    private void classicDialect() {
        ClusterConnection c = mock(ClusterConnection.class);
        BrokerSystem system = mock(BrokerSystem.class);
        when(gateway.cluster(CLUSTER)).thenReturn(c);
        when(c.system()).thenReturn(system);
        when(system.filterDialects()).thenReturn(List.of("activemq.selector"));
    }

    @Test
    void aFilterWhoseMatchesSitPastTheBrowseWindowIsMovedByTheBrokerNotByIds() {
        moves();
        classicDialect();
        when(messages.byFilter(eq(CLUSTER), eq(NODE), eq("orders"), any(MessageFilter.class), any(MessageAction.class)))
                .thenReturn(BulkOutcome.of(5_000))
                .thenReturn(BulkOutcome.of(0));

        long moved = staging.moveSelected(CLUSTER, NODE, SOURCE, "region = 'eu'", T0, 50, STAGING);

        assertThat(moved).isEqualTo(5_000);
        ArgumentCaptor<MessageFilter> filter = ArgumentCaptor.forClass(MessageFilter.class);
        verify(messages, times(2))
                .byFilter(
                        eq(CLUSTER),
                        eq(NODE),
                        eq("orders"),
                        filter.capture(),
                        eq(new MessageAction.Move(queue(STAGING))));
        assertThat(filter.getValue())
                .isEqualTo(new MessageFilter(
                        "activemq.selector", "(region = 'eu') AND JMSTimestamp <= " + T0.toEpochMilli()));
        verify(messages, never()).ids(any(), any(), any(), any(), anyInt());
        verify(messages, never()).byIds(any(), any(), any(), anyList(), any(MessageAction.class));
    }

    @Test
    void aWholeQueueDeeperThanTheWindowIsMovedInOneCallAndTheCheckFindsNothing() {
        moves();
        classicDialect();
        when(messages.byFilter(eq(CLUSTER), eq(NODE), eq("orders"), any(MessageFilter.class), any(MessageAction.class)))
                .thenReturn(BulkOutcome.of(100_000))
                .thenReturn(BulkOutcome.of(0));

        assertThat(staging.movesWholeSelection()).isTrue();
        assertThat(staging.moveSelected(CLUSTER, NODE, SOURCE, "", T0, 400, STAGING))
                .isEqualTo(100_000);
        ArgumentCaptor<MessageFilter> filter = ArgumentCaptor.forClass(MessageFilter.class);
        verify(messages, times(2)).byFilter(any(), any(), any(), filter.capture(), any(MessageAction.class));
        assertThat(filter.getValue().expression()).isEqualTo("JMSTimestamp <= " + T0.toEpochMilli());
    }

    @Test
    void aCountTheBrowseCannotMakeIsAFailureForThePreviewSoItsEstimateIsUnknown() {
        when(messages.count(eq(CLUSTER), eq(NODE), eq("orders"), any()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.BAD_RESPONSE, "unavailable"));

        assertThatThrownBy(() -> staging.countSelected(CLUSTER, NODE, SOURCE, "a = 1", T0))
                .isInstanceOf(BrokerConnectionException.class);
    }

    @Test
    void whatTheSourceStillHoldsIsExactWhenTheBrokerCountsTheSelector() {
        when(messages.countIfExact(eq(CLUSTER), eq(NODE), eq("orders"), any())).thenReturn(OptionalLong.of(7));

        assertThat(staging.remainingSelected(CLUSTER, NODE, SOURCE, "a = 1", T0))
                .hasValue(7);
    }

    @Test
    void aSelectorPastTheWindowOnAnEmptiedQueueLeavesAnExactZero() {
        when(messages.countIfExact(eq(CLUSTER), eq(NODE), eq("orders"), any())).thenReturn(OptionalLong.empty());
        when(messages.count(CLUSTER, NODE, "orders", null)).thenReturn(0L);

        assertThat(staging.remainingSelected(CLUSTER, NODE, SOURCE, "a = 1", T0))
                .hasValue(0);
    }

    @Test
    void aSelectorPastTheWindowOnAQueueThatStillHoldsMessagesIsUnknownNeverZero() {
        when(messages.countIfExact(eq(CLUSTER), eq(NODE), eq("orders"), any())).thenReturn(OptionalLong.empty());
        when(messages.count(CLUSTER, NODE, "orders", null)).thenReturn(9_000L);

        assertThat(staging.remainingSelected(CLUSTER, NODE, SOURCE, "a = 1", T0))
                .isEmpty();
        assertThat(staging.unknownRemainderReason())
                .contains("page into memory")
                .contains("maxPageSize")
                .contains("without a filter");
    }

    @Test
    void aBrokerThatFailsToAnswerIsNeverReadAsAnUnknownRemainder() {
        when(messages.countIfExact(eq(CLUSTER), eq(NODE), eq("orders"), any()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "down"));

        assertThatThrownBy(() -> staging.remainingSelected(CLUSTER, NODE, SOURCE, "a = 1", T0))
                .isInstanceOf(BrokerConnectionException.class);
    }

    @Test
    void aMoveByFilterIsRepeatedUntilOneMovesNothingSoPagesTheMovesFreedAreExaminedAgain() {
        moves();
        classicDialect();
        when(messages.byFilter(eq(CLUSTER), eq(NODE), eq("orders"), any(MessageFilter.class), any(MessageAction.class)))
                .thenReturn(BulkOutcome.of(3))
                .thenReturn(BulkOutcome.of(2))
                .thenReturn(BulkOutcome.of(0));

        assertThat(staging.moveSelected(CLUSTER, NODE, SOURCE, "a = 1", T0, 50, STAGING))
                .isEqualTo(5);
        verify(messages, times(3)).byFilter(any(), any(), any(), any(MessageFilter.class), any(MessageAction.class));
    }

    @Test
    void theCountOfASelectionIsBoundedByTheSameTime() {
        when(messages.count(CLUSTER, NODE, "orders", "(a = 1) AND JMSTimestamp <= " + T0.toEpochMilli()))
                .thenReturn(7L);
        when(messages.count(CLUSTER, NODE, "orders", "JMSTimestamp <= " + T0.toEpochMilli()))
                .thenReturn(9L);

        assertThat(staging.countSelected(CLUSTER, NODE, SOURCE, "a = 1", T0)).isEqualTo(7);
        assertThat(staging.countSelected(CLUSTER, NODE, SOURCE, "", T0)).isEqualTo(9);
    }

    @Test
    void aStagingQueueTheBrokerDoesNotHoldYetHoldsNothing() {
        queueExists(false);

        assertThat(staging.stagedCount(CLUSTER, NODE, STAGING)).isZero();
        assertThat(staging.stagedIds(CLUSTER, NODE, STAGING)).isEmpty();
        assertThat(staging.moveStaged(CLUSTER, NODE, STAGING, 10, "orders.target"))
                .isZero();
        verify(messages, never()).count(any(), any(), any(), any());
    }

    @Test
    void movingStagedMessagesReadsTheFirstMaxIdsThenMovesThem() {
        queueExists(true);
        moves();
        when(messages.ids(eq(CLUSTER), eq(NODE), eq(STAGING), eq(Optional.empty()), eq(30)))
                .thenReturn(new LinkedHashSet<>(ids(30)));
        when(messages.byIds(eq(CLUSTER), eq(NODE), eq(STAGING), anyList(), any(MessageAction.class)))
                .thenReturn(BulkOutcome.of(30));

        assertThat(staging.moveStaged(CLUSTER, NODE, STAGING, 30, "orders.target"))
                .isEqualTo(30);
        verify(messages)
                .byIds(
                        eq(CLUSTER),
                        eq(NODE),
                        eq(STAGING),
                        anyList(),
                        eq(new MessageAction.Move(queue("orders.target"))));
    }

    @Test
    void aStagingQueueWithMessagesIsLeftAlone() {
        queueExists(true);
        when(messages.count(CLUSTER, NODE, STAGING, null)).thenReturn(3L);

        assertThat(staging.destroyIfEmpty(CLUSTER, NODE, STAGING)).isFalse();
        verify(connection, never()).operations();
    }

    @Test
    void onlyAStagingQueueMayBeDestroyed() {
        assertThatThrownBy(() -> staging.destroyIfEmpty(CLUSTER, NODE, "orders"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a staging queue");
        verify(messages, never()).count(any(), any(), any(), any());
    }

    @Test
    void aSelectorIsWholeWhenItsQuotesAndParenthesesBalance() {
        assertThat(staging.isCompleteFilter("a = 1 AND (b = 'x)' OR c > 2)")).isTrue();
        assertThat(staging.isCompleteFilter("a = 1) OR (b = 2")).isFalse();
        assertThat(staging.isCompleteFilter("a = 'open")).isFalse();
        assertThat(staging.isCompleteFilter("(a = 1")).isFalse();
        assertThat(staging.isCompleteFilter(" ")).isFalse();
        assertThat(staging.isCompleteFilter(null)).isFalse();
    }

    @Test
    void theNamedNodeOnlySaysWhichPairItIs() {
        queueExists(true);
        moves();
        when(messages.ids(eq(CLUSTER), eq(NODE), eq(STAGING), eq(Optional.empty()), anyInt()))
                .thenReturn(new LinkedHashSet<>(ids(2)));

        assertThat(staging.stagedIds(CLUSTER, NODE, STAGING)).containsExactly("ID:0", "ID:1");
    }
}
