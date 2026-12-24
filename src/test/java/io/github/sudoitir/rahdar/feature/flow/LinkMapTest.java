package io.github.sudoitir.rahdar.feature.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Kind;
import io.github.sudoitir.rahdar.feature.flow.FarEnds.Address;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.RouteKind;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.Client;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownClient;
import io.github.sudoitir.rahdar.feature.flow.KnownLinks.KnownRoute;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Known;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Link;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Node;
import io.github.sudoitir.rahdar.feature.flow.LinkMap.Type;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LinkMapTest {

    private static final UUID EU = UUID.randomUUID();
    private static final UUID US = UUID.randomUUID();
    private static final FarEnds ENDS = new FarEnds(List.of(
            new Address(EU, "amqp://rabbit-eu.example:5672"), new Address(US, "amqp://rabbit-us.example:5672")));

    @Test
    void followsMessagesFromTheWriterToTheReader() {
        LinkMap map = map(known(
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
                known(
                        EU,
                        List.of(consumes("audit", null, "shop/other")),
                        List.of(
                                route(RouteKind.BINDING, "shop/orders", "shop/orders.eu"),
                                route(
                                        RouteKind.SHOVEL,
                                        "shop/orders.eu",
                                        "amqp://rabbit-us.example:5672/shop orders.us"))),
                known(US, List.of(consumes("billing", null, "shop/orders.us")), List.of()));

        assertThat(map.after(List.of(destination(EU, "shop/orders"))))
                .containsExactly(
                        subscription(EU, "shop/orders.eu"), subscription(US, "shop/orders.us"), app("billing"));
    }

    @Test
    void aFederatedExchangeGetsItsMessagesFromTheOtherCluster() {
        LinkMap map = map(
                known(EU, List.of(produces("shop", "%2F/orders")), List.of()),
                known(
                        US,
                        List.of(),
                        List.of(route(RouteKind.FEDERATION, "amqp://rabbit-eu.example orders", "%2F/orders"))));

        assertThat(map.after(List.of(app("shop"))))
                .containsExactly(destination(EU, "%2F/orders"), destination(US, "%2F/orders"));
    }

    /** As a real broker lists it: the source by loopback, the default virtual host left out. */
    @Test
    void aShovelsOwnBrokerIsTheClusterItRunsOn() {
        for (String own : List.of("amqp://localhost:5672", "amqp://127.0.0.1", "amqp://localhost/%2F")) {
            LinkMap map = map(
                    known(
                            EU,
                            List.of(),
                            List.of(
                                    route(RouteKind.BINDING, "%2F/orders", "%2F/orders.eu"),
                                    route(
                                            RouteKind.SHOVEL,
                                            own + " orders.eu",
                                            "amqp://rabbit-us.example:5672 orders.replica"))),
                    known(US, List.of(consumes("billing", null, "%2F/orders.replica")), List.of()));

            assertThat(map.after(List.of(destination(EU, "%2F/orders"))))
                    .as(own)
                    .containsExactly(
                            subscription(EU, "%2F/orders.eu"), subscription(US, "%2F/orders.replica"), app("billing"));
        }
    }

    @Test
    void loopbackOnAPortTheClusterDoesNotUseIsAnotherBroker() {
        LinkMap map =
                map(known(EU, List.of(), List.of(route(RouteKind.SHOVEL, "v/a", "amqp://localhost:5673/v relay"))));

        assertThat(map.after(List.of(destination(EU, "v/a"))))
                .containsExactly(new Node(Type.ELSEWHERE, EU, "amqp://localhost:5673/v relay"));
    }

    @Test
    void stopsAtAFarEndItDoesNotKnow() {
        LinkMap map = map(known(
                EU,
                List.of(),
                List.of(
                        route(RouteKind.SHOVEL, "shop/orders", "amqp://elsewhere.example/shop orders"),
                        route(RouteKind.BRIDGE, "stock", "stock"))));

        assertThat(map.after(List.of(destination(EU, "shop/orders"))))
                .containsExactly(new Node(Type.ELSEWHERE, EU, "amqp://elsewhere.example/shop orders"));
        assertThat(map.after(List.of(destination(EU, "stock"))))
                .containsExactly(new Node(Type.ELSEWHERE, EU, "r stock"));
    }

    @Test
    void endsWhenMessagesGoInACircle() {
        LinkMap map = map(known(EU, List.of(produces("shop", "orders"), consumes("shop", "orders", null)), List.of()));

        assertThat(map.after(List.of(app("shop")))).containsExactly(destination(EU, "orders"));
    }

    @Test
    void whatFailedOrExpiredIsNobodysInput() {
        LinkMap map = map(known(EU, List.of(), List.of(route(RouteKind.DEAD_LETTER, "orders", "DLQ"))));

        assertThat(map.links()).isEmpty();
    }

    @Test
    void oneApplicationOnTwoClustersIsOneOnlyByAClientIdOfItsOwn() {
        assertThat(LinkMap.application(EU, new ApplicationName("billing", By.CLIENT_ID)))
                .isEqualTo(LinkMap.application(US, new ApplicationName("billing", By.CLIENT_ID)));
        assertThat(LinkMap.application(EU, new ApplicationName("rabbitConnectionFactory", By.CLIENT_ID)))
                .isNotEqualTo(LinkMap.application(US, new ApplicationName("rabbitConnectionFactory", By.CLIENT_ID)));
        assertThat(LinkMap.application(EU, new ApplicationName("admin", By.USER)))
                .isNotEqualTo(LinkMap.application(US, new ApplicationName("admin", By.USER)));
        assertThat(LinkMap.application(EU, new ApplicationName("10.0.0.5", By.HOST)))
                .isNotEqualTo(LinkMap.application(US, new ApplicationName("10.0.0.5", By.HOST)));
    }

    @Test
    void aClustersPartIsWhatIsOnItWithoutTheApplicationsThatUseIt() {
        LinkMap map = map(
                known(EU, List.of(produces("shop", "orders")), List.of()),
                known(US, List.of(produces("stock", "items")), List.of()));

        assertThat(map.of(EU)).containsExactly(destination(EU, "orders"));
    }

    @Test
    void aConsumerOnAWildcardGetsWhatIsSentToTheAddressesItCovers() {
        List<KnownClient> clients = List.of(produces("shop", "orders.eu"), consumes("audit", "orders.#", null));

        assertThat(map(new Known(
                                EU,
                                clients,
                                List.of(),
                                null,
                                LinkMap.wildcards(EU, clients, List.of(), 10, () -> true)))
                        .after(List.of(app("shop"))))
                .containsExactly(destination(EU, "orders.eu"), destination(EU, "orders.#"), app("audit"));
        assertThat(map(known(EU, clients, List.of())).after(List.of(app("shop"))))
                .containsExactly(destination(EU, "orders.eu"));
    }

    @ParameterizedTest
    @CsvSource({
        "orders.#,orders",
        "orders.#,orders.eu.new",
        "#.eu,orders.eu",
        "*.eu,orders.eu",
        "#,orders",
        "a.*.c,a.b.c"
    })
    void aWildcardFindsEveryAddressItCovers(String wildcard, String address) {
        List<KnownClient> clients =
                List.of(produces("shop", address), produces("shop", "ordersother"), consumes("audit", wildcard, null));

        assertThat(LinkMap.wildcards(EU, clients, List.of(), 10, () -> true))
                .contains(new LinkMap.Link(destination(EU, address), destination(EU, wildcard), LinkMap.WILDCARD));
    }

    @Test
    void manyWildcardsOverManyAddressesAreJoinedInTimeAndWithinTheLimit() {
        List<KnownClient> clients = IntStream.range(0, 10_000)
                .boxed()
                .flatMap(i -> Stream.of(
                        produces("shop", "site." + i + ".temperature"), consumes("reader", "site." + i + ".#", null)))
                .toList();

        assertThat(assertTimeoutPreemptively(
                        Duration.ofSeconds(20),
                        () -> LinkMap.wildcards(EU, clients, List.of(), Integer.MAX_VALUE, () -> true)))
                .hasSize(10_000);
        assertThat(LinkMap.wildcards(EU, clients, List.of(), 7, () -> true)).hasSize(7);
        assertThat(LinkMap.wildcards(EU, clients, List.of(), 7, () -> false)).isEmpty();
    }

    @Test
    void theSameUnknownAddressOnTwoClustersJoinsNothing() {
        LinkMap map = map(
                known(EU, List.of(), List.of(route(RouteKind.SHOVEL, "v/a", "amqp://localhost:5673 relay"))),
                known(US, List.of(), List.of(route(RouteKind.SHOVEL, "amqp://localhost:5673 relay", "v/b"))));

        assertThat(map.after(List.of(destination(EU, "v/a"))))
                .containsExactly(new Node(Type.ELSEWHERE, EU, "amqp://localhost:5673 relay"));
    }

    @Test
    void federationWithoutAVirtualHostMeansTheOneItIsSetUpIn() {
        LinkMap map = map(known(
                US, List.of(), List.of(route(RouteKind.FEDERATION, "amqp://rabbit-eu.example orders", "shop/orders"))));

        assertThat(map.before(List.of(destination(US, "shop/orders")))).containsExactly(destination(EU, "shop/orders"));
    }

    @Test
    void aNameThatIsAQueueAndAnExchangeIsFollowedAsBoth() {
        LinkMap map = map(
                known(EU, List.of(), List.of(route(RouteKind.SHOVEL, "v/a", "amqp://rabbit-us.example/v orders"))),
                known(
                        US,
                        List.of(consumes("billing", null, "v/orders")),
                        List.of(route(RouteKind.BINDING, "v/orders", "v/copy"))));

        assertThat(map.after(List.of(destination(EU, "v/a"))))
                .contains(subscription(US, "v/orders"), destination(US, "v/orders"), subscription(US, "v/copy"));
    }

    /** As a broker lists a running link: an exchange and a queue of its own beside the exchange, and a consumer. */
    @Test
    void whatFederationSetsUpForItselfIsNotOnTheMap() {
        String own = "%2F/federation%3A%20stock%20-%3E%20rabbit%40eu";
        String consumer = "Federation link (upstream: us, policy: stock-from-us)";
        Known upstream = known(
                US,
                List.of(consumes(consumer, null, own), consumes("shop", null, "%2F/stock.us")),
                List.of(
                        route(RouteKind.BINDING, "%2F/stock", "%2F/stock.us"),
                        route(RouteKind.EXCHANGE_BINDING, "%2F/stock", own + "%20B"),
                        route(RouteKind.BINDING, own + "%20B", own)));
        KnownRoute link = route(RouteKind.FEDERATION, "amqp://rabbit-us.example:5672 stock", "%2F/stock");

        assertThat(map(upstream, known(EU, List.of(), List.of(link))).after(List.of(destination(US, "%2F/stock"))))
                .containsExactlyInAnyOrder(subscription(US, "%2F/stock.us"), destination(EU, "%2F/stock"), app("shop"));
        // Without the link, nothing else tells that a broker elsewhere takes the messages.
        assertThat(map(upstream).after(List.of(destination(US, "%2F/stock")))).contains(app(consumer));
    }

    /** Several brokers' readers can have one name, so to hide them could hide the one nobody knows of. */
    @Test
    void aLinksOwnReaderOfAQueueStaysOnTheMap() {
        String reader = "Federation link (upstream: us, policy: p)";
        LinkMap map = map(
                known(US, List.of(consumes(reader, null, "v/jobs")), List.of()),
                known(
                        EU,
                        List.of(),
                        List.of(route(RouteKind.FEDERATION, "amqp://rabbit-us.example:5672/v jobs", "v/jobs"))));

        assertThat(map.after(List.of(subscription(US, "v/jobs"))))
                .containsExactlyInAnyOrder(destination(EU, "v/jobs"), app(reader));
    }

    @Test
    void aFederatedExchangesOwnQueuesStayWhereOneOfThemIsForABrokerNobodyKnows() {
        String known = "v/federation%3A%20orders%20-%3E%20rabbit%40eu";
        String unknown = "v/federation%3A%20orders%20-%3E%20rabbit%40far";
        // A queue has the exchange's name, and the upstream was renamed: still one cluster that takes the messages.
        Known upstream = known(
                US,
                List.of(
                        consumes("eu", null, known),
                        consumes("far", null, unknown),
                        consumes("shop", null, "v/orders")),
                List.of(route(RouteKind.BINDING, "v/orders", "v/orders")));
        KnownRoute link = route(RouteKind.FEDERATION, "amqp://rabbit-us.example:5672/v orders", "v/orders");
        KnownRoute renamed = new KnownRoute(
                US, RouteKind.FEDERATION, "old", link.source(), link.target(), true, Instant.EPOCH, Instant.EPOCH);

        assertThat(map(upstream, known(EU, List.of(), List.of(link, renamed))).has(subscription(US, unknown)))
                .isTrue();
    }

    @Test
    void aLinkThatIsGoneExplainsNoQueue() {
        String own = "v/federation%3A%20orders%20-%3E%20rabbit%40far";
        Known upstream = known(
                US, List.of(consumes("far", null, own)), List.of(route(RouteKind.EXCHANGE_BINDING, "v/orders", "v/b")));
        KnownRoute link = route(RouteKind.FEDERATION, "amqp://rabbit-us.example:5672/v orders", "v/orders");

        assertThat(map(upstream, new Known(EU, List.of(), List.of(link), Instant.EPOCH, List.of()))
                        .has(subscription(US, own)))
                .isFalse();
        assertThat(map(upstream, new Known(EU, List.of(), List.of(link), Instant.EPOCH.plusSeconds(60), List.of()))
                        .has(subscription(US, own)))
                .isTrue();
    }

    @Test
    void aReaderOfAQueueWildcardGetsWhatIsSentToEachQueueItCovers() {
        List<KnownClient> clients =
                List.of(client(Kind.PRODUCE, "shop", "orders.eu", "orders.eu"), consumes("audit", null, "orders.>"));

        assertThat(LinkMap.wildcards(EU, clients, List.of(), 10, () -> true))
                .containsExactly(
                        new Link(subscription(EU, "orders.eu"), subscription(EU, "orders.>"), LinkMap.WILDCARD));
    }

    @Test
    void aWriterThatSendsToAQueueItselfIsLinkedToTheQueue() {
        LinkMap map = map(known(
                EU,
                List.of(client(Kind.PRODUCE, "shop", "orders", "orders"), consumes("billing", null, "orders")),
                List.of()));

        assertThat(map.after(List.of(app("shop")))).containsExactly(subscription(EU, "orders"), app("billing"));
        assertThat(map.before(List.of(app("billing")))).containsExactly(subscription(EU, "orders"), app("shop"));
    }

    private static LinkMap map(Known... clusters) {
        return LinkMap.of(List.of(clusters), ENDS, (type, cluster, name) -> true);
    }

    private static Known known(UUID cluster, List<KnownClient> clients, List<KnownRoute> routes) {
        return new Known(cluster, clients, routes, null, List.of());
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
