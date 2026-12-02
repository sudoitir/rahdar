package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKindStore;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqModule;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A replica that holds no connection to a cluster, and never loaded its kinds itself, still names a virtual host's
 * queue by the queue and not by its virtual host, so the permission filter checks the right name.
 */
class NonOwningReplicaTest extends PostgresIntegrationTest {

    @MockitoBean
    BrokerGateway gateway;

    @Autowired
    CrossNodeAggregator aggregator;

    @Autowired
    ClusterKindStore store;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    private UUID clusterId;

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    @Test
    void aVirtualHostQueueIsNamedByItsQueueFromKindsAnotherReplicaStored() {
        when(gateway.cluster(any())).thenThrow(new IllegalStateException("this replica holds no connection"));
        clusterId = clusters.save(new ClusterEntity(RabbitMqModule.SYSTEM, "r-" + UUID.randomUUID(), null, null))
                .getId();
        UUID nodeId = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "node-1"))
                .getId();
        KindId vhost = KindId.of("rabbitmq.vhost");
        KindId queue = KindId.of("rabbitmq.classic-queue");
        store.replace(
                clusterId,
                List.of(
                        new KindInfo(
                                vhost, new KindName("virtual host", "virtual hosts"), ResourceClass.NAMESPACE, null),
                        new KindInfo(queue, new KindName("queue", "queues"), ResourceClass.SUBSCRIPTION, vhost)));
        jdbc.update("""
                INSERT INTO subscription_snapshot
                  (node_id, subscription, cluster_id, destination, kind, native_attributes,
                   consumer_count, backlog, in_flight, paused)
                VALUES (:n, 'shop/orders', :c, NULL, 'rabbitmq.classic-queue',
                        jsonb_build_object('rahdar.path', 'shop/orders'), 0, 5, 0, false)
                """, Map.of("n", nodeId, "c", clusterId));

        List<SubscriptionView> rows = aggregator.rollUp(clusterId);

        assertThat(rows).singleElement().satisfies(v -> {
            assertThat(v.name()).isEqualTo("orders");
            assertThat(v.kindLabel().singular()).isEqualTo("queue");
        });
    }
}
