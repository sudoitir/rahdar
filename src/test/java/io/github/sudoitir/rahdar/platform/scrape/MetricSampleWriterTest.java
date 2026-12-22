package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKindStore;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * What {@link MetricSampleWriter} records per queue per sweep.
 *
 * <p>The set is pinned deliberately: {@code deliveringCount} is what separates a stalled
 * consumer from a starved one (ADR-0089), so silently dropping it would not fail any
 * verdict test — both would simply become {@code STARVED} — while making the product
 * unable to tell an operator which of two opposite things to go and do.
 */
class MetricSampleWriterTest extends PostgresIntegrationTest {

    @Autowired
    MetricSampleWriter writer;

    @Autowired
    MetricSeriesIds ids;

    @Autowired
    ClusterKindStore kindStore;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    private UUID clusterId;
    private UUID nodeId;

    @AfterEach
    void tearDown() {
        if (clusterId != null) {
            clusters.deleteById(clusterId);
            clusterId = null;
        }
    }

    @Test
    void aSeriesRemovedWhileItsIdIsHeldIsMadeAgain() {
        MetricSeriesIds.Key key = new MetricSeriesIds.Key("QUEUE", "q", "m", UUID.randomUUID(), null);
        MetricSeriesIds.Key other = new MetricSeriesIds.Key("QUEUE", "other", "m", key.clusterId(), UUID.randomUUID());
        Instant now = Instant.now();
        long first = ids.of(List.of(key, other), now).get(key);
        assertThat(ids.of(List.of(key), now)).containsEntry(key, first);
        jdbc.update("DELETE FROM metric_series WHERE id = :id", Map.of("id", first));

        assertThat(ids.forgetRemoved(List.of(key, other))).containsExactly(key);

        assertThat(ids.of(List.of(key), now).get(key)).isNotEqualTo(first);
        jdbc.update("DELETE FROM metric_series WHERE cluster_id = :c", Map.of("c", key.clusterId()));
    }

    @Test
    void recordsSixMetricsPerQueue() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        nodeId = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "node-1"))
                .getId();

        writer.appendQueueSamples(List.of(new QueueRow(
                clusterId,
                nodeId,
                "orders",
                "orders",
                "ANYCAST",
                true,
                42L,
                3,
                7,
                1,
                900,
                850,
                5,
                false,
                "artemis.queue",
                Map.of())));

        assertThat(metricsWritten())
                .containsExactlyInAnyOrder(
                        "openbroker.backlog",
                        "openbroker.consumer.count",
                        "openbroker.enqueued",
                        "openbroker.acknowledged",
                        "openbroker.in_flight",
                        "openbroker.expired");
        assertThat(valueOf("openbroker.in_flight")).isEqualTo(7.0);
        assertThat(valueOf("openbroker.expired")).isEqualTo(5.0);
    }

    @Test
    void aCounterThatOneReadLeftOutIsNotRecordedAsZero() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        nodeId = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "node-1"))
                .getId();
        Attributes read = Attributes.builder()
                .put(MetricKeys.BACKLOG, MetricValue.exact(40))
                .put(MetricKeys.ACKNOWLEDGED, MetricValue.exact(0))
                .build();
        Resource queue =
                new Resource(ResourceId.of("artemis.queue", "orders"), read, List.of(), List.of(), Instant.now());

        writer.appendQueueSamples(List.of(QueueRow.of(clusterId, nodeId, queue)));

        assertThat(metricsWritten())
                .contains("openbroker.backlog", "openbroker.acknowledged")
                .doesNotContain("openbroker.enqueued", "openbroker.expired");
    }

    @Test
    void aBacklogTheSystemDidNotGiveIsNotRecordedAsZero() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        nodeId = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "node-1"))
                .getId();

        writer.appendQueueSamples(List.of(new QueueRow(
                clusterId,
                nodeId,
                "orders",
                "orders",
                "ANYCAST",
                true,
                null,
                3,
                7,
                1,
                900,
                850,
                5,
                false,
                "kafka.group-topic",
                Map.of())));

        assertThat(metricsWritten())
                .containsExactlyInAnyOrder(
                        "openbroker.consumer.count",
                        "openbroker.enqueued",
                        "openbroker.acknowledged",
                        "openbroker.in_flight",
                        "openbroker.expired");
    }

    @Test
    void aCounterTheSystemDoesNotDeclareIsNotStored() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        nodeId = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "node-1"))
                .getId();
        kindStore.replace(
                clusterId,
                List.of(new KindInfo(
                        KindId.of("kafka.group-topic"),
                        new KindName("Group topic", "Group topics"),
                        ResourceClass.SUBSCRIPTION,
                        null,
                        Set.of("openbroker.backlog", "openbroker.consumer.count"))));

        writer.appendQueueSamples(List.of(new QueueRow(
                clusterId,
                nodeId,
                "orders",
                "orders",
                "ANYCAST",
                true,
                42L,
                3,
                0,
                0,
                0,
                0,
                0,
                false,
                "kafka.group-topic",
                Map.of())));

        assertThat(metricsWritten()).containsExactlyInAnyOrder("openbroker.backlog", "openbroker.consumer.count");
    }

    @Test
    void writesNothingForAnEmptySweep() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();

        writer.appendQueueSamples(List.of());

        assertThat(metricsWritten()).isEmpty();
    }

    @Test
    void aSecondSweepInsideTheHeartbeatStoresNothingMore() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        nodeId = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "node-1"))
                .getId();
        QueueRow first = row(42L, 900);
        writer.appendQueueSamples(List.of(first));
        writer.appendQueueSamples(List.of(row(99L, 1_900)));

        assertThat(metricsWritten()).hasSize(6);
        assertThat(valueOf("openbroker.backlog")).isEqualTo(42.0);
        assertThat(valueOf("openbroker.enqueued")).isEqualTo(900.0);
    }

    private QueueRow row(long backlog, long enqueued) {
        return new QueueRow(
                clusterId,
                nodeId,
                "orders",
                "orders",
                "ANYCAST",
                true,
                backlog,
                3,
                7,
                1,
                enqueued,
                850,
                5,
                false,
                "artemis.queue",
                Map.of());
    }

    private List<String> metricsWritten() {
        return jdbc.queryForList(
                "SELECT metric FROM metric_recent JOIN metric_series s ON s.id = series_id WHERE cluster_id = :c",
                Map.of("c", clusterId),
                String.class);
    }

    private double valueOf(String metric) {
        return jdbc.queryForObject(
                "SELECT value FROM metric_recent JOIN metric_series s ON s.id = series_id"
                        + " WHERE cluster_id = :c AND metric = :m",
                Map.of("c", clusterId, "m", metric),
                Double.class);
    }
}
