package io.github.sudoitir.rahdar.feature.flow;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Kind;
import io.github.sudoitir.rahdar.feature.flow.FarEnds.Address;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.RouteKind;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Client;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownClient;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownRoute;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Known;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Node;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Type;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LinkMapTest {

    private static final UUID EU = UUID.randomUUID();
    private static final UUID US = UUID.randomUUID();
    private static final FarEnds ENDS = new FarEnds(List.of(
            new Address(EU, "amqp://rabbit-eu.example:5672"), new Address(US, "amqp://rabbit-us.example:5672")));

    @Test
    void followsMessagesFromTheWriterToTheReader() {
        LinkMap map = map(new Known(
                EU,
                List.of(produces("shop", "orders"), consumes("billing", "orders", "orders.billing")),
                List.of(route(RouteKind.DIVERT, "orders", "orders.copy"))));

        assertThat(map.after(List.of(app("shop"))))
                .containsExactly(
                        destination(EU, "orders"),
                        subscription(EU, "orders.billing"),
                        destination(EU, "orders.copy"),
                        app("billing"));
        assertThat(map.before(List.of(app("billing"))))
                .containsExactly(subscription(EU, "orders.billing"), destination(EU, "orders"), app("shop"));
    }

    @Test
    void followsAShovelIntoTheOtherRegisteredCluster() {
        LinkMap map = map(
                new Known(
                        EU,
                        List.of(consumes("audit", null, "shop/other")),
                        List.of(
                                route(RouteKind.BINDING, "shop/orders", "shop/orders.eu"),
                                route(
                                        RouteKind.SHOVEL,
                                        "shop/orders.eu",
                                        "amqp://rabbit-us.example:5672/shop orders.us"))),
                new Known(US, List.of(consumes("billing", null, "shop/orders.us")), List.of()));

        assertThat(map.after(List.of(destination(EU, "shop/orders"))))
                .containsExactly(
                        subscription(EU, "shop/orders.eu"), subscription(US, "shop/orders.us"), app("billing"));
    }

    @Test
    void aFederatedExchangeGetsItsMessagesFromTheOtherCluster() {
        LinkMap map = map(
                new Known(EU, List.of(produces("shop", "%2F/orders")), List.of()),
                new Known(
                        US,
                        List.of(),
                        List.of(route(RouteKind.FEDERATION, "amqp://rabbit-eu.example orders", "%2F/orders"))));

        assertThat(map.after(List.of(app("shop"))))
                .containsExactly(destination(EU, "%2F/orders"), destination(US, "%2F/orders"));
    }

    @Test
    void stopsAtAFarEndItDoesNotKnow() {
        LinkMap map = map(new Known(
                EU,
                List.of(),
                List.of(
                        route(RouteKind.SHOVEL, "shop/orders", "amqp://elsewhere.example/shop orders"),
                        route(RouteKind.BRIDGE, "stock", "stock"))));

        assertThat(map.after(List.of(destination(EU, "shop/orders"))))
                .containsExactly(new Node(Type.ELSEWHERE, null, "amqp://elsewhere.example/shop orders"));
        assertThat(map.after(List.of(destination(EU, "stock"))))
                .containsExactly(new Node(Type.ELSEWHERE, null, "r stock"));
    }

    @Test
    void endsWhenMessagesGoInACircle() {
        LinkMap map =
                map(new Known(EU, List.of(produces("shop", "orders"), consumes("shop", "orders", null)), List.of()));

        assertThat(map.after(List.of(app("shop")))).containsExactly(destination(EU, "orders"));
    }

    @Test
    void whatFailedOrExpiredIsNobodysInput() {
        LinkMap map = map(new Known(EU, List.of(), List.of(route(RouteKind.DEAD_LETTER, "orders", "DLQ"))));

        assertThat(map.links()).isEmpty();
    }

    @Test
    void oneApplicationOnTwoClustersIsOneUnlessOnlyItsHostIsKnown() {
        assertThat(LinkMap.application(EU, new ApplicationName("billing", By.CLIENT_ID)))
                .isEqualTo(LinkMap.application(US, new ApplicationName("billing", By.CLIENT_ID)));
        assertThat(LinkMap.application(EU, new ApplicationName("10.0.0.5", By.HOST)))
                .isNotEqualTo(LinkMap.application(US, new ApplicationName("10.0.0.5", By.HOST)));
    }

    @Test
    void aClustersPartIsWhatIsOnItAndWhoUsesIt() {
        LinkMap map = map(
                new Known(EU, List.of(produces("shop", "orders")), List.of()),
                new Known(US, List.of(produces("stock", "items")), List.of()));

        assertThat(map.of(EU)).containsExactlyInAnyOrder(app("shop"), destination(EU, "orders"));
    }

    private static LinkMap map(Known... clusters) {
        return LinkMap.of(List.of(clusters), ENDS);
    }

    private static Node app(String name) {
        return new Node(Type.APPLICATION, null, name, By.CLIENT_ID);
    }

    private static Node destination(UUID cluster, String name) {
        return new Node(Type.DESTINATION, cluster, name);
    }

    private static Node subscription(UUID cluster, String name) {
        return new Node(Type.SUBSCRIPTION, cluster, name);
    }

    private static KnownClient produces(String application, String destination) {
        return client(Kind.PRODUCE, application, destination, "");
    }

    private static KnownClient consumes(String application, String destination, String subscription) {
        return client(
                Kind.CONSUME,
                application,
                destination == null ? "" : destination,
                subscription == null ? "" : subscription);
    }

    private static KnownClient client(Kind kind, String application, String destination, String subscription) {
        return new KnownClient(
                new Client(kind, new ApplicationName(application, By.CLIENT_ID), destination, subscription),
                Instant.EPOCH,
                Instant.EPOCH);
    }

    private static KnownRoute route(RouteKind kind, String source, String target) {
        return new KnownRoute(EU, kind, "r", source, target, true, Instant.EPOCH, Instant.EPOCH);
    }
}
