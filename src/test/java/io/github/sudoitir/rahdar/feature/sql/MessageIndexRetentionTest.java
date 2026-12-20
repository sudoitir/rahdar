package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionEntity;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionRepository;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Retention claims the queues a pattern names in the wildcards of the cluster's system, as search does. */
class MessageIndexRetentionTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final JdbcTemplate plain = mock(JdbcTemplate.class);
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final MessageIndexSubscriptionRepository subscriptions = mock(MessageIndexSubscriptionRepository.class);
    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final MessageIndexRetention retention =
            new MessageIndexRetention(jdbc, subscriptions, snapshots, mock(CaptureAddresses.class), lifecycle(), kinds);

    private static LifecycleRegistry lifecycle() {
        LifecycleRegistry lifecycle = mock(LifecycleRegistry.class);
        when(lifecycle.retention(MessageIndexStore.ID)).thenReturn(Optional.of(Duration.ofDays(7)));
        return lifecycle;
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

    private void expire(String system, String pattern, String queue) {
        MessageIndexSubscriptionEntity subscription = new MessageIndexSubscriptionEntity();
        subscription.setClusterId(CLUSTER);
        subscription.setSubscriptionPattern(pattern);
        subscription.setMode(CaptureMode.SAMPLE);
        subscription.setRetentionDays(1);
        when(jdbc.getJdbcTemplate()).thenReturn(plain);
        when(kinds.systemId(CLUSTER)).thenReturn(system);
        when(subscriptions.findAll()).thenReturn(List.of(subscription));
        when(subscriptions.findByClusterId(CLUSTER)).thenReturn(List.of(subscription));
        when(snapshots.forCluster(CLUSTER)).thenReturn(List.of(snapshot(queue)));
        retention.expire();
    }

    private void assertExpired(String queue) {
        ArgumentCaptor<Object[]> binds = ArgumentCaptor.forClass(Object[].class);
        verify(plain).update(anyString(), binds.capture());
        assertThat(binds.getValue()).contains(queue);
    }

    @Test
    void aClassicPatternClaimsTheQueuesBelowItsSegment() {
        expire("activemq", "orders.>", "orders.eu.paid");

        assertExpired("orders.eu.paid");
    }

    @Test
    void aRabbitMqPatternClaimsANameThatContinuesWithoutADot() {
        expire("rabbitmq", "orders*", "orders-eu");

        assertExpired("orders-eu");
    }

    @Test
    void anArtemisPatternDoesNotClaimWhatStopsAtItsWord() {
        expire("artemis", "orders*", "orders.eu");

        verify(plain, never()).update(anyString(), any(Object[].class));
    }
}
