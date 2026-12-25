package io.github.sudoitir.rahdar.system.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqRouter.Bound;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqRouter.Exchange;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RouteStep;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutedQueue;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingDoubt;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingDoubt.Doubt;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingPreview;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RabbitMqRouterTest {

    private static Bound toQueue(String source, String queue, String key) {
        return new Bound(source, queue, "rabbitmq.quorum-queue/%2F/" + queue, key, Map.of());
    }

    private static RoutingPreview route(List<Exchange> exchanges, List<Bound> bindings, String start, String key) {
        return new RabbitMqRouter(exchanges, bindings, name -> Optional.empty()).route(start, key, Map.of());
    }

    @Test
    void theWayToAQueueNamesEachExchangeAndTheBindingThatMatched() {
        RoutingPreview routed = route(
                List.of(
                        new Exchange("in", "direct", Map.of("alternate-exchange", "rest")),
                        new Exchange("rest", "topic", Map.of())),
                List.of(toQueue("in", "orders", "order"), toQueue("rest", "audit", "log.#")),
                "in",
                "log.a.b");

        assertThat(routed.queues())
                .containsExactly(new RoutedQueue(
                        "rabbitmq.quorum-queue/%2F/audit",
                        "audit", List.of(new RouteStep("in", "", true), new RouteStep("rest", "log.#", false))));
        assertThat(routed.unknown()).isEmpty();
    }

    @Test
    void aTypeThatChoosesByItselfIsSaidToBeUnknown() {
        RoutingPreview routed = route(
                List.of(new Exchange("shard", "x-consistent-hash", Map.of())),
                List.of(toQueue("shard", "a", "1")),
                "shard",
                "k");

        assertThat(routed.queues()).isEmpty();
        assertThat(routed.unknown())
                .extracting(RoutingDoubt::code, RoutingDoubt::exchange)
                .containsExactly(tuple(Doubt.EXCHANGE_TYPE, "shard"));
    }

    @Test
    void aDelayedExchangeRoutesAsTheTypeItWasGiven() {
        RoutingPreview routed = route(
                List.of(new Exchange("later", "x-delayed-message", Map.of("x-delayed-type", "direct"))),
                List.of(toQueue("later", "a", "k"), toQueue("later", "b", "other")),
                "later",
                "k");

        assertThat(routed.queues()).extracting(RoutedQueue::name).containsExactly("a");
    }
}
