package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The origin topic of a Kafka dead letter: the header a copy made by Rahdar keeps, the one Spring's dead-letter
 * publisher writes, then the one Kafka Connect writes (ADR-0242). The first of them that holds text wins.
 */
@Component
class KafkaDeadLetterOrigins implements DeadLetterOrigins {

    /** The headers that name an origin topic, in the order they are trusted. */
    static final List<String> HEADERS =
            List.of("openbroker.origin.topic", "kafka_dlt-original-topic", "__connect.errors.topic");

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
}
