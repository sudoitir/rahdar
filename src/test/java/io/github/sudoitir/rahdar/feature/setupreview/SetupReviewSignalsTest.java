package io.github.sudoitir.rahdar.feature.setupreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.AcceptanceView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.SetupFindingView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.SetupReviewView;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService.Ledger;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalRead;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalSeverity;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SetupReviewSignalsTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    private final UUID cluster = UUID.randomUUID();
    private final SetupReviewService reviews = mock(SetupReviewService.class);
    private final ClusterFeatureService features = mock(ClusterFeatureService.class);
    private final SetupReviewSignals signals = new SetupReviewSignals(reviews, features);

    private void ledger(FeatureState state) {
        Entry entry = new Entry(
                ClusterFeatureIds.ARTEMIS_SETUP_REVIEW, "Setup review", "g", null, state, "", null, List.of());
        when(features.current(cluster)).thenReturn(new Ledger(1, NOW, false, false, List.of(entry)));
    }

    private static SetupFindingView finding(String code, String severity, Instant first, AcceptanceView acceptance) {
        SetupFindingView f = mock(SetupFindingView.class);
        when(f.code()).thenReturn(code);
        when(f.subject()).thenReturn("cluster");
        when(f.severity()).thenReturn(severity);
        when(f.title()).thenReturn("Title " + code);
        when(f.impact()).thenReturn("Costs " + code);
        when(f.firstSeenAt()).thenReturn(first);
        when(f.acceptance()).thenReturn(acceptance);
        return f;
    }

    private void review(Instant reviewedAt, List<SetupFindingView> findings) {
        SetupReviewView view = mock(SetupReviewView.class);
        when(view.reviewedAt()).thenReturn(reviewedAt);
        when(view.findings()).thenReturn(findings);
        when(reviews.view(cluster)).thenReturn(view);
    }

    @Test
    void openCriticalAndWarningFindingsAreAttentionAndAcceptedOnesAreNot() {
        ledger(FeatureState.AVAILABLE);
        review(
                NOW,
                List.of(
                        finding("A", "WARNING", NOW.minusSeconds(10), null),
                        finding("B", "CRITICAL", NOW.minusSeconds(50), null),
                        finding("C", "CRITICAL", NOW, new AcceptanceView("known", "me", NOW, null, true)),
                        finding("D", "INFO", NOW, null),
                        finding("E", "WARNING", NOW, new AcceptanceView("expired", "me", NOW, NOW, false))));

        SignalRead read = signals.attention(cluster, 20);

        assertThat(read.state()).isEqualTo(SignalState.OK);
        assertThat(read.items()).extracting(s -> s.subject()).containsExactly("Title B", "Title A", "Title E");
        assertThat(read.items().getFirst().severity()).isEqualTo(SignalSeverity.CRITICAL);
        assertThat(read.items().getFirst().words()).isEqualTo("Costs B");
        assertThat(read.items().getFirst().atExact()).isTrue();
        assertThat(read.items().getFirst().path()).isEqualTo("artemis/setup-review");
    }

    @Test
    void aClusterWithoutTheSetupReviewHasNoSuchSource() {
        ledger(FeatureState.NOT_APPLICABLE);

        assertThat(signals.attention(cluster, 20).state()).isEqualTo(SignalState.NOT_APPLICABLE);
        verify(reviews, never()).view(cluster);
    }

    @Test
    void beforeTheFirstReviewTheSourceIsOkWithANote() {
        ledger(FeatureState.AVAILABLE);
        review(null, List.of());

        SignalRead read = signals.attention(cluster, 20);

        assertThat(read.state()).isEqualTo(SignalState.OK);
        assertThat(read.items()).isEmpty();
        assertThat(read.reason()).isEqualTo("The setup review has not run yet.");
    }

    @Test
    void thereIsNoActivity() {
        assertThat(signals.activity(cluster, 10).state()).isEqualTo(SignalState.NOT_APPLICABLE);
    }
}
