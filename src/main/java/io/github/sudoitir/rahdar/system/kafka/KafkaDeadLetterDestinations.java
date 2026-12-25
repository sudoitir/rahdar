package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The dead-letter topics a Kafka cluster declares: the topic a share group names as its dead-letter topic
 * ({@code errors.deadletterqueue.topic.name}), which only recent brokers report. A broker that does not report it
 * declares none, and an operator's mapping covers that cluster (ADR-0242).
 */
@Component
@RequiredArgsConstructor
class KafkaDeadLetterDestinations implements DeadLetterTopics {

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    @Override
    public Optional<Map<String, String>> declared(UUID clusterId) {
        try {
            Map<String, String> topics = new LinkedHashMap<>();
            Optional<String> next = Optional.empty();
            do {
                ResourceQuery query = ResourceQuery.of(KafkaKinds.GROUP).where(Map.of("type", "share"));
                var page = gateway.cluster(clusterId)
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                for (Resource group : page.items()) {
                    group.attributes().get(StandardAttributes.DEAD_LETTER).ifPresent(topic -> {
                        if (!topic.isBlank()) {
                            topics.putIfAbsent(nameOf(topic), "dead-letter");
                        }
                    });
                }
                next = page.continueToken();
            } while (next.isPresent());
            return Optional.of(topics);
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    /** The driver gives the topic as a resource id's text; everything that reads the cache looks for its name. */
    private static String nameOf(String topic) {
        return topic.startsWith(KafkaKinds.TOPIC.value() + "/")
                ? ResourceId.parse(topic).name()
                : topic;
    }
}
