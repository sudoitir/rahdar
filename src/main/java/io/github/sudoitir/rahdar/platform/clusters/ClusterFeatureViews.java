package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterFeaturesView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.FeatureEntryView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.FeatureNodeView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.FeatureRemedyView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A cluster's ledger as the API shows it (ADR-0258). A caller who may not read the cluster sees the states, and a reason
 * that says only what kind of answer it is: hosts, releases and configuration snippets name the cluster's inside.
 */
final class ClusterFeatureViews {

    private ClusterFeatureViews() {}

    static ClusterFeaturesView of(ClusterFeatureService.Ledger ledger, boolean redacted) {
        return new ClusterFeaturesView(
                ledger.revision(),
                ledger.assessedAt(),
                ledger.stale(),
                ledger.pending(),
                redacted,
                modeOf(ledger.entries()),
                ledger.entries().stream().map(e -> entry(e, redacted)).toList());
    }

    /**
     * The cluster's metadata mode, read from the controller quorum's entry: a quorum is KRaft's, and a quorum missing for
     * its mode is ZooKeeper's. Anything else is not known, and is not guessed.
     */
    static String modeOf(List<Entry> entries) {
        return entries.stream()
                .filter(e -> ClusterFeatureIds.KAFKA_QUORUM.equals(e.id()))
                .findFirst()
                .map(e -> switch (e.state()) {
                    case AVAILABLE -> "KRaft";
                    // The driver says the quorum is missing for the mode: unavailable, or not applicable once the
                    // cluster's mode is settled as the one that lacks it.
                    case UNAVAILABLE, NOT_APPLICABLE ->
                        e.remedy() != null && "mode".equals(e.remedy().cause()) ? "ZooKeeper" : null;
                    default -> null;
                })
                .orElse(null);
    }

    /** Each feature's state by id, for a list of clusters. */
    static Map<String, FeatureState> states(ClusterFeatureService.Ledger ledger) {
        Map<String, FeatureState> out = new LinkedHashMap<>();
        ledger.entries().forEach(e -> out.put(e.id(), e.state()));
        return out;
    }

    /** Entries as a client reads them, with nothing redacted: for a check by someone who may register clusters. */
    static List<FeatureEntryView> entries(List<Entry> entries) {
        return entries.stream().map(e -> entry(e, false)).toList();
    }

    private static FeatureEntryView entry(Entry e, boolean redacted) {
        return new FeatureEntryView(
                e.id(),
                e.label(),
                e.group(),
                e.access(),
                e.state(),
                redacted ? generic(e.state()) : e.reason(),
                e.remedy() == null ? null : remedy(e.remedy(), redacted),
                redacted
                        ? List.of()
                        : e.nodes().stream()
                                .map(n -> new FeatureNodeView(
                                        n.nodeId(), n.name(), n.version(), n.supported(), n.unknown()))
                                .toList());
    }

    private static FeatureRemedyView remedy(Remedy r, boolean redacted) {
        return redacted
                ? new FeatureRemedyView(r.kind(), "", null, null, r.targetVersion(), r.cause())
                : new FeatureRemedyView(r.kind(), r.text(), r.snippet(), r.mediaType(), r.targetVersion(), r.cause());
    }

    private static String generic(FeatureState state) {
        return switch (state) {
            case AVAILABLE -> "";
            case UNAVAILABLE -> "This cluster cannot do this.";
            case REFUSED -> "The broker refused this for the connection's account.";
            case UNKNOWN -> "Not established yet.";
            case NOT_APPLICABLE -> "This kind of cluster does not have it.";
        };
    }
}
