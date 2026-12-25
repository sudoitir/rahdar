package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertStartView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ClusterFiringCountView;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/**
 * The open firings of every cluster the caller may read alerts on, and the installation's (alerting spec): filtered
 * as each cluster's own list is, newest first, narrowed by a cluster, refused to a caller who reads alerts nowhere.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class FiringAcrossClustersIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    AlertService alertService;

    @Autowired
    AlertRuleRepository rules;

    @Autowired
    AlertFiringRepository firings;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    WebApplicationContext webContext;

    private UUID eu;
    private UUID us;
    private AlertRuleEntity euState;
    private AlertRuleEntity euThreshold;
    private AlertRuleEntity usState;
    private AlertRuleEntity installationRule;

    @BeforeEach
    void setUp() {
        eu = cluster();
        us = cluster();
        euState = rules.save(AlertRuleEntity.state(eu, "eu down", "NODE_DOWN", 0, "WARNING"));
        euThreshold = rules.save(AlertRuleEntity.threshold(
                eu, "eu deep", new AlertRuleEntity.Condition("openbroker.backlog", "GT", 10), 0, "WARNING", "{}"));
        usState = rules.save(AlertRuleEntity.state(us, "us down", "NODE_DOWN", 0, "CRITICAL"));
        installationRule = rules.save(AlertRuleEntity.state(null, "store quota", "STORAGE_QUOTA", 0, "WARNING"));
        long now = Instant.now().getEpochSecond();
        fire(eu, euState, "a", now - 40);
        fire(eu, euThreshold, "q", now - 30);
        fire(us, usState, "b", now - 20);
        fire(null, installationRule, "audit", now - 10);
    }

    @AfterEach
    void tearDown() {
        firings.deleteAll(firings.findAll().stream()
                .filter(f -> List.of(euState, euThreshold, usState, installationRule).stream()
                        .anyMatch(r -> r.getId().equals(f.getRuleId())))
                .toList());
        rules.deleteAll(List.of(euState, euThreshold, usState, installationRule));
        clusters.deleteById(eu);
        clusters.deleteById(us);
    }

    private UUID cluster() {
        return clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
    }

    private void fire(UUID clusterId, AlertRuleEntity rule, String subject, long startedAtEpochSecond) {
        firings.save(new AlertFiringEntity(
                clusterId,
                rule.getId(),
                subject,
                rule.getSeverity(),
                1.0,
                Instant.ofEpochSecond(startedAtEpochSecond)));
    }

    private static void signInWith(Set<Grant> grants) {
        RahdarPrincipal principal = new RahdarPrincipal(null, "member", grants, false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    private static Grant alertRead(UUID clusterId) {
        return new Grant(Grant.ScopeType.CLUSTER, clusterId, Set.of(AlertPermissions.ALERT_READ));
    }

    @Test
    void anAdministratorSeesEveryClustersAndTheInstallationsNewestFirst() {
        // An administrator sees every cluster's firings, including any other test class left in the shared database,
        // so the order is checked over this test's own rules.
        Set<UUID> mine = Set.of(euState.getId(), euThreshold.getId(), usState.getId(), installationRule.getId());
        assertThat(alertService.firingAcrossClusters(null))
                .filteredOn(view -> mine.contains(view.ruleId()))
                .extracting(AlertFiringView::subjectKey)
                .containsExactly("audit", "b", "q", "a");
    }

    @Test
    void theCountsCarryTheEarliestOpenStartAndTheInstallationsOwnEntry() {
        List<ClusterFiringCountView> counts = alertService.firingCounts();

        assertThat(counts)
                .filteredOn(c -> eu.equals(c.clusterId()))
                .singleElement()
                .satisfies(c -> {
                    assertThat(c.firing()).isEqualTo(2);
                    assertThat(c.since()).isNotNull();
                    assertThat(c.since())
                            .isEqualTo(firings.findAll().stream()
                                    .filter(f -> eu.equals(f.getClusterId()))
                                    .map(AlertFiringEntity::getStartedAt)
                                    .min(Comparator.naturalOrder())
                                    .orElseThrow());
                });
        assertThat(counts)
                .filteredOn(c -> c.clusterId() == null)
                .singleElement()
                .satisfies(c -> assertThat(c.firing()).isGreaterThanOrEqualTo(1));
    }

    @Test
    void theInstallationEntryNeedsTheGlobalGrant() {
        signInWith(Set.of(alertRead(eu)));

        assertThat(alertService.firingCounts()).noneMatch(c -> c.clusterId() == null);
    }

    @Test
    void aTeamMemberSeesOnlyTheClusterTheyMayReadAlertsOn() {
        signInWith(Set.of(alertRead(eu)));

        assertThat(alertService.firingAcrossClusters(null))
                .allSatisfy(f -> assertThat(f.clusterId()).isEqualTo(eu));
    }

    @Test
    void aRuleTheCallerMayNotSeeIsHiddenAsOnTheClustersOwnList() {
        signInWith(Set.of(alertRead(eu)));

        assertThat(alertService.firingAcrossClusters(null))
                .extracting(AlertFiringView::subjectKey)
                .containsExactly("a");
        assertThat(alertService.firingNow(eu))
                .extracting(AlertFiringView::subjectKey)
                .containsExactly("a");
    }

    @Test
    void theInstallationsFiringsNeedTheGlobalGrant() {
        assertThat(alertService.firingAcrossClusters(null))
                .anySatisfy(f -> assertThat(f.clusterId()).isNull());

        signInWith(Set.of(alertRead(eu), alertRead(us)));

        assertThat(alertService.firingAcrossClusters(null))
                .noneSatisfy(f -> assertThat(f.clusterId()).isNull());
    }

    @Test
    void aClusterNarrowsTheListAndAnUnreadableOneIsRefusedNotEmpty() {
        assertThat(alertService.firingAcrossClusters(us))
                .extracting(AlertFiringView::subjectKey)
                .containsExactly("b");

        signInWith(Set.of(alertRead(eu)));

        // "Nothing fires on us" would be a claim the caller has no right to, and a different answer for an id nobody
        // registered would say which clusters exist: both are not found.
        UUID nobodys = UUID.randomUUID();
        assertThatThrownBy(() -> alertService.firingAcrossClusters(us)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> alertService.firingAcrossClusters(nobodys)).isInstanceOf(NotFoundException.class);
    }

    private List<String> started(Set<UUID> of, String subscription) {
        Instant now = Instant.now();
        Set<UUID> mine = Set.of(eu, us);
        return alertService.started(of, new FiringTime(now.minusSeconds(35), now), subscription).alerts().stream()
                .filter(a -> a.clusterId() == null ? a.ruleName().equals("store quota") : mine.contains(a.clusterId()))
                .map(AlertStartView::ruleName)
                .toList();
    }

    @Test
    void theStartsAreThoseOfTheTimeNewestFirstAndNarrowedByCluster() {
        assertThat(started(Set.of(), null)).containsExactly("store quota", "us down", "eu deep");
        assertThat(started(Set.of(us), null)).containsExactly("us down");
    }

    @Test
    void theStartsLeaveOutWhatTheCallerMayNotSee() {
        signInWith(Set.of(alertRead(us)));

        assertThat(started(Set.of(), null)).containsExactly("us down");
        assertThat(started(Set.of(eu), null)).isEmpty();
    }

    @Test
    void theStartsLeaveOutARuleTheCallerMayNotSee() {
        signInWith(Set.of(alertRead(eu)));

        assertThat(started(Set.of(), null)).isEmpty();
    }

    @Test
    void theStartsAreNoneForACallerWhoReadsAlertsNowhere() {
        signInWith(Set.of());

        assertThat(started(Set.of(), null)).isEmpty();
        assertThatThrownBy(() -> alertService.week()).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theStartsOfOneSubscriptionCountEveryNodesAndNoNameLikeIt() {
        long now = Instant.now().getEpochSecond();
        fire(eu, euThreshold, "subscription:orders/eu", now - 5);
        fire(eu, euThreshold, "node:" + UUID.randomUUID() + "/subscription:orders/eu", now - 4);
        fire(eu, euThreshold, "subscription:eu", now - 3);

        assertThat(started(Set.of(eu), "orders/eu")).hasSize(2);
        assertThat(started(Set.of(eu), "eu")).hasSize(1);
    }

    @Test
    void aCallerWhoReadsAlertsNowhereIsRefused() {
        signInWith(Set.of());

        assertThatThrownBy(() -> alertService.firingAcrossClusters(null)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theCountsAreAtTheirOwnPathAndTheListIsPaged() throws Exception {
        MockMvc mvc = webAppContextSetup(webContext).build();

        mvc.perform(get("/api/v1/alerts/firing/counts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].firing").isNumber());
        mvc.perform(get("/api/v1/alerts/firing").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].subjectKey").value("audit"))
                .andExpect(jsonPath("$.data[0].ruleName").value("store quota"));
    }
}
