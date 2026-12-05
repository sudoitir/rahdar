package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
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
    void aBlankHeaderIsSkippedAndNoHeaderIsNoOrigin() {
        assertThat(origins.originTopic(
                        Map.of("openbroker.origin.topic", text("  "), "kafka_dlt-original-topic", text("spring"))))
                .contains("spring");
        assertThat(origins.originTopic(Map.of("x-trace", text("a")))).isEmpty();
    }
}
