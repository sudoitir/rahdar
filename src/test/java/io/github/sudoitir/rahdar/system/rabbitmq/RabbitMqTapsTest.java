package io.github.sudoitir.rahdar.system.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What a RabbitMQ tap is called, where it lives and how its drain reads it. */
class RabbitMqTapsTest {

    private static final UUID SUBSCRIPTION = UUID.fromString("00000000-0000-7000-8000-000000000001");
    private static final String TAP = "rahdar.capture.abc12345.orders-vhost/orders.in." + SUBSCRIPTION;

    private final RabbitMqTaps taps = new RabbitMqTaps(null, null, null);

    @Test
    void theStreamLivesInTheQueuesVirtualHostAndIsNamedForTheQueue() {
        String holding = taps.holdingQueue(TAP);

        assertThat(holding).isEqualTo("orders-vhost/rahdar.capture.abc12345.orders.in." + SUBSCRIPTION);
        ResourceId log = taps.holdingLog(holding);
        assertThat(log.kind().value()).isEqualTo("rabbitmq.stream");
        assertThat(log.path().segments())
                .containsExactly("orders-vhost", "rahdar.capture.abc12345.orders.in." + SUBSCRIPTION);
    }

    @Test
    void aVirtualHostWithASlashInItsNameKeepsItsHome() {
        String tap = "rahdar.capture.abc12345.%2F/jobs." + SUBSCRIPTION;

        assertThat(taps.holdingLog(taps.holdingQueue(tap)).path().segments().get(0))
                .isEqualTo("/");
    }

    @Test
    void itIsDrainedAsALogOnceForTheWholeClusterWithoutANodeUrlOrABrokerRole() {
        assertThat(taps.reading()).isEqualTo(MessageTaps.Reading.STREAM);
        assertThat(taps.clusterWide()).isTrue();
        assertThat(taps.drainsOverNodeUrl()).isFalse();
        assertThat(taps.restrictsToBrokerRole()).isFalse();
        assertThat(taps.dataProtocol()).isEqualTo("AMQP");
    }

    @Test
    void aDefaultExchangePublishIsNamedAsABlindSpot() {
        assertThat(taps.blindSpots()).containsExactly("DEFAULT_EXCHANGE");
    }

    @Test
    void noMockIsNeededToTellTheSystem() {
        assertThat(mock(MessageTaps.class).system()).isNull();
        assertThat(taps.system()).isEqualTo("rabbitmq");
    }
}
