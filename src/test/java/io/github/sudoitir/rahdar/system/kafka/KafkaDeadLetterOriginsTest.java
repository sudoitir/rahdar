package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.PropertyValue;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A dead letter's origin comes from its headers, in a fixed order, and is never guessed (ADR-0242). */
class KafkaDeadLetterOriginsTest {

    private final KafkaDeadLetterOrigins origins = new KafkaDeadLetterOrigins();

    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void theHeaderACopyKeepsWinsOverTheOthers() {
        Map<String, byte[]> headers = new LinkedHashMap<>();
        headers.put("__connect.errors.topic", text("connect"));
        headers.put("kafka_dlt-original-topic", text("spring"));
        headers.put("openbroker.origin.topic", text("orders"));

        assertThat(origins.originTopic(headers)).contains("orders");
    }

    @Test
    void springThenConnectWhenTheFirstIsAbsent() {
        assertThat(origins.originTopic(Map.of("kafka_dlt-original-topic", text("spring"))))
                .contains("spring");
        assertThat(origins.originTopic(Map.of("__connect.errors.topic", text("connect"))))
                .contains("connect");
    }

    @Test
    void theTopicAShareGroupDeadLetteredFromIsReadLast() {
        assertThat(origins.originTopic(Map.of("__dlq.errors.topic", text("share"))))
                .contains("share");
        assertThat(origins.originTopic(
                        Map.of("__dlq.errors.topic", text("share"), "__connect.errors.topic", text("connect"))))
                .contains("connect");
    }

    @Test
    void aShareGroupsDeadLetterWithNeitherKeyNorValueHoldsOnlyHeaders() {
        assertThat(origins.headersOnly(record("__dlq.errors.topic", null, MessageBody.tombstone())))
                .isTrue();
    }

    @Test
    void aShareGroupsDeadLetterThatKeptAnyOfTheRecordIsWhole() {
        assertThat(origins.headersOnly(record("__dlq.errors.topic", "k", MessageBody.tombstone())))
                .as("the copy of a tombstone")
                .isFalse();
        assertThat(origins.headersOnly(record("__dlq.errors.topic", null, MessageBody.empty())))
                .as("the copy of an empty value")
                .isFalse();
    }

    @Test
    void anOrdinaryRecordWithoutAValueIsNotAShareGroupsDeadLetter() {
        assertThat(origins.headersOnly(record("kafka_dlt-original-topic", null, MessageBody.tombstone())))
                .isFalse();
        assertThat(origins.headersOnly(record("x-trace", "k", MessageBody.tombstone())))
                .isFalse();
    }

    private static Message record(String header, String key, MessageBody body) {
        return new Message(
                new MessageRef(ResourceId.of("kafka.topic", "orders.dlq"), Shard.partition(PartitionId.of("0")), "0"),
                MessageHeaders.builder()
                        .key(key == null ? null : Blob.utf8(key))
                        .build(),
                Map.of(header, new PropertyValue.OfString("orders")),
                body,
                Set.of(),
                Map.of());
    }

    @Test
    void aBlankHeaderIsSkippedAndNoHeaderIsNoOrigin() {
        assertThat(origins.originTopic(
                        Map.of("openbroker.origin.topic", text("  "), "kafka_dlt-original-topic", text("spring"))))
                .contains("spring");
        assertThat(origins.originTopic(Map.of("x-trace", text("a")))).isEmpty();
    }
}
