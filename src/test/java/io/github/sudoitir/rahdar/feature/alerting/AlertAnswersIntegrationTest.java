package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertStateEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertStateRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertDetailView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertNoteView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleRequest;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

/** Answering an alert, and what becomes of an alert whose rule ends. */
@ExtendWith(AdminAuthenticationExtension.class)
class AlertAnswersIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    AlertAnswers answers;

    @Autowired
    AlertRuleService rules;

    @Autowired
    AlertEvaluator evaluator;

    @Autowired
    AlertService alerts;

    @Autowired
    AlertHistoryStore history;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    AlertFiringRepository firings;

    @Autowired
    AlertStateRepository states;

    @Autowired
    NotificationChannelRepository channels;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private UUID clusterId;
    private UUID channelId;
    private UUID ruleId;
    private long seq;

    @BeforeEach
    void firing() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        channelId = channels.save(new NotificationChannelEntity("n-" + UUID.randomUUID(), "SLACK", "{}", null))
                .getId();
        ruleId = rules.create(clusterId, rule(true, "https://wiki.example.org/orders"))
                .id();
        seq = fire();
        AlertStateEntity state = new AlertStateEntity(ruleId, "subscription:orders");
        state.setState("FIRING");
        states.save(state);
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(clusterId);
        channels.deleteById(channelId);
    }

    private AlertRuleRequest rule(boolean enabled, String runbook) {
        return new AlertRuleRequest(
                "Deep orders",
                "METRIC_THRESHOLD",
                "openbroker.backlog",
                "GT",
                10.0,
                null,
                0,
                "CRITICAL",
                "{}",
                enabled,
                List.of(channelId),
                runbook);
    }

    private long fire() {
        return firings.save(new AlertFiringEntity(
                        clusterId, ruleId, "subscription:orders", "CRITICAL", 12.0, Instant.now()))
                .getSeq();
    }

    private List<String> sent() {
        return jdbc.queryForList(
                "SELECT payload::text FROM alert_delivery WHERE channel_id = ? ORDER BY seq", String.class, channelId);
    }

    @Test
    void anAlertSaysWhatItIsAboutWhoHasItAndWhatWasWritten() {
        AlertDetailView before = answers.detail(seq);
        assertThat(before.subject().subscription()).isEqualTo("orders");
        assertThat(before.rule().runbookUrl()).isEqualTo("https://wiki.example.org/orders");
        assertThat(before.alert().acknowledgedBy()).isNull();

        AlertDetailView taken = answers.acknowledge(seq, " Looking at it ");
        assertThat(taken.alert().acknowledgedBy()).isNotBlank();
        assertThat(alerts.firingNow(clusterId))
                .singleElement()
                .satisfies(f ->
                        assertThat(f.acknowledgedBy()).isEqualTo(taken.alert().acknowledgedBy()));
        answers.note(seq, "The consumer lost its database.");
        AlertDetailView released = answers.release(seq);

        assertThat(released.alert().acknowledgedBy()).isNull();
        assertThat(released.notes())
                .extracting(AlertNoteView::kind, AlertNoteView::text)
                .containsExactly(
                        tuple("ACKNOWLEDGED", "Looking at it"),
                        tuple("NOTE", "The consumer lost its database."),
                        tuple("RELEASED", null));
        assertThat(jdbc.queryForList(
                        "SELECT action FROM audit_event WHERE cluster_id = ? AND target_type = 'ALERT' ORDER BY id",
                        String.class,
                        clusterId))
                .containsExactly("ACKNOWLEDGE_ALERT", "NOTE_ALERT", "RELEASE_ALERT");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE cluster_id = ? AND params::text LIKE '%database%'",
                        Integer.class, clusterId))
                .as("a note is the alert's to keep, not the audit's")
                .isZero();
    }

    @Test
    void anAlertThatEndedTakesANoteAndNoAcknowledgement() {
        jdbc.update("UPDATE alert_firing SET resolved_at = now() WHERE seq = ?", seq);

        assertThatThrownBy(() -> answers.acknowledge(seq, null)).isInstanceOf(ConflictException.class);
        assertThat(answers.note(seq, "It was the deploy.").notes()).hasSize(1);
    }

    @Test
    void switchingTheRuleOffEndsItsAlertAndTellsItsChannels() {
        rules.update(clusterId, ruleId, rule(false, null));

        AlertDetailView closed = answers.detail(seq);
        assertThat(closed.alert().resolvedAt()).isNotNull();
        assertThat(closed.alert().closedBecause()).isEqualTo("RULE_DISABLED");
        assertThat(closed.rule().runbookUrl()).as("kept").isNotNull();
        assertThat(states.findByRuleId(ruleId)).isEmpty();
        assertThat(sent()).singleElement().asString().contains("RESOLVED").contains("subscription:orders");
        assertThat(rules.update(clusterId, ruleId, rule(true, "")).runbookUrl()).isNull();
    }

    @Test
    void theChannelsThatHeardOfTheAlertHearThatItIsOverAlsoWhenTheyAreTakenOffTheRule() {
        AlertRuleRequest off = rule(false, null);
        rules.update(
                clusterId,
                ruleId,
                new AlertRuleRequest(
                        off.name(),
                        off.kind(),
                        off.metric(),
                        off.comparator(),
                        off.threshold(),
                        off.stateCondition(),
                        off.forSeconds(),
                        off.severity(),
                        off.scope(),
                        false,
                        List.of()));

        assertThat(sent()).singleElement().asString().contains("RESOLVED");
    }

    @Test
    void anAlertThatEndsKeepsAnAcknowledgementMadeInTheMeantime() {
        AlertFiringEntity read = firings.findById(seq).orElseThrow();
        answers.acknowledge(seq, null);

        // Ended from what was read before the acknowledgement, as an evaluation that overlaps it does.
        transactions.executeWithoutResult(_ -> {
            AlertFiringEntity managed = firings.findById(seq).orElseThrow();
            jdbc.update("UPDATE alert_firing SET acknowledged_by = 'ana' WHERE seq = ?", seq);
            managed.resolve(Instant.now());
        });

        assertThat(read.getAcknowledgedBy()).isNull();
        AlertDetailView ended = answers.detail(seq);
        assertThat(ended.alert().resolvedAt()).isNotNull();
        assertThat(ended.alert().acknowledgedBy()).isEqualTo("ana");
    }

    @Test
    void whatWasStillToBeSentOfADeletedClusterIsNotSent() {
        rules.update(clusterId, ruleId, rule(false, null));
        assertThat(sent()).hasSize(1);

        history.onClusterDeleted(new ReplicaSignal("cluster-deleted", clusterId.toString()));

        assertThat(sent()).isEmpty();
    }

    @Test
    void deletingTheRuleEndsItsAlertAndKeepsItsHistory() {
        rules.delete(clusterId, ruleId);

        AlertDetailView closed = answers.detail(seq);
        assertThat(closed.rule()).isNull();
        assertThat(closed.alert().ruleName()).isEqualTo("Deep orders");
        assertThat(closed.alert().closedBecause()).isEqualTo("RULE_DELETED");
        assertThat(alerts.firingNow(clusterId)).isEmpty();
        assertThat(sent()).as("whoever was paged hears that it is over").hasSize(1);
    }

    @Test
    void whatAnEarlierReleaseLeftOpenIsEnded() {
        jdbc.update("UPDATE alert_rule SET enabled = false WHERE id = ?", ruleId);
        UUID gone = rules.create(clusterId, rule(true, null)).id();
        long orphan = firings.save(new AlertFiringEntity(clusterId, gone, "cluster", "WARNING", null, Instant.now()))
                .getSeq();
        jdbc.update("DELETE FROM alert_rule WHERE id = ?", gone);

        evaluator.closeLeftOpen();

        assertThat(answers.detail(seq).alert().closedBecause()).isEqualTo("RULE_DISABLED");
        assertThat(answers.detail(orphan).alert().closedBecause()).isEqualTo("RULE_DELETED");
        assertThat(answers.detail(orphan).alert().ruleName()).isEqualTo("A deleted rule");
    }

    @Test
    void anAlertOfAClusterTheCallerDoesNotSeeIsNoAlert() {
        signInWith(new Grant(Grant.ScopeType.CLUSTER, UUID.randomUUID(), Set.of(AlertPermissions.ALERT_READ)));
        assertThatThrownBy(() -> answers.detail(seq)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> answers.note(seq, "x")).isInstanceOf(NotFoundException.class);

        // Reads alerts, and not the subscriptions this rule watches: the list hides it as well.
        signInWith(new Grant(
                Grant.ScopeType.CLUSTER, clusterId, Set.of(Permissions.CLUSTER_READ, AlertPermissions.ALERT_READ)));
        assertThatThrownBy(() -> answers.detail(seq)).isInstanceOf(NotFoundException.class);

        signInWith(new Grant(
                Grant.ScopeType.CLUSTER,
                clusterId,
                Set.of(Permissions.CLUSTER_READ, Permissions.SUBSCRIPTION_READ, AlertPermissions.ALERT_READ)));
        assertThat(answers.detail(seq).alert().seq()).isEqualTo(seq);
        assertThatThrownBy(() -> answers.acknowledge(seq, null))
                .as("reading is not answering")
                .isInstanceOf(ResourceForbiddenException.class);
    }

    private static void signInWith(Grant grant) {
        RahdarPrincipal principal = new RahdarPrincipal(null, "member", Set.of(grant), false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }
}
