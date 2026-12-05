package io.github.sudoitir.rahdar.feature.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.PropertyValue;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.feature.transfer.LogCursors.Cursor;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Where a re-driven record goes, and what a crash leaves possibly duplicated (ADR-0242, ADR-0243). */
class LogCopyRunnerTest {

    private static final ResourceId DEAD_LETTER = ResourceId.of("kafka.topic", "orders.dlt");

    private final DeadLetterOrigins origins = mock(DeadLetterOrigins.class);

    private static Message record(Map<String, PropertyValue> properties) {
        return new Message(
                new MessageRef(DEAD_LETTER, Shard.partition(PartitionId.of("0")), "5"),
                MessageHeaders.builder().build(),
                properties,
                MessageBody.of(new byte[] {1}),
                Set.of(),
                Map.of());
    }

    @Test
    void aRecordGoesToTheTopicItsHeadersName() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.of("orders"));

        String target = LogCopyRunner.targetOf(
                origins,
                record(Map.of("kafka_dlt-original-topic", new PropertyValue.OfBytes(Blob.utf8("orders")))),
                "kafka.topic/other",
                DEAD_LETTER);

        assertThat(target).isEqualTo("kafka.topic/orders");
    }

    @Test
    void aRecordThatSaysNothingGoesToTheMappingsOnlyOrigin() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.empty());

        assertThat(LogCopyRunner.targetOf(origins, record(Map.of()), "kafka.topic/orders", DEAD_LETTER))
                .isEqualTo("kafka.topic/orders");
        assertThat(LogCopyRunner.headerOrigin(origins, record(Map.of()))).isFalse();
    }

    @Test
    void aRecordWithNoOriginAnywhereIsLeftUnresolvedAndNotSent() {
        when(origins.originTopic(anyMap())).thenReturn(Optional.empty());

        assertThat(LogCopyRunner.targetOf(origins, record(Map.of()), null, DEAD_LETTER))
                .isNull();
    }

    @Test
    void aCrashLeavesTheBatchItMarkedInDoubtToBeSentAgain() {
        Cursor cursor = new Cursor(0, 0, 1000, 500, 500, 0, 1000L);

        assertThat(cursor.possiblyDuplicated()).isEqualTo(500);
        assertThat(cursor.done()).isFalse();
        assertThat(new Cursor(0, 0, 1000, 1000, 1000, 0, null).possiblyDuplicated())
                .isZero();
        assertThat(new Cursor(0, 0, 1000, 1000, 1000, 0, null).done()).isTrue();
    }
}
