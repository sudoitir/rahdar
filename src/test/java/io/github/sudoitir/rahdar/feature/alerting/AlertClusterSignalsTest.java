package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.kernel.core.HistoryPage;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalRead;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalSeverity;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AlertClusterSignalsTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    private final UUID cluster = UUID.randomUUID();
    private final AlertService alerts = mock(AlertService.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final AlertClusterSignals signals = new AlertClusterSignals(alerts, access);

    private AlertFiringView firing(
            long seq, UUID clusterId, String severity, String key, Instant at, Instant resolved) {
        return new AlertFiringView(seq, UUID.randomUUID(), clusterId, "Backlog", key, severity, 12400.0, at, resolved);
    }

    @Test
    void firingAlertsAreAttentionWithTheRulesSeverityAndTheirExactStart() {
        when(access.holds(cluster, "alert:read")).thenReturn(true);
        when(alerts.firingNow(cluster))
                .thenReturn(List.of(
                        firing(2, cluster, "WARNING", "orders", NOW.minusSeconds(10), null),
                        firing(1, cluster, "CRITICAL", "billing", NOW.minusSeconds(100), null),
                        firing(3, null, "CRITICAL", "installation", NOW, null)));

        SignalRead read = signals.attention(cluster, 20);

        assertThat(read.state()).isEqualTo(SignalState.OK);
        assertThat(read.items()).hasSize(2);
        assertThat(read.items().getFirst().severity()).isEqualTo(SignalSeverity.CRITICAL);
        assertThat(read.items().getFirst().subject()).isEqualTo("Backlog · billing");
        assertThat(read.items().getFirst().at()).isEqualTo(NOW.minusSeconds(100));
        assertThat(read.items().getFirst().atExact()).isTrue();
        assertThat(read.items().getFirst().path()).isEqualTo("alerts");
    }

    @Test
    void moreThanTheLimitIsCounted() {
        when(access.holds(cluster, "alert:read")).thenReturn(true);
        when(alerts.firingNow(cluster))
                .thenReturn(List.of(
                        firing(1, cluster, "WARNING", "a", NOW, null),
                        firing(2, cluster, "WARNING", "b", NOW, null),
                        firing(3, cluster, "WARNING", "c", NOW, null)));

        SignalRead read = signals.attention(cluster, 2);

        assertThat(read.items()).hasSize(2);
        assertThat(read.truncated()).isEqualTo(1);
    }

    @Test
    void firedAndResolvedAreActivityNewestFirst() {
        when(access.holds(cluster, "alert:read")).thenReturn(true);
        HistoryPage<AlertFiringView> page = new HistoryPage<>(
                List.of(
                        firing(2, cluster, "CRITICAL", "orders", NOW.minusSeconds(60), null),
                        firing(1, cluster, "WARNING", "billing", NOW.minusSeconds(600), NOW.minusSeconds(300))),
                1,
                10,
                2L,
                false,
                null,
                false);
        when(alerts.history(any(), any(), any())).thenReturn(page);

        SignalRead read = signals.activity(cluster, 10);

        assertThat(read.items())
                .extracting(s -> s.kind())
                .containsExactly("alert-fired", "alert-resolved", "alert-fired");
        assertThat(read.items().get(1).at()).isEqualTo(NOW.minusSeconds(300));
    }

    @Test
    void withoutAlertReadTheSourceIsWithheldWithNoItemAndNoCount() {
        when(access.holds(cluster, "alert:read")).thenReturn(false);

        SignalRead attention = signals.attention(cluster, 20);
        SignalRead activity = signals.activity(cluster, 10);

        for (SignalRead read : List.of(attention, activity)) {
            assertThat(read.state()).isEqualTo(SignalState.WITHHELD);
            assertThat(read.permission()).isEqualTo("alert:read");
            assertThat(read.items()).isEmpty();
            assertThat(read.truncated()).isZero();
        }
        verify(alerts, never()).firingNow(any());
    }

    @Test
    void subjectsAreFilteredByTheAlertServiceNotHere() {
        // AlertService.firingNow already hides the firings of subjects the caller may not read; the source adds
        // nothing.
        when(access.holds(cluster, "alert:read")).thenReturn(true);
        when(alerts.firingNow(cluster)).thenReturn(List.of());

        assertThat(signals.attention(cluster, 20).items()).isEmpty();
        verify(alerts).firingNow(cluster);
    }
}
