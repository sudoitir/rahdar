package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The origin topic of a Kafka dead letter: the header a copy made by Rahdar keeps, the one Spring's dead-letter
 * publisher writes, the one Kafka Connect writes, then the one a broker writes when it dead-letters for a share group
 * (ADR-0242). The first of them that holds text wins.
 */
@Component
class KafkaDeadLetterOrigins implements DeadLetterOrigins {

    /** On every record a broker (Kafka 4.4 and later) dead-letters for a share group. */
    private static final String SHARE_GROUP = "__dlq.errors.topic";

    /** The headers that name an origin topic, in the order they are trusted. */
    static final List<String> HEADERS =
            List.of("openbroker.origin.topic", "kafka_dlt-original-topic", "__connect.errors.topic", SHARE_GROUP);

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    @Override
    public Optional<String> originTopic(Map<String, byte[]> headers) {
        for (String name : HEADERS) {
            byte[] value = headers.get(name);
            if (value != null) {
                String topic = new String(value, StandardCharsets.UTF_8).strip();
                if (!topic.isEmpty()) {
                    return Optional.of(topic);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The broker copies the key and the value only when the group sets {@code errors.deadletterqueue.copy.record.enable},
     * and marks neither case. With both missing there is nothing to send, also when the original had neither.
     */
    @Override
    public boolean headersOnly(Message deadLetter) {
        return deadLetter.properties().containsKey(SHARE_GROUP)
                && deadLetter.headers().key().isEmpty()
                && deadLetter.body().isTombstone();
    }
}
