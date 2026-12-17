package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.feature.alerting.AlertCondition.Evaluation;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads.NodeLoad;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A node near a limit fires for that node; one the rule cannot judge is unknown with its reason. */
class NodeLoadConditionTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

    private final NodeLoads loads = mock(NodeLoads.class);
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

    private static NodeLoad answering(Attributes attributes) {
        return new NodeLoad(attributes, true, Instant.now());
    }

    private void read(Map<UUID, NodeLoad> nodes) {
        when(loads.latest(CLUSTER)).thenReturn(nodes);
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
        read(Map.of(A, answering(store(850, 1000)), B, answering(store(100, 1000))));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("openbroker.node.store"));

        assertThat(evaluation.universe()).containsExactlyInAnyOrder("node:" + A, "node:" + B);
        assertThat(evaluation.active()).containsOnlyKeys("node:" + A);
        assertThat(evaluation.active().get("node:" + A)).isEqualTo(0.85);
        assertThat(evaluation.unknown()).isEmpty();
    }

    @Test
    void aNodeThatReportsNoLimitIsUnavailableWithTheReasonAndNeitherFiresNorResolves() {
        read(Map.of(
                A,
                answering(Attributes.builder()
                        .put(MetricKeys.NODE_STORE_USED, MetricValue.estimate(900))
                        .build())));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("openbroker.node.store"));

        assertThat(evaluation.universe()).isEmpty();
        assertThat(evaluation.active()).isEmpty();
        assertThat(evaluation.unknown()).containsOnlyKeys("node:" + A);
        assertThat(evaluation.unknown().get("node:" + A)).contains("no limit").contains("unavailable");
    }

    @Test
    void aLimitOfZeroIsNoLimit() {
        read(Map.of(A, answering(store(10, 0))));

        assertThat(condition.evaluate(CLUSTER, rule("openbroker.node.store")).unknown())
                .containsOnlyKeys("node:" + A);
    }

    @Test
    void theTemporaryStoreIsReadFromTheDriversOwnKeys() {
        read(Map.of(
                A,
                answering(Attributes.builder()
                        .put(
                                AttributeKey.of("activemq.node.temp_store.used", MetricValue.class),
                                MetricValue.estimate(90))
                        .put(
                                AttributeKey.of("activemq.node.temp_store.limit", MetricValue.class),
                                MetricValue.exact(100))
                        .build())));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("activemq.node.temp_store"));

        assertThat(evaluation.active()).containsOnlyKeys("node:" + A);
    }

    @Test
    void aNodeThatStoppedAnsweringIsUnknownEvenWithItsLastLoadFull() {
        read(Map.of(A, new NodeLoad(store(990, 1000), false, Instant.now())));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("openbroker.node.store"));

        assertThat(evaluation.universe()).isEmpty();
        assertThat(evaluation.active()).isEmpty();
        assertThat(evaluation.unknown().get("node:" + A)).contains("did not answer");
    }

    @Test
    void anotherClustersNodesAreNotRead() {
        read(Map.of());

        Evaluation evaluation = condition.evaluate(CLUSTER, rule("openbroker.node.store"));

        assertThat(evaluation.universe()).isEmpty();
        assertThat(evaluation.unknown()).isEmpty();
    }
}
