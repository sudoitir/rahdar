package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthService;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeProperties;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** Digests are kept and shared, never left hanging by a build that fails, and dropped with their cluster. */
class EstateDigestsTest {

    private final CrossNodeAggregator aggregator = mock(CrossNodeAggregator.class);
    private final RegisteredCluster cluster = mock(RegisteredCluster.class);
    private final UUID id = UUID.randomUUID();
    private EstateDigests digests;

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ConsumerHealthService> emptyProvider() {
        return mock(ObjectProvider.class);
    }

    private void build() {
        ScrapeProperties scrape = mock(ScrapeProperties.class);
        when(scrape.tierCInterval()).thenReturn(Duration.ofMinutes(5));
        when(cluster.getId()).thenReturn(id);
        when(cluster.getName()).thenReturn("prod");
        digests = new EstateDigests(
                mock(ClusterDirectory.class),
                mock(ClusterKinds.class),
                mock(ClusterService.class),
                aggregator,
                emptyProvider(),
                mock(MetricSamples.class),
                mock(DeadLetterCache.class),
                mock(ScopeHierarchy.class),
                scrape);
    }

    @Test
    void aDigestIsBuiltOnceWithinItsTtl() {
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());

        EstateDigests.Digest first = digests.of(cluster);
        EstateDigests.Digest second = digests.of(cluster);

        assertThat(second).isSameAs(first);
        verify(aggregator, times(1)).rollUp(id);
    }

    @Test
    void aBuildThatFailsWithAnErrorReleasesTheCallerAndTheNextRequestBuildsAgain() {
        build();
        when(aggregator.rollUp(id)).thenThrow(new LinkageError("broken")).thenReturn(List.of());

        assertThatThrownBy(() -> digests.of(cluster)).isInstanceOf(LinkageError.class);
        EstateDigests.Digest again = digests.of(cluster);

        assertThat(again.readable()).isTrue();
        verify(aggregator, times(2)).rollUp(id);
    }

    @Test
    void aClusterThatIsNoLongerRegisteredIsDropped() {
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        digests.of(cluster);

        digests.retainOnly(List.of());
        digests.of(cluster);

        verify(aggregator, times(2)).rollUp(id);
    }
}
