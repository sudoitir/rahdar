package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionEntity;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A capture pattern on a cluster read from its logs names queues in the wildcards of that cluster's system. */
class CaptureAddressesTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final LogTargets logs = mock(LogTargets.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final CaptureAddresses addresses =
            new CaptureAddresses(mock(QueryPlanner.class), new SqlQueryParser(), snapshots, logs, extensions);

    private Set<String> of(String system, String pattern, String... queues) {
        when(logs.applies(CLUSTER)).thenReturn(true);
        when(logs.systemId(CLUSTER)).thenReturn(system);
        when(extensions.forCluster(CLUSTER, MessageTaps.class)).thenReturn(Optional.of(mock(MessageTaps.class)));
        when(snapshots.forCluster(CLUSTER))
                .thenReturn(Arrays.stream(queues)
                        .map(CaptureAddressesTest::snapshot)
                        .toList());
        MessageIndexSubscriptionEntity subscription = new MessageIndexSubscriptionEntity();
        subscription.setSubscriptionPattern(pattern);
        return addresses.of(CLUSTER, subscription);
    }

    private static QueueSnapshot snapshot(String queue) {
        return new QueueSnapshot(
                CLUSTER,
                UUID.randomUUID(),
                queue,
                queue,
                "ANYCAST",
                true,
                false,
                Instant.now(),
                0L,
                0,
                0,
                0,
                0,
                0,
                0,
                "queue",
                Map.of());
    }

    @Test
    void aClassicPatternCoversTheQueuesBelowItsSegment() {
        assertThat(of("activemq", "orders.>", "orders.eu.paid", "other")).containsExactly("orders.eu.paid");
    }

    @Test
    void aRabbitMqPatternCoversANameThatContinuesWithoutADot() {
        assertThat(of("rabbitmq", "orders*", "orders-eu", "other")).containsExactly("orders-eu");
    }

    @Test
    void anArtemisPatternStopsAtItsWord() {
        assertThat(of("artemis", "orders*", "orders-eu", "orders.eu")).containsExactly("orders-eu");
    }
}
