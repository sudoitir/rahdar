package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Accuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Attention;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ChangesState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetterState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetters;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Freshness;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FreshnessState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Measure;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodeCount;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Rate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RecentChanges;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Stalled;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SystemGroup;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TopBacklogs;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Totals;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterSummary;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** The Dashboard's one read, for the clusters the caller may see. */
@Service
public class EstateOverviewService {

    private static final String NOT_READ = "The figures are not read yet.";
    private static final int WINDOW_SECONDS = 3600;
    private static final int STEP_SECONDS = 120;

    private final ClusterService clusters;

    public EstateOverviewService(ClusterService clusters) {
        this.clusters = clusters;
    }

    public Overview overview() {
        List<ClusterSummary> visible = clusters.list();
        Map<String, List<ClusterRow>> bySystem = new LinkedHashMap<>();
        Map<String, SystemView> systems = new LinkedHashMap<>();
        for (ClusterSummary c : visible) {
            systems.putIfAbsent(c.system().id(), c.system());
            bySystem.computeIfAbsent(c.system().id(), k -> new ArrayList<>()).add(row(c));
        }
        List<SystemGroup> groups = bySystem.entrySet().stream()
                .map(e -> new SystemGroup(systems.get(e.getKey()), e.getValue()))
                .toList();
        Measure none = new Measure(null, Accuracy.UNAVAILABLE, NOT_READ);
        return new Overview(
                Instant.now(),
                !visible.isEmpty(),
                visible.isEmpty() ? List.of() : List.of(NOT_READ),
                new Totals(visible.size(), none, none, none),
                groups,
                0,
                new Attention(List.of(), 0),
                new TopBacklogs(List.of(), 0),
                new Stalled(List.of(), 0),
                new RecentChanges(ChangesState.RESTRICTED, NOT_READ, List.of()));
    }

    private static ClusterRow row(ClusterSummary c) {
        return new ClusterRow(
                c.id(),
                c.name(),
                c.environmentId(),
                c.health(),
                c.healthCause(),
                c.reachability(),
                c.lastSeenAt(),
                new Freshness(null, FreshnessState.UNAVAILABLE, NOT_READ),
                new NodeCount(c.nodeCount(), 0),
                new Measure(null, Accuracy.UNAVAILABLE, NOT_READ),
                null,
                null,
                0,
                new Rate(RateState.UNAVAILABLE, NOT_READ, WINDOW_SECONDS, STEP_SECONDS, List.of()),
                new DeadLetters(DeadLetterState.UNAVAILABLE, null, NOT_READ),
                null);
    }
}
