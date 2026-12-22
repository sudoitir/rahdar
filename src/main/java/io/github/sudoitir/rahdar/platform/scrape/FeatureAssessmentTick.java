package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Lets the replica that scrapes a cluster assess what the cluster can do once a minute (ADR-0258). The scrape runs only
 * on the cluster's owner, so no other replica asks a broker.
 */
@Component
@RequiredArgsConstructor
class FeatureAssessmentTick {

    /** An assessment runs once a minute, so it may wait for a later tick; all clusters at once would crowd out reads. */
    private final Semaphore assessing = new Semaphore(8);

    private final ClusterFeatureService features;

    @EventListener
    void onTierCompleted(ScrapeTierCompleted event) {
        if (event.tier() == ScrapeTierCompleted.Tier.A) {
            Thread.startVirtualThread(() -> tick(event.clusterId()));
        }
    }

    private void tick(UUID clusterId) {
        if (assessing.tryAcquire()) {
            try {
                features.tick(clusterId);
            } finally {
                assessing.release();
            }
        }
    }
}
