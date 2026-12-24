package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.platform.clusters.NodeCapacity.Day;
import io.github.sudoitir.rahdar.platform.clusters.NodeCapacity.Measure;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each day keeps the reading that was nearest to the broker's own bound. */
class NodeCapacityTest extends PostgresIntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    private final Instant start = Instant.now();
    private UUID cluster;
    private UUID node;
    private int reads;

    @BeforeEach
    void aNode() {
        cluster = clusters.save(new ClusterEntity("artemis", "capacity-" + UUID.randomUUID(), null, null))
                .getId();
        node = nodes.save(BrokerNodeEntity.fromSeed(
                        cluster, "a", "NONE", UUID.randomUUID().toString()))
                .getId();
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(cluster);
    }

    private NodeCapacity at(Duration later) {
        return new NodeCapacity(jdbc, Clock.fixed(start.plus(later), ZoneOffset.UTC));
    }

    /** Each on a recorder of its own, as after a restart, so none is skipped as too soon. */
    private void read(Attributes attributes) {
        at(Duration.ofHours(reads++)).record(node, attributes);
    }

    private static Attributes disk(double free, double limit) {
        return Attributes.builder()
                .put(MetricKeys.NODE_DISK_FREE, MetricValue.exact(free))
                .put(MetricKeys.NODE_DISK_FREE_LIMIT, MetricValue.exact(limit))
                .build();
    }

    private static Attributes store(double used, double limit) {
        return Attributes.builder()
                .put(MetricKeys.NODE_STORE_USED, MetricValue.exact(used))
                .put(MetricKeys.NODE_STORE_LIMIT, MetricValue.exact(limit))
                .build();
    }

    private Day only() {
        assertThat(at(Duration.ZERO).ofCluster(cluster)).hasSize(1);
        return at(Duration.ZERO).ofCluster(cluster).getFirst();
    }

    @Test
    void theFullestReadingOfTheDayStays() {
        read(store(50, 100));
        read(store(80, 100));
        read(store(60, 100));

        assertThat(only().measure()).isEqualTo(Measure.STORE_USED);
        assertThat(only().value()).isEqualTo(80);
        assertThat(only().latest()).isEqualTo(60);
    }

    @Test
    void freeSpaceIsWorstWhenItIsLeast() {
        read(disk(500, 50));
        read(disk(200, 50));
        read(disk(400, 50));

        assertThat(only().value()).isEqualTo(200);
        assertThat(only().bound()).isEqualTo(50);
    }

    @Test
    void whatHasNoBoundOrWasNotMeasuredIsNotKept() {
        read(Attributes.builder()
                .put(MetricKeys.NODE_DISK_USAGE, MetricValue.exact(0))
                .put(MetricKeys.NODE_DISK_USAGE_LIMIT, MetricValue.exact(0.9))
                .build());
        read(store(50, 0));
        read(Attributes.builder()
                .put(MetricKeys.NODE_DISK_USAGE, MetricValue.exact(0.5))
                .build());

        assertThat(at(Duration.ZERO).ofCluster(cluster)).isEmpty();
    }

    @Test
    void aNodeIsKeptOnlyEveryFewMinutes() {
        NodeCapacity capacity = at(Duration.ZERO);
        capacity.record(node, store(50, 100));
        capacity.record(node, store(90, 100));

        assertThat(only().value()).isEqualTo(50);
    }

    @Test
    void aNodeThatWasRemovedMeanwhileRecordsNothing() {
        at(Duration.ZERO).record(UUID.randomUUID(), store(50, 100));

        assertThat(at(Duration.ZERO).ofCluster(cluster)).isEmpty();
    }
}
