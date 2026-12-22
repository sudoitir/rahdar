package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.platform.scrape.ScrapeTierCompleted;
import java.util.concurrent.Semaphore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Evaluates rules right after the tier their data source depends on has persisted (ADR-0035)
 * — never on an independent timer. Tier A persisted HA state, so state-condition rules
 * (split-brain, node down, replication behind, cluster degraded) evaluate; tiers B and C
 * persisted queue snapshots and metric samples, so metric-threshold rules do.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class AlertScrapeListener {

    /** Clusters complete a tier side by side; this many are evaluated at once, so they do not take every connection. */
    private static final int EVALUATING = 3;

    private final Semaphore evaluating = new Semaphore(EVALUATING);
    private final AlertEvaluator evaluator;

    @EventListener
    void onTierCompleted(ScrapeTierCompleted event) {
        String kind = event.tier() == ScrapeTierCompleted.Tier.A ? "STATE" : "METRIC_THRESHOLD";
        evaluating.acquireUninterruptibly();
        try {
            evaluator.evaluate(event.clusterId(), kind);
        } catch (RuntimeException e) {
            log.warn("{} alert evaluation failed for cluster {}: {}", kind, event.clusterId(), e.toString());
        } finally {
            evaluating.release();
        }
    }
}
