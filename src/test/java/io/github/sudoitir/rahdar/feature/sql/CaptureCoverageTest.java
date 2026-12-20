package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageCaptureNodeEntity;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageCaptureNodeRepository;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionEntity;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionRepository;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Capture coverage reads a subscription's pattern in the wildcards of the system the cluster runs. */
class CaptureCoverageTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();

    private final MessageIndexSubscriptionRepository subscriptions = mock(MessageIndexSubscriptionRepository.class);
    private final MessageCaptureNodeRepository captureNodes = mock(MessageCaptureNodeRepository.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final CaptureCoverage coverage = new CaptureCoverage(subscriptions, captureNodes, kinds);

    private void capturing(String system, String pattern) {
        MessageIndexSubscriptionEntity subscription = new MessageIndexSubscriptionEntity();
        subscription.setId(UUID.randomUUID());
        subscription.setSubscriptionPattern(pattern);
        subscription.setEnabled(true);
        subscription.setMode(CaptureMode.CAPTURE);
        MessageCaptureNodeEntity active = mock(MessageCaptureNodeEntity.class);
        when(active.getCaptureState()).thenReturn(CaptureState.ACTIVE);
        when(kinds.systemId(CLUSTER)).thenReturn(system);
        when(subscriptions.findByClusterId(CLUSTER)).thenReturn(List.of(subscription));
        when(captureNodes.findBySubscriptionIdAndNodeId(subscription.getId(), NODE))
                .thenReturn(Optional.of(active));
    }

    @Test
    void aClassicPatternCoversTheAddressesBelowItsSegment() {
        capturing("activemq", "orders.>");

        assertThat(coverage.isCaptured(CLUSTER, NODE, "orders.eu.paid")).isTrue();
    }

    @Test
    void aRabbitMqPatternCoversANameThatContinuesWithoutADot() {
        capturing("rabbitmq", "orders*");

        assertThat(coverage.isCaptured(CLUSTER, NODE, "orders-eu")).isTrue();
    }

    @Test
    void anArtemisPatternStopsAtItsWord() {
        capturing("artemis", "orders*");

        assertThat(coverage.isCaptured(CLUSTER, NODE, "orders-eu")).isTrue();
        assertThat(coverage.isCaptured(CLUSTER, NODE, "orders.eu")).isFalse();
    }
}
