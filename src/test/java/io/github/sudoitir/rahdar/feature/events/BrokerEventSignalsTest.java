package io.github.sudoitir.rahdar.feature.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.notification.EventTypes;
import io.github.sudoitir.rahdar.feature.events.web.EventViews.BrokerEventPageView;
import io.github.sudoitir.rahdar.feature.events.web.EventViews.BrokerEventView;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService.Ledger;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalRead;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource.SignalState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BrokerEventSignalsTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    private final UUID cluster = UUID.randomUUID();
    private final BrokerEventService events = mock(BrokerEventService.class);
    private final ClusterFeatureService features = mock(ClusterFeatureService.class);
    private final BrokerEventSignals signals = new BrokerEventSignals(events, features);

    private void ledger(FeatureState state) {
        Entry entry = new Entry(ClusterFeatureIds.EVENTS_LIVE, "Live events", "g", null, state, "", null, List.of());
        when(features.current(cluster)).thenReturn(new Ledger(1, NOW, false, false, List.of(entry)));
    }

    private static BrokerEventView event(long seq, String type, String destination) {
        BrokerEventView e = mock(BrokerEventView.class);
        when(e.seq()).thenReturn(seq);
        when(e.type()).thenReturn(type);
        when(e.destination()).thenReturn(destination);
        when(e.occurredAt()).thenReturn(NOW.minusSeconds(seq));
        return e;
    }

    @Test
    void eventsTheBrokerRefusesTheAccountAreSaidToBeUnavailableNotAbsent() {
        ledger(FeatureState.REFUSED);

        SignalRead read = signals.activity(cluster, 5);

        assertThat(read.state()).isEqualTo(SignalState.UNAVAILABLE);
        assertThat(read.reason()).contains("refuses");
    }

    @Test
    void theNewestEventsComeBackAsTheStoreOrdersThemAndAreBounded() {
        ledger(FeatureState.AVAILABLE);
        BrokerEventPageView page = mock(BrokerEventPageView.class);
        List<BrokerEventView> data = List.of(event(1, "CONNECTION_CREATED", "orders"), event(2, "ADDRESS_ADDED", null));
        when(page.data()).thenReturn(data);
        when(events.page(any(), any())).thenReturn(page);

        SignalRead read = signals.activity(cluster, 10);

        assertThat(read.state()).isEqualTo(SignalState.OK);
        assertThat(read.items()).extracting(s -> s.kind()).containsOnly("broker-event");
        assertThat(read.items().getFirst().words()).isEqualTo("Connection created orders");
        assertThat(read.items().getFirst().path()).isEqualTo("events");
        ArgumentCaptor<BrokerEventQuery> query = forClass(BrokerEventQuery.class);
        verify(events).page(any(), query.capture());
        assertThat(query.getValue().size()).isEqualTo(10);
        assertThat(query.getValue().page()).isEqualTo(1);
        // Left out by the read, not after it: a page of deliveries would otherwise hold no news at all.
        assertThat(query.getValue().except())
                .contains(EventTypes.MESSAGE_DELIVERED, EventTypes.MESSAGE_EXPIRED, EventTypes.CHANNEL_OPENED)
                .doesNotContain(
                        EventTypes.CLIENT_DISCONNECTED,
                        EventTypes.CONSUMER_DETACHED,
                        EventTypes.CONSUMER_SLOW,
                        EventTypes.RESOURCE_CREATED,
                        EventTypes.RESOURCE_DELETED);
    }

    @Test
    void aClusterWithoutLiveEventsHasNoSuchSourceAndTheStoreIsNotRead() {
        ledger(FeatureState.NOT_APPLICABLE);

        assertThat(signals.activity(cluster, 10).state()).isEqualTo(SignalState.NOT_APPLICABLE);
        verify(events, never()).page(any(), any());
    }

    @Test
    void thereIsNoAttention() {
        assertThat(signals.attention(cluster, 20).state()).isEqualTo(SignalState.NOT_APPLICABLE);
    }

    @Test
    void anEventTypeReadsAsWords() {
        assertThat(BrokerEventSignals.eventWords("openbroker.client.disconnected"))
                .isEqualTo("Client disconnected");
        assertThat(BrokerEventSignals.eventWords("CONSUMER_CREATED")).isEqualTo("Consumer created");
        assertThat(BrokerEventSignals.eventWords("")).isEqualTo("Broker event");
    }
}
