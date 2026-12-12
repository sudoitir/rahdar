package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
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

    private final ClusterFeatureService features;

    @EventListener
    void onTierCompleted(ScrapeTierCompleted event) {
        if (event.tier() == ScrapeTierCompleted.Tier.A) {
            Thread.startVirtualThread(() -> features.tick(event.clusterId()));
        }
    }
}
