package io.github.sudoitir.rahdar.feature.events;

import io.github.sudoitir.rahdar.feature.events.web.EventViews.BrokerEventView;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A cluster's newest broker events on its Overview, newest first. A cluster without live events has none. */
@Component
@RequiredArgsConstructor
class BrokerEventSignals implements ClusterSignalSource {

    private final BrokerEventService events;
    private final ClusterFeatureService features;

    @Override
    public String id() {
        return "events";
    }

    @Override
    public String label() {
        return "Broker events";
    }

    @Override
    public SignalRead attention(UUID clusterId, int limit) {
        return SignalRead.notApplicable();
    }

    @Override
    public SignalRead activity(UUID clusterId, int limit) {
        boolean applicable = features.current(clusterId)
                .entry(ClusterFeatureIds.EVENTS_LIVE)
                .map(FeatureLedger.Entry::visible)
                .orElse(false);
        if (!applicable) {
            return SignalRead.notApplicable();
        }
        List<BrokerEventView> page = events.page(
                        clusterId, new BrokerEventQuery(null, null, null, null, null, 1, limit, null))
                .data();
        return SignalRead.ok(
                page.stream().limit(limit).map(BrokerEventSignals::signal).toList(), 0);
    }

    private static ClusterSignal signal(BrokerEventView e) {
        String type = e.type().replace('_', ' ').toLowerCase();
        String words = Character.toUpperCase(type.charAt(0))
                + type.substring(1)
                + (e.destination() == null ? "" : " " + e.destination());
        return new ClusterSignal(
                String.valueOf(e.seq()),
                "broker-event",
                SignalSeverity.INFO,
                e.type(),
                words,
                e.occurredAt(),
                true,
                "events");
    }
}
