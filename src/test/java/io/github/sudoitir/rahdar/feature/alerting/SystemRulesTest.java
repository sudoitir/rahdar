package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity.Condition;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistered;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** Rules a Kafka or RabbitMQ cluster cannot answer are refused, and each system is seeded with the rules it can. */
class SystemRulesTest {

    private static AlertRuleEntity state(String condition) {
        return AlertRuleEntity.state(null, "r", condition, 0, "WARNING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"kafka", "rabbitmq"})
    void anArtemisOnlyConditionIsRefusedOnAnotherSystemNamingIt(String system) {
        AlertRuleEntity splitBrain = state("SPLIT_BRAIN");

        assertThatThrownBy(() -> SystemRules.requireOn(system, splitBrain))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("SPLIT_BRAIN")
                .hasMessageContaining(system.equals("kafka") ? "Kafka" : "RabbitMQ")
                .hasMessageContaining("CLUSTER_DEGRADED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"kafka", "rabbitmq", "artemis"})
    void healthAndBacklogRulesWatchEverySystem(String system) {
        AlertRuleEntity degraded = state("CLUSTER_DEGRADED");
        AlertRuleEntity backlog =
                AlertRuleEntity.threshold(null, "r", new Condition("BACKLOG", "GT", 1000), 0, "WARNING", "QUEUE");

        assertThatCode(() -> SystemRules.requireOn(system, degraded)).doesNotThrowAnyException();
        assertThatCode(() -> SystemRules.requireOn(system, backlog)).doesNotThrowAnyException();
    }

    @Test
    void slowConsumersAreWatchedWhereEachMessageIsAcknowledgedOnItsOwn() {
        AlertRuleEntity slowConsumers = AlertRuleEntity.threshold(
                null, "r", new Condition(SlowConsumerCondition.METRIC, "LT", 1), 0, "WARNING", "QUEUE");

        for (String system : new String[] {"artemis", "activemq", "rabbitmq"}) {
            assertThatCode(() -> SystemRules.requireOn(system, slowConsumers)).doesNotThrowAnyException();
        }
        assertThatThrownBy(() -> SystemRules.requireOn("kafka", slowConsumers)).isInstanceOf(ConflictException.class);
    }

    @Test
    void artemisKeepsItsHaRules() {
        assertThatCode(() -> SystemRules.requireOn("artemis", state("SPLIT_BRAIN")))
                .doesNotThrowAnyException();
    }

    private static List<String> seeded(String system) {
        AlertRuleRepository rules = mock(AlertRuleRepository.class);
        ClusterKinds kinds = mock(ClusterKinds.class);
        UUID clusterId = UUID.randomUUID();
        when(kinds.systemId(clusterId)).thenReturn(system);
        new BuiltinAlertRules(rules, kinds).onClusterRegistered(new ClusterRegistered(clusterId));
        ArgumentCaptor<AlertRuleEntity> saved = ArgumentCaptor.forClass(AlertRuleEntity.class);
        verify(rules, atLeastOnce()).save(saved.capture());
        List<String> out = new ArrayList<>();
        saved.getAllValues().forEach(r -> out.add(r.getStateCondition()));
        return out;
    }

    @Test
    void anArtemisClusterIsSeededWithItsHaRules() {
        assertThat(seeded("artemis"))
                .containsExactlyInAnyOrder("SPLIT_BRAIN", "CLOCK_SKEW", "NODE_DOWN", "REPLICATION_BEHIND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"kafka", "rabbitmq"})
    void aKafkaOrRabbitMqClusterIsSeededWithItsHealthOnly(String system) {
        assertThat(seeded(system)).containsExactly("CLUSTER_DEGRADED");
    }

    @Test
    void anActiveMqClassicClusterIsSeededWithItsPairAndLoadRules() {
        AlertRuleRepository rules = mock(AlertRuleRepository.class);
        ClusterKinds kinds = mock(ClusterKinds.class);
        UUID clusterId = UUID.randomUUID();
        when(kinds.systemId(clusterId)).thenReturn("activemq");

        new BuiltinAlertRules(rules, kinds).onClusterRegistered(new ClusterRegistered(clusterId));

        ArgumentCaptor<AlertRuleEntity> saved = ArgumentCaptor.forClass(AlertRuleEntity.class);
        verify(rules, atLeastOnce()).save(saved.capture());
        assertThat(saved.getAllValues())
                .extracting(AlertRuleEntity::getName)
                .containsExactlyInAnyOrder(
                        "Split-brain", "Node down", "Store near limit", "Memory near limit", "Temp store near limit");
        AlertRuleEntity split = ruleNamed(saved, "Split-brain");
        assertThat(split.getSeverity()).isEqualTo("CRITICAL");
        assertThat(split.getForSeconds()).isZero();
        assertThat(ruleNamed(saved, "Node down").getStateCondition()).isEqualTo("NODE_DOWN");
        for (String name : List.of("Store near limit", "Memory near limit", "Temp store near limit")) {
            AlertRuleEntity rule = ruleNamed(saved, name);
            assertThat(rule.isThreshold()).isTrue();
            assertThat(rule.getSeverity()).isEqualTo("WARNING");
            assertThat(rule.getComparator()).isEqualTo("GT");
            assertThat(rule.getThreshold()).isEqualTo(0.8);
            assertThat(rule.getForSeconds()).isEqualTo(300);
        }
        assertThat(ruleNamed(saved, "Store near limit").getMetric()).isEqualTo("openbroker.node.store");
        assertThat(ruleNamed(saved, "Memory near limit").getMetric()).isEqualTo("openbroker.node.memory");
        assertThat(ruleNamed(saved, "Temp store near limit").getMetric()).isEqualTo("activemq.node.temp_store");
    }

    private static AlertRuleEntity ruleNamed(ArgumentCaptor<AlertRuleEntity> saved, String name) {
        return saved.getAllValues().stream()
                .filter(r -> name.equals(r.getName()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void anActiveMqClassicClusterKeepsSplitBrainAndNodeDownButNotArtemisOnlyRules() {
        assertThatCode(() -> SystemRules.requireOn("activemq", state("SPLIT_BRAIN")))
                .doesNotThrowAnyException();
        assertThatCode(() -> SystemRules.requireOn("activemq", state("NODE_DOWN")))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> SystemRules.requireOn("activemq", state("CLOCK_SKEW")))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("ActiveMQ Classic")
                .hasMessageContaining("CLOCK_SKEW");
        assertThatThrownBy(() -> SystemRules.requireOn("activemq", state("REPLICATION_BEHIND")))
                .isInstanceOf(ConflictException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"artemis", "kafka", "rabbitmq"})
    void theNodeLoadMetricsWatchOnlyWhatTheClassicScrapeRecords(String system) {
        AlertRuleEntity store = AlertRuleEntity.threshold(
                null, "r", new Condition("openbroker.node.store", "GT", 0.8), 0, "WARNING", null);

        assertThatThrownBy(() -> SystemRules.requireOn(system, store))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("openbroker.node.store")
                .hasMessageContaining("ActiveMQ Classic");
        assertThatCode(() -> SystemRules.requireOn("activemq", store)).doesNotThrowAnyException();
    }
}
