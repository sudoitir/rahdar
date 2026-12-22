package io.github.sudoitir.rahdar.feature.events;

import io.github.sudoitir.openbroker.notification.EventTypes;
import io.github.sudoitir.rahdar.feature.events.web.EventViews.BrokerEventView;
import io.github.sudoitir.rahdar.kernel.core.Cursor;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A cluster's newest broker events on its Overview, without its traffic. A cluster without live events has none. */
@Component
@RequiredArgsConstructor
class BrokerEventSignals implements ClusterSignalSource {

    private final BrokerEventService events;
    private final ClusterFeatureService features;

    /**
     * What clients do all day, which would push everything else off a short list: what happens to single messages, and a
     * client, a session or a consumer that opens in the usual way, or a session that closes. News is kept: a client or
     * a consumer that left, a slow consumer, a resource made or removed, and every type a system names itself.
     */
    static final Set<String> TRAFFIC = Set.of(
            EventTypes.MESSAGE_DELIVERED,
            EventTypes.MESSAGE_EXPIRED,
            EventTypes.CHANNEL_OPENED,
            EventTypes.CHANNEL_CLOSED,
            EventTypes.CLIENT_CONNECTED,
            EventTypes.CONSUMER_ATTACHED);

    /** After every event there is: the newest page, without counting the whole history for a total nobody shows. */
    private static final Cursor NEWEST = new Cursor(Long.MAX_VALUE, 0);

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
        Optional<FeatureLedger.Entry> feature = features.current(clusterId).entry(ClusterFeatureIds.EVENTS_LIVE);
        if (!feature.map(FeatureLedger.Entry::visible).orElse(false)) {
            return SignalRead.notApplicable();
        }
        if (feature.get().state() == FeatureLedger.FeatureState.REFUSED) {
            return new SignalRead(
                    SignalState.UNAVAILABLE,
                    List.of(),
                    0,
                    "The broker refuses its events to the connection's account.",
                    null);
        }
        List<BrokerEventView> page = events.page(
                        clusterId, new BrokerEventQuery(null, TRAFFIC, null, null, null, null, 1, limit, NEWEST))
                .data();
        return SignalRead.ok(
                page.stream().limit(limit).map(BrokerEventSignals::signal).toList(), 0);
    }

    private static final String SDK_PREFIX = "openbroker.";

    /** An event type such as {@code openbroker.client.disconnected} in words: "Client disconnected". */
    static String eventWords(String type) {
        String bare = type == null ? "" : type.trim();
        if (bare.startsWith(SDK_PREFIX)) {
            bare = bare.substring(SDK_PREFIX.length());
        }
        String spaced = bare.replace('.', ' ')
                .replace('_', ' ')
                .replace('-', ' ')
                .trim()
                .toLowerCase(Locale.ROOT);
        return spaced.isEmpty() ? "Broker event" : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    private static ClusterSignal signal(BrokerEventView e) {
        String words = eventWords(e.type()) + (e.destination() == null ? "" : " " + e.destination());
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
