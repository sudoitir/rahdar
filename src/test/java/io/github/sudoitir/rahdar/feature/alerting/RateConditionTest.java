package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.alerting.AlertCondition.Evaluation;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** {@link RateCondition} against real snapshot and sample rows. */
class RateConditionTest extends PostgresIntegrationTest {

    @Autowired
    RateCondition condition;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    private UUID clusterId;
    private UUID first;
    private UUID second;

    @BeforeEach
    void cluster() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        first = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "node-1"))
                .getId();
        second = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n2", "NONE", "node-2"))
                .getId();
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(clusterId);
    }

    private void queue(UUID node, String name, String address) {
        jdbc.update("""
                INSERT INTO subscription_snapshot (node_id, subscription, cluster_id, destination, kind, backlog)
                VALUES (:n, :q, :c, :a, 'artemis.queue', 1)
                """, Map.of("n", node, "q", name, "c", clusterId, "a", address));
    }

    private void samples(UUID node, String queue, long olderAgo, double older, long newerAgo, double newer) {
        sample(node, queue, olderAgo, older);
        sample(node, queue, newerAgo, newer);
    }

    private void sample(UUID node, String queue, long secondsAgo, double value) {
        jdbc.update(
                """
                INSERT INTO metric_sample (ts, value, subject_kind, subject_path, metric, cluster_id, node_id)
                VALUES (:ts, :v, 'QUEUE', :q, 'openbroker.enqueued', :c, :n)
                """,
                Map.of(
                        "ts",
                        Timestamp.from(Instant.now().minusSeconds(secondsAgo)),
                        "v",
                        value,
                        "q",
                        queue,
                        "c",
                        clusterId,
                        "n",
                        node));
    }

    private Evaluation above(double threshold, String scope) {
        return condition.evaluate(
                clusterId,
                new AlertRuleSpec(UUID.randomUUID(), true, "openbroker.enqueued", "GT", threshold, scope, null));
    }

    @Test
    void aQueueOnlyTheFullSweepReadsFires() {
        queue(first, "late", "late");
        samples(first, "late", 310, 0, 10, 30_000);

        assertThat(above(50, null).active()).containsKey("subscription:late");
    }

    @Test
    void theFirstReadingAfterAnOutageDoesNotResolveAnAlert() {
        queue(first, "orders", "orders");
        samples(first, "orders", 400, 0, 340, 6_000);
        sample(first, "orders", 5, 6_100); // back after five and a half minutes

        assertThat(above(50, null).unknown()).containsOnlyKeys("subscription:orders");

        sample(second, "orders", 5, 0); // another node's samples do not count
        assertThat(above(50, null).universe()).isEmpty();
    }

    @Test
    void anOutageAlmostAsLongAsTheWindowIsStillAnOutage() {
        queue(first, "orders", "orders");
        samples(first, "orders", 935, 0, 875, 6_000);
        sample(first, "orders", 5, 6_100);

        assertThat(above(50, null).unknown()).containsOnlyKeys("subscription:orders");
    }

    @Test
    void aSweepRightAfterTheRegularReadingDoesNotMakeTheNextOneLookLikeAnOutage() {
        queue(first, "orders", "orders");
        sample(first, "orders", 245, 0);
        sample(first, "orders", 125, 12_000);
        sample(first, "orders", 110, 13_500);
        sample(first, "orders", 5, 24_000);

        assertThat(above(50, null).active()).containsKey("subscription:orders");
    }

    @Test
    void aCounterResetIsUnknownNotAHugeRate() {
        queue(first, "orders", "orders");
        samples(first, "orders", 70, 1_000_000, 10, 5);

        Evaluation result = above(100, null);

        assertThat(result.active()).isEmpty();
        assertThat(result.universe()).isEmpty();
        assertThat(result.unknown()).containsOnlyKeys("subscription:orders");
    }

    @Test
    void aRuleJudgesOnlyTheDestinationAndNodeItNames() {
        queue(first, "a", "wanted");
        queue(first, "b", "other");
        queue(second, "a", "wanted");
        samples(first, "a", 70, 0, 10, 6_000);
        samples(first, "b", 70, 0, 10, 6_000);
        samples(second, "a", 70, 0, 10, 60);

        assertThat(above(50, "{\"destinationPattern\":\"wanted\"}").universe()).containsExactly("subscription:a");
        Evaluation onSecond = above(50, "{\"node\":\"" + second + "\"}");
        assertThat(onSecond.universe()).containsExactly("node:" + second + "/subscription:a");
        assertThat(onSecond.active()).isEmpty();
    }

    @Test
    void aNodeWhosePartnerTookOverNoLongerHoldsAnAlertOpen() {
        jdbc.update("UPDATE broker_node SET native_node_id = 'pair' WHERE cluster_id = :c", Map.of("c", clusterId));
        queue(first, "orders", "orders");
        queue(second, "orders", "orders");
        samples(first, "orders", 700, 0, 640, 60_000);
        samples(second, "orders", 70, 0, 10, 60);

        Evaluation onLostNode = above(50, "{\"node\":\"" + first + "\"}");
        assertThat(onLostNode.universe()).isEmpty();
        assertThat(onLostNode.unknown()).isEmpty();
        assertThat(above(50, null).universe()).containsExactly("subscription:orders");
    }

    @Test
    void aQueueWithASilentNodeIsUnknownBecauseItsRateWouldBeTooLow() {
        queue(first, "orders", "orders");
        queue(second, "orders", "orders");
        samples(first, "orders", 70, 0, 10, 60);

        assertThat(above(50, null).unknown()).containsOnlyKeys("subscription:orders");
    }
}
