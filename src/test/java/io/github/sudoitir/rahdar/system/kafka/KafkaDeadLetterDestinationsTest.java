package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.support.Targets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

/** A Kafka cluster declares the dead-letter topics its share groups name, page after page, and nothing else (ADR-0242). */
class KafkaDeadLetterDestinationsTest {

    private final UUID cluster = UUID.randomUUID();
    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final ClusterConnection connection = mock(ClusterConnection.class, Answers.RETURNS_DEEP_STUBS);
    private final KafkaDeadLetterDestinations destinations = new KafkaDeadLetterDestinations(gateway);

    private static Resource group(String name, String deadLetter) {
        Attributes.Builder attributes = Attributes.builder();
        if (deadLetter != null) {
            attributes.put(StandardAttributes.DEAD_LETTER, deadLetter);
        }
        return Targets.resource(Targets.id("kafka.group", name), attributes.build());
    }

    private static Partial<ResourcePage> page(Optional<String> next, Resource... items) {
        return new Partial<>(new ResourcePage(List.of(items), next), Map.of(), Map.of());
    }

    @Test
    void itsSystemIsKafka() {
        assertThat(destinations.system()).isEqualTo(KafkaModule.SYSTEM);
    }

    @Test
    void everyPageOfShareGroupsIsReadAndABlankOrMissingTopicIsSkipped() {
        when(gateway.cluster(cluster)).thenReturn(connection);
        when(connection.resources().read(any(ResourceQuery.class)))
                .thenReturn(
                        page(Optional.of("next"), group("a", "orders.dlt"), group("b", null), group("c", "  ")),
                        page(Optional.empty(), group("d", "kafka.topic/orders.dlt"), group("e", "payments.dlt")));

        Map<String, String> declared = destinations.declared(cluster).orElseThrow();

        assertThat(declared).containsOnlyKeys("orders.dlt", "payments.dlt").containsValue("dead-letter");
    }

    @Test
    void aBrokerThatDeclaresNoneDeclaresAnEmptySetNotAnUnknownOne() {
        when(gateway.cluster(cluster)).thenReturn(connection);
        when(connection.resources().read(any(ResourceQuery.class))).thenReturn(page(Optional.empty()));

        assertThat(destinations.declared(cluster)).contains(Map.of());
    }

    @Test
    void aBrokerFailureIsTranslatedForTheCaller() {
        when(gateway.cluster(cluster)).thenReturn(connection);
        when(connection.resources().read(any(ResourceQuery.class)))
                .thenThrow(Targets.failure("UNREACHABLE", Map.of(), "no answer"));

        assertThatThrownBy(() -> destinations.declared(cluster)).isInstanceOf(RuntimeException.class);
    }
}
