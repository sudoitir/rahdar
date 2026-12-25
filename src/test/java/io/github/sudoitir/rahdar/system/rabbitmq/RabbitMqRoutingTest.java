package io.github.sudoitir.rahdar.system.rabbitmq;

import static io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqFixtures.resource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingDoubt;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingDoubt.Doubt;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingPreview;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What the preview reads, and what it leaves to those who may see it. */
class RabbitMqRoutingTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final List<String> read = new ArrayList<>();
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);

    private RoutingPreview preview(String exchange, String key) {
        ClusterConnection connection = RabbitMqFixtures.connection(query -> {
            String kind = query.kind().map(k -> k.value()).orElse("queues");
            read.add(kind);
            return switch (kind) {
                case RabbitMqIds.EXCHANGE ->
                    List.of(resource(
                            ResourceId.of(RabbitMqIds.EXCHANGE, "/", "events").format(),
                            Map.of(RabbitMqIds.EXCHANGE_TYPE, "topic")));
                case RabbitMqIds.POLICY ->
                    List.of(resource(
                            ResourceId.of(RabbitMqIds.POLICY, "/", "spare").format(),
                            Map.of(
                                    "rabbitmq.pattern",
                                    "events",
                                    RabbitMqIds.DEFINITION_PREFIX + "alternate-exchange",
                                    "\"secret-spares\"")));
                default -> List.of();
            };
        });
        BrokerGateway gateway = mock(BrokerGateway.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        return new RabbitMqRouting(gateway, access).preview(CLUSTER, new RoutingRequest("/", exchange, key, Map.of()));
    }

    @Test
    void whoMayNotReadPoliciesIsToldThatOneMayMatterAndNotWhatItSays() {
        RoutingPreview preview = preview("events", "a");

        assertThat(preview.unknown()).extracting(RoutingDoubt::code).containsExactly(Doubt.POLICIES_UNREAD);
        assertThat(preview.toString()).doesNotContain("secret-spares");
        assertThat(read).doesNotContain(RabbitMqIds.POLICY);
    }

    @Test
    void whoMayReadThemGetsACertainAnswer() {
        when(access.holds(CLUSTER, RabbitMqModule.POLICY_READ)).thenReturn(true);

        assertThat(preview("events", "a").unknown()).isEmpty();
        assertThat(read).contains(RabbitMqIds.POLICY);
    }

    @Test
    void theDefaultExchangeAsksForNoQueueWithoutAKey() {
        assertThat(preview("", "").queues()).isEmpty();
        assertThat(read).isEmpty();
    }
}
