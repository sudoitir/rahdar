package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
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
