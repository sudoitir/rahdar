package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames.Name;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@link DestinationNames} against a real Postgres: replaced on each read, kept on a failure, searched literally. */
class DestinationNamesTest extends PostgresIntegrationTest {

    @Autowired
    DestinationNames names;

    @Autowired
    ClusterRepository clusters;

    private UUID clusterId;

    @BeforeEach
    void cluster() {
        clusterId = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "k-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private Name topic(String name) {
        return new Name(clusterId, "kafka.topic", "topic", name);
    }

    @Test
    void aNewTopicBecomesFindableAndADeletedOneIsRemoved() {
        names.replace(clusterId, List.of(topic("orders"), topic("payments")));
        assertThat(names.matching(List.of(clusterId), "ord", 10))
                .extracting(Name::name)
                .containsExactly("orders");

        names.replace(clusterId, List.of(topic("payments"), topic("orders.dlq")));

        assertThat(names.matching(List.of(clusterId), "ord", 10))
                .extracting(Name::name)
                .containsExactly("orders.dlq");
        assertThat(names.matching(List.of(clusterId), "pay", 10))
                .extracting(Name::name)
                .containsExactly("payments");
    }

    @Test
    void aReadThatReachedOnlySomeNodesAddsWhatItFoundAndRemovesNothing() {
        names.replace(clusterId, List.of(topic("orders"), topic("payments")));

        names.partial(clusterId, List.of(topic("refunds")), "One node did not answer.");

        assertThat(names.matching(List.of(clusterId), "s", 10))
                .extracting(Name::name)
                .containsExactlyInAnyOrder("orders", "payments", "refunds");
    }

    @Test
    void aFailedReadKeepsTheLastNames() {
        names.replace(clusterId, List.of(topic("orders")));

        names.failed(clusterId, "Listing failed.");

        assertThat(names.matching(List.of(clusterId), "orders", 10)).hasSize(1);
    }

    @Test
    void theTextIsMatchedCaseInsensitivelyAndLiterally() {
        names.replace(clusterId, List.of(topic("Orders_v1"), topic("ordersXv1"), topic("100%")));

        assertThat(names.matching(List.of(clusterId), "ORDERS_V", 10))
                .extracting(Name::name)
                .containsExactly("Orders_v1");
        assertThat(names.matching(List.of(clusterId), "%", 10))
                .extracting(Name::name)
                .containsExactly("100%");
    }

    @Test
    void aClusterNotAskedAboutIsNotSearched() {
        names.replace(clusterId, List.of(topic("orders")));

        assertThat(names.matching(List.of(UUID.randomUUID()), "orders", 10)).isEmpty();
        assertThat(names.matching(List.of(), "orders", 10)).isEmpty();
    }

    @Test
    void everyNameOfTheClusterIsReadInOneQueryAndTheListingStatusIsKept() {
        assertThat(names.status(clusterId).listed()).isFalse();

        names.replace(clusterId, List.of(topic("payments"), topic("orders")));

        assertThat(names.ofCluster(clusterId)).extracting(Name::name).containsExactly("orders", "payments");
        assertThat(names.ofCluster(UUID.randomUUID())).isEmpty();
        assertThat(names.status(clusterId).listed()).isTrue();
        assertThat(names.status(clusterId).failure()).isNull();

        names.failed(clusterId, "broker down");

        assertThat(names.status(clusterId).failure()).isEqualTo("broker down");
        assertThat(names.status(clusterId).listed()).isTrue();
    }

    @Test
    void theNamespacesOfANameAreKept() {
        Name exchange =
                new Name(clusterId, "rabbitmq.exchange", "exchange", "orders", List.of("prod/orders", "test/orders"));
        names.replace(clusterId, List.of(exchange, topic("payments")));

        assertThat(names.ofCluster(clusterId)).containsExactly(exchange, topic("payments"));
        assertThat(names.matching(List.of(clusterId), "ord", 10)).containsExactly(exchange);
    }

    @Test
    void theLimitCapsTheRows() {
        names.replace(clusterId, List.of(topic("a1"), topic("a2"), topic("a3")));

        assertThat(names.matching(List.of(clusterId), "a", 2)).hasSize(2);
    }
}
