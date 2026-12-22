package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthService;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarkChanges.QuietMarksChanged;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeTierCompleted;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** Digests are kept and shared, never left hanging by a build that fails, and dropped with their cluster. */
class EstateDigestsTest {

    private final CrossNodeAggregator aggregator = mock(CrossNodeAggregator.class);
    private final RegisteredCluster cluster = mock(RegisteredCluster.class);
    private final UUID id = UUID.randomUUID();
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final ClusterService clusterService = mock(ClusterService.class);
    private final MetricSamples samples = mock(MetricSamples.class);
    private final ConsumerHealthService healthService = mock(ConsumerHealthService.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);

    @SuppressWarnings("unchecked")
    private ObjectProvider<ConsumerHealthService> healthProvider = emptyProvider();

    private EstateDigests digests;

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ConsumerHealthService> emptyProvider() {
        return mock(ObjectProvider.class);
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ConsumerHealthService> provider(ConsumerHealthService service) {
        ObjectProvider<ConsumerHealthService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(service);
        return provider;
    }

    private void build() {
        ScrapeCadence cadence = mock(ScrapeCadence.class);
        when(cadence.staleAfter()).thenReturn(Duration.ofMinutes(10));
        when(cluster.getId()).thenReturn(id);
        when(cluster.getName()).thenReturn("prod");
        when(kinds.reports(any(), any())).thenReturn(true);
        digests = new EstateDigests(
                directory,
                kinds,
                clusterService,
                aggregator,
                healthProvider,
                samples,
                mock(DeadLetterCache.class),
                mock(ScopeHierarchy.class),
                cadence);
    }

    private static ConsumerHealth verdict(String name, Verdict verdict, Integer depth) {
        return new ConsumerHealth(
                null,
                name,
                "artemis.queue/" + name,
                verdict,
                "cause",
                ConsumerHealth.Source.DERIVED,
                null,
                depth == null ? null : Long.valueOf(depth),
                1,
                0,
                0,
                false,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                1,
                1,
                null,
                null,
                false,
                null,
                true);
    }

    private ClusterNode answeringNode() {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        when(node.getObservedCycle()).thenReturn(1L);
        when(node.getLastSeenAt()).thenReturn(Instant.now());
        return node;
    }

    @Test
    void anOlderDigestIsServedWhileTheNextOneIsBuiltAndNotForLong() {
        build();
        AtomicLong now = new AtomicLong();
        digests.clock = now::get;
        AtomicInteger builds = new AtomicInteger();
        CountDownLatch second = new CountDownLatch(1);
        when(aggregator.rollUp(id)).thenAnswer(_ -> {
            if (builds.incrementAndGet() == 2) {
                second.await();
            }
            return List.of();
        });
        EstateDigests.Digest first = digests.of(cluster);

        now.addAndGet(EstateDigests.TTL.toNanos() + 1);
        assertThat(digests.of(cluster)).isSameAs(first);
        assertThat(digests.of(cluster)).isSameAs(first);
        second.countDown();
        await().until(() -> digests.of(cluster) != first);
        assertThat(builds).hasValue(2);

        EstateDigests.Digest next = digests.of(cluster);
        now.addAndGet(EstateDigests.SERVED_FOR.toNanos());
        assertThat(digests.of(cluster)).isNotSameAs(next);
        assertThat(builds).hasValue(3);
    }

    @Test
    void aFailedBuildNeitherReplacesAGoodDigestNorIsServedOnceItIsOld() {
        build();
        AtomicLong now = new AtomicLong();
        digests.clock = now::get;
        AtomicInteger builds = new AtomicInteger();
        AtomicBoolean broken = new AtomicBoolean();
        when(aggregator.rollUp(id)).thenAnswer(_ -> {
            builds.incrementAndGet();
            if (broken.get()) {
                throw new IllegalStateException("cache unreadable");
            }
            return List.of();
        });
        EstateDigests.Digest good = digests.of(cluster);

        broken.set(true);
        now.addAndGet(EstateDigests.TTL.toNanos() + 1);
        digests.of(cluster);
        await().until(() -> builds.get() >= 2);
        assertThat(digests.of(cluster)).isSameAs(good);

        now.addAndGet(EstateDigests.SERVED_FOR.toNanos());
        assertThat(digests.of(cluster).readable()).isFalse();
        broken.set(false);
        now.addAndGet(EstateDigests.TTL.toNanos() + 1);
        assertThat(digests.of(cluster).readable()).isTrue();
    }

    @Test
    void aBuildThatFailsWithAnExceptionIsAnUnavailableDigestNotAnError() {
        build();
        when(aggregator.rollUp(id)).thenThrow(new IllegalStateException("cache unreadable"));

        EstateDigests.Digest digest = digests.of(cluster);

        assertThat(digest.readable()).isFalse();
        assertThat(digest.failure()).isNotBlank();
        assertThat(digest.subscriptions()).isEmpty();
    }

    @Test
    void healthThatCannotBeJudgedLeavesItUnknownAndARateThatCannotBeReadIsAbsent() {
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        when(clusterService.healthFor(id)).thenThrow(new IllegalStateException("no judge"));
        when(samples.rateSeries(any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("db"));

        EstateDigests.Digest digest = digests.of(cluster);

        assertThat(digest.readable()).isTrue();
        assertThat(digest.health()).isEqualTo(ClusterHealth.Level.UNKNOWN);
        assertThat(digest.rate()).isNull();
    }

    @Test
    void aMarkOnTheClusterIsInTheNextDigestAndLeavesTheOthersAlone() {
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        EstateDigests.Digest before = digests.of(cluster);

        digests.onMarksChanged(new QuietMarksChanged(UUID.randomUUID()));
        assertThat(digests.of(cluster)).isSameAs(before);

        digests.onMarksChanged(new QuietMarksChanged(id));
        assertThat(digests.of(cluster)).isNotSameAs(before);
    }

    /** The build that was under way read the marks before the change, so it must not take the place of what came after. */
    @Test
    void aBuildFromBeforeAMarkNeverReplacesTheDigestThatHasIt() {
        build();
        AtomicLong now = new AtomicLong();
        digests.clock = now::get;
        AtomicInteger builds = new AtomicInteger();
        CountDownLatch second = new CountDownLatch(1);
        when(aggregator.rollUp(id)).thenAnswer(_ -> {
            if (builds.incrementAndGet() == 2) {
                second.await();
            }
            return List.of();
        });
        digests.of(cluster);
        now.addAndGet(EstateDigests.TTL.toNanos() + 1);
        digests.of(cluster);
        await().until(() -> builds.get() == 2);

        digests.onMarksChanged(new QuietMarksChanged(id));
        EstateDigests.Digest marked = digests.of(cluster);
        assertThat(builds).hasValue(3);
        second.countDown();

        // The next build starts only once the late one is over: until then everybody is given the marked digest.
        now.addAndGet(EstateDigests.TTL.toNanos() + 1);
        List<EstateDigests.Digest> given = new ArrayList<>();
        await().until(() -> {
            EstateDigests.Digest digest = digests.of(cluster);
            if (builds.get() == 3) {
                given.add(digest);
            }
            return builds.get() == 4;
        });
        assertThat(given).allSatisfy(d -> assertThat(d).isSameAs(marked));
    }

    @Test
    void anOldReachableClusterWithNoSubscriptionIsKnownToBeEmptyAndANewOneIsNot() {
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        ClusterNode answering = answeringNode();
        when(directory.nodes(id)).thenReturn(List.of(answering));
        when(cluster.getCreatedAt()).thenReturn(Instant.now().minus(Duration.ofHours(1)));
        assertThat(digests.of(cluster).emptyIsKnown()).isTrue();

        digests.retainOnly(List.of());
        when(cluster.getCreatedAt()).thenReturn(Instant.now());
        assertThat(digests.of(cluster).emptyIsKnown()).isFalse();
    }

    @Test
    void onlySubscriptionsWhoseConsumersStoppedWithMessagesWaitingAreKeptAsStalled() {
        healthProvider = provider(healthService);
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        ConsumerHealth stalled = verdict("orders", Verdict.STALLED, 5);
        ConsumerHealth idle = verdict("idle", Verdict.NO_CONSUMERS, 0);
        ConsumerHealth healthy = verdict("ok", Verdict.HEALTHY, 9);
        ConsumerHealth none = verdict("nobody", Verdict.NO_CONSUMERS, 3);
        ConsumerHealth unknown = verdict("unknown", Verdict.NO_CONSUMERS, null);
        when(healthService.judged(eq(id), any())).thenReturn(List.of(stalled, idle, healthy, none, unknown));

        EstateDigests.Digest digest = digests.of(cluster);

        assertThat(digest.stalled()).extracting(EstateDigests.StalledRow::name).containsExactly("orders", "nobody");
    }

    @Test
    void verdictsThatCannotBeJudgedLeaveNoStalledRows() {
        healthProvider = provider(healthService);
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        when(healthService.judged(eq(id), any())).thenThrow(new IllegalStateException("no samples"));

        assertThat(digests.of(cluster).stalled()).isEmpty();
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
    void healthNotesAreKeptMostSevereFirstUpToFiveAndTheRestAreCounted() {
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        when(clusterService.healthFor(id))
                .thenReturn(new ClusterHealth(
                        id,
                        ClusterHealth.Level.CRITICAL,
                        List.of(),
                        SplitBrainStatus.NONE,
                        false,
                        List.of("a", "b", "c", "d", "e", "f", "g"),
                        List.of()));

        EstateDigests.Digest digest = digests.of(cluster);

        assertThat(digest.healthNotes()).containsExactly("a", "b", "c", "d", "e");
        assertThat(digest.healthNotesTruncated()).isEqualTo(2);
        assertThat(digest.healthCause()).isEqualTo("a");
    }

    @Test
    void aSystemThatDoesNotReportMessagesAddedGetsNoRateAndIsFlagged() {
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        when(kinds.reports(id, MetricKeys.ENQUEUED.name())).thenReturn(false);
        when(kinds.reports(id, MetricKeys.ACKNOWLEDGED.name())).thenReturn(false);
        when(kinds.reports(id, MetricKeys.IN_FLIGHT.name())).thenReturn(false);

        EstateDigests.Digest digest = digests.of(cluster);

        assertThat(digest.reportsAdded()).isFalse();
        assertThat(digest.reportsInFlight()).isFalse();
        assertThat(digest.rate()).isNull();
        assertThat(digest.reportsAcknowledged()).isFalse();
        assertThat(digest.acknowledged()).isNull();
        verify(samples, never()).rateSeries(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aNodeThatFailsIsSeenByTheScrapeWithNobodyOnThePage() {
        build();
        when(aggregator.rollUp(id)).thenReturn(List.of());
        ClusterNode node = answeringNode();
        when(node.getName()).thenReturn("b2");
        when(directory.nodes(id)).thenReturn(List.of(node));
        digests.onTierCompleted(new ScrapeTierCompleted(id, ScrapeTierCompleted.Tier.A));

        when(node.getLastError()).thenReturn("no answer");
        digests.onTierCompleted(new ScrapeTierCompleted(id, ScrapeTierCompleted.Tier.A));
        Instant failed = Instant.now();

        assertThat(digests.of(cluster).silentNodes()).singleElement().satisfies(silent -> {
            assertThat(silent.sinceKind()).isEqualTo(SinceKind.EXACT);
            assertThat(silent.since()).isBeforeOrEqualTo(failed);
        });
    }

    @Test
    void aWatchThatCannotReadTheNodesNeverStopsTheScrape() {
        build();
        when(directory.nodes(id)).thenThrow(new IllegalStateException("db"));

        assertThatCode(() -> digests.onTierCompleted(new ScrapeTierCompleted(id, ScrapeTierCompleted.Tier.A)))
                .doesNotThrowAnyException();
    }

    @Test
    void healthSinceHoldsWhileTheLevelHoldsAndStartsAgainWhenItChanges() {
        build();
        Instant first = Instant.parse("2026-12-05T10:00:00Z");

        assertThat(digests.sinceOf(id, ClusterHealth.Level.CRITICAL, ClusterReach.ReachState.REACHABLE, first))
                .isEqualTo(first);
        assertThat(digests.sinceOf(
                        id, ClusterHealth.Level.CRITICAL, ClusterReach.ReachState.REACHABLE, first.plusSeconds(60)))
                .isEqualTo(first);
        assertThat(digests.sinceOf(
                        id, ClusterHealth.Level.OK, ClusterReach.ReachState.REACHABLE, first.plusSeconds(120)))
                .isEqualTo(first.plusSeconds(120));
        assertThat(digests.sinceOf(
                        id, ClusterHealth.Level.OK, ClusterReach.ReachState.UNREACHABLE, first.plusSeconds(180)))
                .isEqualTo(first.plusSeconds(180));
    }

    @Test
    void healthSinceIsDroppedWithItsClusterAndNeverGrowsWithRemovedOnes() {
        build();
        Instant first = Instant.parse("2026-12-05T10:00:00Z");
        digests.sinceOf(id, ClusterHealth.Level.CRITICAL, ClusterReach.ReachState.REACHABLE, first);

        digests.retainOnly(List.of());

        assertThat(digests.sinceOf(
                        id, ClusterHealth.Level.CRITICAL, ClusterReach.ReachState.REACHABLE, first.plusSeconds(60)))
                .isEqualTo(first.plusSeconds(60));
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
