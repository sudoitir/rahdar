package io.github.sudoitir.rahdar.feature.setupreview;

import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.SetupFindingView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.SetupReviewView;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.github.sudoitir.rahdar.platform.clusters.SetupSeverity;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A cluster's open setup findings on its Overview: critical and warning ones not accepted as a known risk. A cluster
 * without the setup review has no such source, and one not yet reviewed says so in a note.
 */
@Component
@RequiredArgsConstructor
class SetupReviewSignals implements ClusterSignalSource {

    private final SetupReviewService reviews;
    private final ClusterFeatureService features;

    @Override
    public String id() {
        return "setup-review";
    }

    @Override
    public String label() {
        return "Setup review";
    }

    @Override
    public SignalRead attention(UUID clusterId, int limit) {
        boolean applicable = features.current(clusterId)
                .entry(ClusterFeatureIds.SETUP_REVIEW)
                .map(FeatureLedger.Entry::visible)
                .orElse(false);
        if (!applicable) {
            return SignalRead.notApplicable();
        }
        SetupReviewView view = reviews.view(clusterId);
        if (view.reviewedAt() == null) {
            return new SignalRead(SignalState.OK, List.of(), 0, "The setup review has not run yet.", null);
        }
        List<ClusterSignal> open = view.findings().stream()
                .filter(f -> f.acceptance() == null || !f.acceptance().active())
                .filter(f -> !SetupSeverity.INFO.name().equals(f.severity()))
                .sorted(Comparator.comparing((SetupFindingView f) ->
                                !SetupSeverity.CRITICAL.name().equals(f.severity()))
                        .thenComparing(SetupFindingView::firstSeenAt))
                .map(f -> new ClusterSignal(
                        f.code() + ":" + f.subject(),
                        "setup-finding",
                        SetupSeverity.CRITICAL.name().equals(f.severity())
                                ? SignalSeverity.CRITICAL
                                : SignalSeverity.WARNING,
                        f.title(),
                        f.impact(),
                        f.firstSeenAt(),
                        true,
                        "setup-review"))
                .toList();
        return SignalRead.ok(open.stream().limit(limit).toList(), Math.max(0, open.size() - limit));
    }

    @Override
    public SignalRead activity(UUID clusterId, int limit) {
        return SignalRead.notApplicable();
    }
}
