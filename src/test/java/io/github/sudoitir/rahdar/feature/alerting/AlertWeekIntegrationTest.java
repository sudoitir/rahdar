package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertWeekRow;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.WeekChange;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.sql.Timestamp;
import java.time.Duration;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** A week of alerts beside the one before it, over the alerts the caller may see. */
@ExtendWith(AdminAuthenticationExtension.class)
class AlertWeekIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    AlertService alerts;

    @Autowired
    AlertRuleRepository rules;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private UUID eu;
    private UUID us;
    private AlertRuleEntity state;
    private AlertRuleEntity threshold;
    private AlertRuleEntity other;

    @BeforeEach
    void setUp() {
        eu = cluster();
        us = cluster();
        state = rules.save(AlertRuleEntity.state(eu, "eu down", "NODE_DOWN", 0, "WARNING"));
        threshold = rules.save(AlertRuleEntity.threshold(
                eu, "eu deep", new AlertRuleEntity.Condition("openbroker.backlog", "GT", 10), 0, "WARNING", "{}"));
        other = rules.save(AlertRuleEntity.state(us, "us down", "NODE_DOWN", 0, "CRITICAL"));
    }

    @AfterEach
    void tearDown() {
        for (AlertRuleEntity rule : List.of(state, threshold, other)) {
            jdbc.update("DELETE FROM alert_firing WHERE rule_id = ?", rule.getId());
        }
        rules.deleteAll(List.of(state, threshold, other));
        clusters.deleteById(eu);
        clusters.deleteById(us);
    }

    private UUID cluster() {
        return clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
    }

    /** Fired so many hours ago, for so many hours; still open when {@code lasted} is null. */
    private void fired(AlertRuleEntity rule, String subject, long hoursAgo, Long lasted) {
        Instant start = Instant.now().minus(Duration.ofHours(hoursAgo));
        jdbc.update(
                "INSERT INTO alert_firing (cluster_id, rule_id, subject_key, severity, value, started_at, resolved_at)"
                        + " VALUES (?, ?, ?, ?, 1, ?, ?)",
                rule.getClusterId(),
                rule.getId(),
                subject,
                rule.getSeverity(),
                Timestamp.from(start),
                lasted == null ? null : Timestamp.from(start.plus(Duration.ofHours(lasted))));
    }

    private AlertWeekRow row(String subject) {
        Set<UUID> mine = Set.of(state.getId(), threshold.getId(), other.getId());
        return alerts.week().rows().stream()
                .filter(r -> mine.contains(r.ruleId()) && r.subjectKey().equals(subject))
                .findFirst()
                .orElseThrow();
    }

    private static void signInWith(Set<Grant> grants) {
        RahdarPrincipal principal = new RahdarPrincipal(null, "member", grants, false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    @Test
    void eachSubjectIsComparedWithItsWeekBefore() {
        fired(state, "old", 24 * 20, 1L);
        fired(state, "new", 10, 2L);
        fired(state, "gone", 24 * 9, 3L);
        fired(state, "worse", 24 * 9, 1L);
        fired(state, "worse", 30, 5L);
        fired(state, "better", 24 * 9, 5L);
        fired(state, "better", 30, 1L);

        assertThat(alerts.week().comparable()).isTrue();
        assertThat(row("new").change()).isEqualTo(WeekChange.NEW);
        assertThat(row("gone").change()).isEqualTo(WeekChange.GONE);
        assertThat(row("better").change()).isEqualTo(WeekChange.BETTER);
        AlertWeekRow worse = row("worse");
        assertThat(worse.change()).isEqualTo(WeekChange.WORSE);
        assertThat(worse.seconds()).isEqualTo(5 * 3600);
        assertThat(worse.secondsBefore()).isEqualTo(3600);
        assertThat(alerts.week().rows()).noneMatch(r -> r.subjectKey().equals("old"));
    }

    @Test
    void oneThatFiresAcrossTheWeeksCountsInEachForItsTimeThere() {
        fired(state, "old", 24 * 20, 1L);
        fired(state, "long", 24 * 8, null);

        AlertWeekRow row = row("long");

        assertThat(row.openSeq()).isNotNull();
        assertThat(row.firings()).isZero();
        assertThat(row.firingsBefore()).isEqualTo(1);
        assertThat(row.seconds()).isBetween(7 * 86_400L - 60, 7 * 86_400L + 60);
        assertThat(row.secondsBefore()).isBetween(86_400L - 60, 86_400L + 60);
    }

    @Test
    void onlyTheAlertsTheCallerMaySeeAreCompared() {
        fired(state, "a", 5, 1L);
        fired(threshold, "secret-queue", 5, 1L);
        fired(other, "b", 5, 1L);
        signInWith(Set.of(new Grant(Grant.ScopeType.CLUSTER, eu, Set.of(AlertPermissions.ALERT_READ))));

        assertThat(alerts.week().rows())
                .extracting(AlertWeekRow::subjectKey)
                .contains("a")
                .doesNotContain("secret-queue", "b");
        assertThat(alerts.week().rows())
                .allSatisfy(r -> assertThat(r.clusterId()).isEqualTo(eu));
    }

    @Test
    void aCallerWhoReadsAlertsNowhereIsRefused() {
        signInWith(Set.of());

        assertThatThrownBy(() -> alerts.week()).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aSmallDifferenceIsNoChange() {
        assertThat(AlertWeek.change(5, 4, 3600, 3000)).isEqualTo(WeekChange.SAME);
        assertThat(AlertWeek.change(20, 5, 3600, 3600)).isEqualTo(WeekChange.WORSE);
        assertThat(AlertWeek.change(20, 5, 600, 7200)).isEqualTo(WeekChange.SAME);
        assertThat(AlertWeek.change(1, 2, 60, 300)).isEqualTo(WeekChange.SAME);
    }
}
