package io.github.sudoitir.rahdar.platform.clusters;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Requirement;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureRegistry;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService.Cause;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A cluster whose brokers are asked again what they serve while a feature is missing for a release, so that an upgrade
 * lights it up without registering the cluster again, and never otherwise (ADR-0267).
 */
class ClusterFeatureRereadTest {

    private static final ClusterFeatureDef REASSIGNMENT = ClusterFeatureDef.write(
            "kafka.reassignment", "Move replicas", "observe", new Requirement.HasCapability("kafka.reassignment"));

    /** A clock the test moves. */
    private static final class MovingClock extends Clock {
        private Instant now = Instant.parse("2026-12-18T10:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final UUID cluster = UUID.randomUUID();
    private final ClusterFeatureStore store = mock(ClusterFeatureStore.class);
    private final FeatureFactsReader facts = mock(FeatureFactsReader.class);
    private final RahdarBus bus = mock(RahdarBus.class);
    private final MovingClock clock = new MovingClock();
    private ClusterFeatureService service;

    @BeforeEach
    void setUp() {
        FeatureRegistry registry = mock(FeatureRegistry.class);
        FeatureDescriptor module = FeatureDescriptor.builder()
                .id("kafka")
                .title("Kafka")
                .kind(FeatureDescriptor.Kind.FEATURE)
                .clusterFeature(REASSIGNMENT)
                .build();
        when(registry.enabled()).thenReturn(List.of(module));
        ClusterOwnership ownership = mock(ClusterOwnership.class);
        when(ownership.owns(cluster)).thenReturn(true);
        when(store.load(cluster)).thenReturn(Optional.empty());
        service = new ClusterFeatureService(
                registry,
                store,
                facts,
                ownership,
                mock(CapabilityAssessments.class),
                mock(SseHub.class),
                bus,
                mock(SystemExtensions.class),
                clock);
    }

    private void brokersServe(boolean reassignment) {
        CapabilityFact fact = reassignment
                ? new CapabilityFact(FeatureState.AVAILABLE, "served", null)
                : new CapabilityFact(
                        FeatureState.UNAVAILABLE,
                        "Not served by every broker.",
                        new Remedy(
                                RemedyKind.VERSION, "Upgrade every broker to Kafka 2.4 or later.", null, null, null));
        when(facts.live(cluster))
                .thenReturn(new FeatureFactsReader.Read(
                        new Facts(
                                "kafka",
                                "Kafka",
                                true,
                                Set.of(),
                                Set.of(),
                                Set.of(),
                                Map.of("kafka.reassignment", fact, FeatureLedger.MANAGEMENT_WRITE, fact),
                                List.of()),
                        true));
    }

    @Test
    void aFeatureMissingForAReleaseIsReadAgainOnceEveryTenMinutesAndNotBefore() {
        brokersServe(false);

        service.assess(cluster, Cause.PERIODIC);
        clock.advance(Duration.ofMinutes(9));
        service.assess(cluster, Cause.PERIODIC);
        verify(bus, never()).publish(any());

        clock.advance(Duration.ofMinutes(1));
        service.assess(cluster, Cause.PERIODIC);
        verify(bus, times(1)).publish(new ReplicaSignal(ClusterFeatureService.REREAD, cluster.toString()));

        clock.advance(Duration.ofMinutes(9));
        service.assess(cluster, Cause.PERIODIC);
        verify(bus, times(1)).publish(new ReplicaSignal(ClusterFeatureService.REREAD, cluster.toString()));
    }

    @Test
    void everyReplicaHasItsOwnConnectionReadItsBrokersAgainWhenTheOwnerAsks() {
        service.onReread(new ReplicaSignal(ClusterFeatureService.REREAD, cluster.toString()));

        verify(facts).rereadBrokers(cluster);
    }

    @Test
    void aClusterWithNothingAnUpgradeCouldLightUpIsNeverReadAgain() {
        brokersServe(true);

        for (int i = 0; i < 5; i++) {
            service.assess(cluster, Cause.PERIODIC);
            clock.advance(Duration.ofMinutes(11));
        }

        verify(bus, never()).publish(any());
    }

    @Test
    void anUpgradeShowsAtOnceAndEndsTheReadingAgain() {
        brokersServe(false);
        service.assess(cluster, Cause.PERIODIC);
        clock.advance(Duration.ofMinutes(10));
        service.assess(cluster, Cause.PERIODIC);
        verify(bus, times(1)).publish(new ReplicaSignal(ClusterFeatureService.REREAD, cluster.toString()));

        brokersServe(true);
        clock.advance(Duration.ofMinutes(10));
        service.assess(cluster, Cause.PERIODIC);

        verify(bus, times(1)).publish(new ReplicaSignal(ClusterFeatureService.REREAD, cluster.toString()));
    }
}
