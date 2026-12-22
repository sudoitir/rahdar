package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertStateRepository;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Two evaluations of one rule at once, and a rule that fails beside one that does not. */
class AlertEvaluatorConcurrencyTest extends PostgresIntegrationTest {

    @Autowired
    MaintenanceWindows maintenance;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    AlertRuleRepository rules;

    @Autowired
    AlertStateRepository states;

    @Autowired
    AlertFiringRepository firings;

    @Autowired
    AlertDeliveryRepository deliveries;

    @Autowired
    AlertRuleChannelRepository ruleChannels;

    @Autowired
    ClusterDirectory directory;

    @Autowired
    SseHub hub;

    @Autowired
    AlertPayloads payloads;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private UUID clusterId;

    @BeforeEach
    void cluster() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(clusterId);
    }

    private AlertEvaluator evaluator(Consumer<AlertRuleSpec> whileReading) {
        AlertCondition always = new AlertCondition() {
            @Override
            public boolean supports(AlertRuleSpec rule) {
                return true;
            }

            @Override
            public Evaluation evaluate(UUID cluster, AlertRuleSpec rule) {
                whileReading.accept(rule);
                return new Evaluation(Set.of("cluster"), Map.of("cluster", 1.0));
            }
        };
        return new AlertEvaluator(
                rules,
                states,
                firings,
                deliveries,
                ruleChannels,
                List.of(always),
                List.of(),
                directory,
                hub,
                payloads,
                transactions,
                jdbc,
                maintenance);
    }

    private AlertRuleEntity rule(String name) {
        return rules.save(AlertRuleEntity.threshold(
                clusterId, name, new AlertRuleEntity.Condition("test", "GT", 0.0), 0, "WARNING", null));
    }

    private int firingsOf(AlertRuleEntity rule) {
        return jdbc.queryForObject("SELECT count(*) FROM alert_firing WHERE rule_id = ?", Integer.class, rule.getId());
    }

    @Test
    void twoEvaluationsOfADueRuleFireOnce() throws Exception {
        AlertRuleEntity rule = rule("Due");
        // Past its debounce: both evaluations would find it pending and due.
        jdbc.update(
                "INSERT INTO alert_state (rule_id, subject_key, state, since)"
                        + " VALUES (?, 'cluster', 'PENDING', now() - interval '1 hour')",
                rule.getId());
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AlertEvaluator held = evaluator(r -> {
            // Reads the state now, as an evaluation that started earlier has.
            states.findByRuleId(r.id());
            reading.countDown();
            try {
                assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });

        Thread first = Thread.startVirtualThread(() -> held.evaluate(clusterId, "METRIC_THRESHOLD"));
        assertThat(reading.await(20, TimeUnit.SECONDS)).isTrue();
        evaluator(r -> {}).evaluate(clusterId, "METRIC_THRESHOLD");
        release.countDown();
        first.join();

        assertThat(firingsOf(rule)).isEqualTo(1);
    }

    @Test
    void aRuleThatFailsDoesNotSilenceTheOthers() {
        AlertRuleEntity broken = rule("Broken");
        AlertRuleEntity sound = rule("Sound");

        evaluator(r -> {
                    if (r.id().equals(broken.getId())) {
                        throw new IllegalStateException("cannot be read");
                    }
                })
                .evaluate(clusterId, "METRIC_THRESHOLD");

        assertThat(firingsOf(broken)).isZero();
        assertThat(firingsOf(sound)).isEqualTo(1);
    }
}
