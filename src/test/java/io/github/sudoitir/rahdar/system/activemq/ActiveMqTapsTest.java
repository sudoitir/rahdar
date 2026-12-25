package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.operation.Operations;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ChangeInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
import io.github.sudoitir.rahdar.support.Unanswered;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What a Classic tap's holding queue is called, and how the tap is read back from the name. */
class ActiveMqTapsTest {

    private static final UUID SUBSCRIPTION = UUID.fromString("00000000-0000-7000-8000-000000000001");
    private static final String TAP = "rahdar.capture.abc12345.orders.in." + SUBSCRIPTION;

    private final ActiveMqTaps taps = new ActiveMqTaps(null);

    @Test
    void theHoldingQueueIsAConsumerQueueOnTheMirrorTopic() {
        assertThat(taps.holdingQueue(TAP))
                .isEqualTo("Consumer.rahdar-abc12345-" + SUBSCRIPTION + ".VirtualTopic.Mirror.orders.in");
    }

    @Test
    void theTapIsReadBackFromTheHoldingQueuesName() {
        assertThat(ActiveMqTaps.tapOf(taps.holdingQueue(TAP))).isEqualTo(TAP);
    }

    @Test
    void aQueueThatIsNotRahdarsIsNoTap() {
        assertThat(ActiveMqTaps.tapOf("Consumer.billing.VirtualTopic.Mirror.orders"))
                .isNull();
        assertThat(ActiveMqTaps.tapOf("orders.in")).isNull();
        assertThat(ActiveMqTaps.tapOf("Consumer.rahdar-abc-x.VirtualTopic.Mirror.orders"))
                .isNull();
    }

    @Test
    void aHoldingQueueWhoseRemovalWasNotConfirmedIsInDoubtAndOneThatIsGoneIsRemoved() {
        UUID cluster = UUID.randomUUID();
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        Operations operations = mock(Operations.class);
        when(gateway.cluster(cluster)).thenReturn(connection);
        when(connection.operations()).thenReturn(operations);
        when(operations.execute(any(), any(), any()))
                .thenThrow(Unanswered.timeout(Dispatch.IN_DOUBT))
                .thenThrow(new BrokerException(
                        Status.NOT_FOUND, ErrorInfo.of(ErrorReasons.RESOURCE_GONE), Dispatch.REJECTED, null, "gone"));
        ActiveMqTaps live = new ActiveMqTaps(gateway);
        UUID node = UUID.randomUUID();
        String queue = live.holdingQueue(TAP);

        assertThatThrownBy(() -> live.remove(cluster, node, TAP, queue, true))
                .isInstanceOf(ChangeInDoubtException.class);
        assertThatCode(() -> live.remove(cluster, node, TAP, queue, true)).doesNotThrowAnyException();
    }

    @Test
    void itIsConsumedOverOpenWireWithNoBrokerRoleToRestrictTo() {
        assertThat(taps.reading()).isEqualTo(MessageTaps.Reading.CONSUME);
        assertThat(taps.restrictsToBrokerRole()).isFalse();
        assertThat(taps.dataProtocol()).isEqualTo("OpenWire");
        assertThat(taps.clusterWide()).isFalse();
    }

    @Test
    void flowControlThatIsOnOrNotReportedRefusesTheTap() {
        assertThat(ActiveMqTaps.blocksProducers(true)).isTrue();
        assertThat(ActiveMqTaps.blocksProducers(null)).isTrue();
        assertThat(ActiveMqTaps.blocksProducers(false)).isFalse();
    }

    @Test
    void theSnippetShowsMirroringTheFlowControlPolicyAndTheAuthorizationEntry() {
        String snippet = taps.settingsSnippet(new MessageTaps.TapSpec(
                null, null, "x", null, null, 1000, 1, java.time.Duration.ofDays(1), "rahdar-app"));

        assertThat(snippet)
                .contains("useMirroredQueues=\"true\"")
                .contains("producerFlowControl=\"false\"")
                .contains("read=\"rahdar-app\"")
                .contains("does not report who may read the holding queue");
    }
}
