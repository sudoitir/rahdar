package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.alerting.AlertPermissions;
import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ClusterFiringCountView;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.StalledRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.AttentionKind;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FiringState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthService;
import io.github.sudoitir.rahdar.kernel.approval.Approvals;
import io.github.sudoitir.rahdar.kernel.audit.AuditQueryService;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** Turning alerting or consumer health off leaves the overview whole and says what is off. */
class EstateOverviewSwitchesTest {

    private final UUID id = UUID.randomUUID();
    private final AlertService alertService = mock(AlertService.class);
    private final ConsumerHealthService healthService = mock(ConsumerHealthService.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final EstateDigests digests = mock(EstateDigests.class);
    private final Approvals approvals = mock(Approvals.class);
    private final AuditQueryService audit = mock(AuditQueryService.class);
    private final RegisteredCluster cluster = mock(RegisteredCluster.class);

    @BeforeEach
    void wire() {
        when(cluster.getId()).thenReturn(id);
        when(cluster.getName()).thenReturn("prod");
        when(directory.clusters()).thenReturn(List.of(cluster));
        when(permissions.canSeeCluster(id)).thenReturn(true);
        ResourceFilter everything = mock(ResourceFilter.class);
        when(everything.everything()).thenReturn(true);
        when(everything.readable(any())).thenReturn(true);
        when(permissions.filter(eq(id), any(ResourceType.class))).thenReturn(everything);
        when(access.holds(eq(id), any())).thenReturn(true);
        Instant now = Instant.now();
        when(digests.of(cluster))
                .thenReturn(new Digest(
                        id,
                        "prod",
                        new SystemView("artemis", "Artemis"),
                        null,
                        now,
                        null,
                        ClusterHealth.Level.OK,
                        null,
                        List.of(),
                        0,
                        now,
                        new ClusterReach(ClusterReach.ReachState.REACHABLE, now, 1, 1),
                        List.of(),
                        now,
                        false,
                        true,
                        true,
                        true,
                        List.of(),
                        List.of(new StalledRow("q/1", "orders", Verdict.STALLED, "No consumer takes it.", 5, 1)),
                        new DeadLetterCache.Entry(Map.of(), now, null, DeadLetterCache.Kept.DESTINATIONS),
                        true,
                        List.of(),
                        List.of()));
        when(approvals.list(any(), any(), any(), anyInt())).thenReturn(new Approvals.Page(List.of(), null));
        when(audit.recent(any(), anyInt())).thenReturn(new AuditQueryService.Recent(List.of(), false));
        when(alertService.firingCounts()).thenReturn(List.of(new ClusterFiringCountView(id, 3, null)));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(bean);
        return p;
    }

    private Overview overview(AlertService alerts, ConsumerHealthService health) {
        EstateScope scope =
                new EstateScope(directory, digests, permissions, provider(alerts), mock(ClusterService.class));
        return new EstateOverviewService(
                        scope,
                        mock(ClusterEnvironmentIndex.class),
                        permissions,
                        access,
                        provider(alerts),
                        provider(health),
                        approvals,
                        audit)
                .overview();
    }

    private ClusterRow row(Overview o) {
        return o.systems().getFirst().clusters().getFirst();
    }

    @Test
    void withAlertingOffNoAlertFigureOrAttentionItemIsGivenAndTheReadIsNotPartial() {
        Overview o = overview(null, healthService);

        assertThat(o.alertingEnabled()).isFalse();
        assertThat(row(o).firingAlerts()).isNull();
        assertThat(o.attention().items()).noneMatch(i -> i.kind() == AttentionKind.ALERT);
        assertThat(o.partial()).isFalse();
    }

    @Test
    void withAlertingOnTheFiringAlertsAreCountedAndListed() {
        Overview o = overview(alertService, healthService);

        assertThat(o.alertingEnabled()).isTrue();
        assertThat(row(o).firingAlerts()).isEqualTo(3);
        assertThat(o.attention().items()).anyMatch(i -> i.kind() == AttentionKind.ALERT);
    }

    @Test
    void withAlertingOffTheFiringTotalSaysOffAndNeverReadsAsZero() {
        Overview o = overview(null, healthService);

        assertThat(o.totals().firingAlerts().state()).isEqualTo(FiringState.OFF);
        assertThat(o.totals().firingAlerts().count()).isNull();
    }

    @Test
    void theFiringTotalCountsTheInstallationsOwnAlertsAndNamesTheClustersThatFire() {
        when(alertService.firingCounts())
                .thenReturn(List.of(
                        new ClusterFiringCountView(id, 3, Instant.parse("2026-12-05T10:00:00Z")),
                        new ClusterFiringCountView(null, 2, Instant.parse("2026-12-05T09:00:00Z"))));

        Overview o = overview(alertService, healthService);

        assertThat(o.totals().firingAlerts().state()).isEqualTo(FiringState.OK);
        assertThat(o.totals().firingAlerts().count()).isEqualTo(5);
        assertThat(o.totals().firingAlerts().clusters()).isEqualTo(1);
        assertThat(o.attention().items())
                .filteredOn(i -> i.kind() == AttentionKind.ALERT)
                .singleElement()
                .satisfies(i -> {
                    assertThat(i.since()).isEqualTo(Instant.parse("2026-12-05T10:00:00Z"));
                    assertThat(i.sinceKind()).isEqualTo(SinceKind.EXACT);
                });
    }

    @Test
    void aCallerWhoReadsNoAlertsGetsAWithheldFiringTotal() {
        when(access.holds(eq(id), eq(AlertPermissions.ALERT_READ))).thenReturn(false);
        when(alertService.firingCounts()).thenReturn(List.of());

        Overview o = overview(alertService, healthService);

        assertThat(o.totals().firingAlerts().state()).isEqualTo(FiringState.WITHHELD);
        assertThat(o.totals().firingAlerts().count()).isNull();
    }

    @Test
    void aClusterWithAFiringAlertOrAStalledSubscriptionNeedsAttentionEverywhereTheOverviewSaysIt() {
        Overview o = overview(alertService, healthService);

        assertThat(row(o).health()).isEqualTo(ClusterHealth.Level.OK);
        assertThat(row(o).needsAttention()).isTrue();
        assertThat(row(o).stalledSubscriptions()).isEqualTo(1);
        assertThat(o.totals().health().ok()).isZero();
        assertThat(o.totals().health().needsAttention()).isEqualTo(1);
        assertThat(o.attention().items())
                .extracting(i -> i.kind())
                .contains(AttentionKind.ALERT, AttentionKind.STALLED_SUBSCRIPTIONS);
    }

    @Test
    void aStalledSubscriptionAloneNeedsAttentionAndAQuietClusterDoesNot() {
        when(alertService.firingCounts()).thenReturn(List.of());
        Overview stalled = overview(alertService, healthService);
        assertThat(row(stalled).needsAttention()).isTrue();
        assertThat(stalled.attention().items())
                .extracting(i -> i.kind())
                .containsExactly(AttentionKind.STALLED_SUBSCRIPTIONS);

        Overview quiet = overview(alertService, null);
        assertThat(row(quiet).needsAttention()).isFalse();
        assertThat(row(quiet).stalledSubscriptions()).isNull();
        assertThat(quiet.totals().health().ok()).isEqualTo(1);
        assertThat(quiet.totals().health().needsAttention()).isZero();
    }

    @Test
    void withConsumerHealthOffNothingIsListedAsStalledAndTheReadIsNotPartial() {
        Overview o = overview(alertService, null);

        assertThat(o.consumerHealthEnabled()).isFalse();
        assertThat(o.stalled().items()).isEmpty();
        assertThat(o.partial()).isFalse();
    }

    @Test
    void withConsumerHealthOnStalledSubscriptionsAreListed() {
        Overview o = overview(alertService, healthService);

        assertThat(o.consumerHealthEnabled()).isTrue();
        assertThat(o.stalled().items())
                .singleElement()
                .satisfies(s -> assertThat(s.name()).isEqualTo("orders"));
    }
}
