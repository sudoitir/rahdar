package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.feature.alerting.AlertCondition.Evaluation;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A node near a limit fires for that node; a node that reports no limit is outside the rule. */
class NodeLoadConditionTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

    private final NodeLoads loads = new NodeLoads();
    private final NodeLoadCondition condition = new NodeLoadCondition(loads);

    private static AlertRuleSpec rule(String metric) {
        return new AlertRuleSpec(UUID.randomUUID(), true, metric, "GT", 0.8, null, null);
    }

    private static Attributes store(double used, double limit) {
        return Attributes.builder()
                .put(MetricKeys.NODE_STORE_USED, MetricValue.estimate(used))
                .put(MetricKeys.NODE_STORE_LIMIT, MetricValue.exact(limit))
                .build();
    }

    @Test
    void itSupportsTheNodeLoadMetricsOnly() {
        assertThat(condition.supports(rule("openbroker.node.memory"))).isTrue();
        assertThat(condition.supports(rule("openbroker.node.store"))).isTrue();
        assertThat(condition.supports(rule("activemq.node.temp_store"))).isTrue();
        assertThat(condition.supports(rule("BACKLOG"))).isFalse();
        assertThat(condition.supports(new AlertRuleSpec(null, false, null, null, null, null, "SPLIT_BRAIN")))
                .isFalse();
    }

    @Test
    void aStoreAboveTheThresholdFiresForThatNodeOnly() {
        loads.record(CLUSTER, A, store(850, 1000));
        loads.record(CLUSTER, B, store(100, 1000));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("openbroker.node.store"));

        assertThat(evaluation.universe()).containsExactlyInAnyOrder("node:" + A, "node:" + B);
        assertThat(evaluation.active()).containsOnlyKeys("node:" + A);
        assertThat(evaluation.active().get("node:" + A)).isEqualTo(0.85);
    }

    @Test
    void aNodeThatReportsNoLimitIsUnavailableAndNeitherFiresNorResolves() {
        loads.record(
                CLUSTER,
                A,
                Attributes.builder()
                        .put(MetricKeys.NODE_STORE_USED, MetricValue.estimate(900))
                        .build());

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("openbroker.node.store"));

        assertThat(evaluation.universe()).isEmpty();
        assertThat(evaluation.active()).isEmpty();
    }

    @Test
    void aLimitOfZeroIsNoLimit() {
        loads.record(CLUSTER, A, store(10, 0));

        assertThat(condition.evaluate(CLUSTER, rule("openbroker.node.store")).universe())
                .isEmpty();
    }

    @Test
    void theTemporaryStoreIsReadFromTheDriversOwnKeys() {
        loads.record(
                CLUSTER,
                A,
                Attributes.builder()
                        .put(
                                AttributeKey.of("activemq.node.temp_store.used", MetricValue.class),
                                MetricValue.estimate(90))
                        .put(
                                AttributeKey.of("activemq.node.temp_store.limit", MetricValue.class),
                                MetricValue.exact(100))
                        .build());

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("activemq.node.temp_store"));

        assertThat(evaluation.active()).containsOnlyKeys("node:" + A);
    }

    @Test
    void aNodeThatStoppedAnsweringLeavesTheUniverse() {
        loads.record(CLUSTER, A, store(850, 1000));
        loads.remove(CLUSTER, A);

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("openbroker.node.store"));

        assertThat(evaluation.universe()).isEmpty();
    }

    @Test
    void anotherClustersNodesAreNotRead() {
        loads.record(UUID.randomUUID(), A, store(850, 1000));

        assertThat(condition.evaluate(CLUSTER, rule("openbroker.node.store")).universe())
                .isEmpty();
    }
}
