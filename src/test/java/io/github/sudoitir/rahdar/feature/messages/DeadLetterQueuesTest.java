package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A queue is refused as not a dead-letter queue only when the cluster's dead-letter destinations are known. */
class DeadLetterQueuesTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final DeadLetterCache cache = mock(DeadLetterCache.class);
    private final DeadLetterMappings mappings = mock(DeadLetterMappings.class);
    private final DeadLetterQueues queues = new DeadLetterQueues(cache, mappings);

    private void read(Map<String, String> destinations) {
        when(cache.of(CLUSTER))
                .thenReturn(new DeadLetterCache.Entry(
                        destinations, Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));
        when(mappings.entities(CLUSTER)).thenReturn(List.of());
    }

    @Test
    void aQueueOutsideTheKnownDeadLetterDestinationsIsKnownNotToBeOne() {
        read(Map.of("DLQ", "dead-letter"));

        assertThat(queues.knownNotDeadLetter(CLUSTER, "orders", "orders.addr")).isTrue();
    }

    @Test
    void aQueueOnADeadLetterAddressOrNamedAsOneIsNot() {
        read(Map.of("DLQ", "dead-letter"));

        assertThat(queues.knownNotDeadLetter(CLUSTER, "DLQ", "DLQ")).isFalse();
        assertThat(queues.knownNotDeadLetter(CLUSTER, "dlq.node-a", "DLQ")).isFalse();
    }

    @Test
    void nothingIsKnownWhenTheSettingsWereNeverRead() {
        when(cache.of(CLUSTER))
                .thenReturn(new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.DESTINATIONS));

        assertThat(queues.knownNotDeadLetter(CLUSTER, "orders", "orders")).isFalse();
    }

    @Test
    void theLookupSaysTrueFalseOrNothingForWhatItKnows() {
        read(Map.of("DLQ", "dead-letter"));
        DeadLetterQueues.Lookup lookup = queues.of(CLUSTER);

        assertThat(lookup.deadLetter("DLQ", "DLQ")).contains(true);
        assertThat(lookup.deadLetter("dlq.node-a", "DLQ")).contains(true);
        assertThat(lookup.deadLetter("orders", "orders.addr")).contains(false);
    }

    @Test
    void theLookupIsUnknownNotFalseWhenTheSettingsWereNeverRead() {
        when(cache.of(CLUSTER))
                .thenReturn(new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.DESTINATIONS));

        assertThat(queues.of(CLUSTER).deadLetter("orders", "orders")).isEmpty();
    }
}
