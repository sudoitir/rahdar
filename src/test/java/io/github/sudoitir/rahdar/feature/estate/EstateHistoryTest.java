package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.estate.EstateHistory.Read;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionDrops;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.MetricHistoryStore;
import io.github.sudoitir.rahdar.platform.scrape.MetricSampleStore;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.ClusterBucket;
import io.github.sudoitir.rahdar.platform.scrape.SeriesHistory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** One history read per range and bucket, for every viewer, built with no caller and bounded in time. */
class EstateHistoryTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:30Z");

    /** A clock the test moves. */
    private static final class Moving extends Clock {
        private Instant now = NOW;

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
    private final MetricSamples samples = mock(MetricSamples.class);
    private final LifecycleRegistry lifecycle = mock(LifecycleRegistry.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final Moving clock = new Moving();
    private final EstateHistory history = new EstateHistory(
            directory,
            new SeriesHistory(
                    samples,
                    new StaticListableBeanFactory(Map.of("lifecycle", lifecycle))
                            .getBeanProvider(LifecycleRegistry.class),
                    mock(PartitionDrops.class),
                    new NamedParameterJdbcTemplate(mock(JdbcTemplate.class)),
                    clock),
            clock);

    EstateHistoryTest() {
        RegisteredCluster registered = mock(RegisteredCluster.class);
        when(registered.getId()).thenReturn(cluster);
        when(directory.clusters()).thenReturn(List.of(registered));
        when(lifecycle.retention(MetricSampleStore.ID)).thenReturn(Optional.of(Duration.ofDays(30)));
    }

    private void rates() {
        when(samples.rateSeriesByCluster(any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(new ClusterBucket(
                        cluster, EstateHistory.ENQUEUED, Instant.parse("2026-12-05T09:59:00Z"), 4.0)));
        when(samples.gaugeTotalByCluster(any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(new ClusterBucket(
                        cluster, EstateHistory.BACKLOG, Instant.parse("2026-12-05T09:59:00Z"), 70.0)));
    }

    @Test
    void theWindowEndsAtTheNewestCompleteBucketAndHoldsEveryClustersBuckets() {
        rates();

        Read read = history.of(EstateRange.ONE_HOUR);

        assertThat(read.to()).isEqualTo(Instant.parse("2026-12-05T10:00:00Z"));
        assertThat(read.from()).isEqualTo(Instant.parse("2026-12-05T09:00:00Z"));
        assertThat(read.readFrom()).isEqualTo(Instant.parse("2026-12-05T08:00:00Z"));
        assertThat(read.step()).isEqualTo(Duration.ofSeconds(60));
        assertThat(read.adjusted()).isFalse();
        assertThat(read.samples().get(cluster).get(EstateHistory.ENQUEUED).values())
                .containsExactly(4.0);
        assertThat(read.samples().get(cluster).get(EstateHistory.BACKLOG).values())
                .containsExactly(70.0);
    }

    @Test
    void oneReadServesEveryCallerInTheSameBucketAndTheNextBucketReadsAgain() {
        rates();

        Read first = history.of(EstateRange.ONE_HOUR);
        Read second = history.of(EstateRange.ONE_HOUR);
        clock.now = NOW.plusSeconds(60);
        Read next = history.of(EstateRange.ONE_HOUR);

        assertThat(second).isSameAs(first);
        assertThat(next).isNotSameAs(first);
        verify(samples, times(2)).rateSeriesByCluster(any(), any(), any(), any(), any(), any());
    }

    @Test
    void eachRangeHasItsOwnRead() {
        rates();

        history.of(EstateRange.ONE_HOUR);
        history.of(EstateRange.SIX_HOURS);

        verify(samples, times(2)).rateSeriesByCluster(any(), any(), any(), any(), any(), any());
    }

    @Test
    void concurrentCallersWaitForOneBuild() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(samples.rateSeriesByCluster(any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    release.await();
                    return List.of();
                });
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<Read>> reads = IntStream.range(0, 6)
                    .mapToObj(i -> pool.submit(() -> history.of(EstateRange.ONE_HOUR)))
                    .toList();
            release.countDown();
            for (Future<Read> r : reads) {
                assertThat(r.get()).isSameAs(reads.getFirst().get());
            }
        } finally {
            pool.shutdownNow();
        }

        verify(samples, times(1)).rateSeriesByCluster(any(), any(), any(), any(), any(), any());
    }

    @Test
    void itIsBuiltWithNoCallerAndEveryStatementIsBounded() {
        AtomicReference<Authentication> seen = new AtomicReference<>();
        when(samples.rateSeriesByCluster(any(), any(), any(), any(), any(), eq(EstateHistory.TIMEOUT)))
                .thenAnswer(inv -> {
                    seen.set(SecurityContextHolder.getContext().getAuthentication());
                    return List.of();
                });
        Authentication caller = new TestingAuthenticationToken("alice", "x");
        SecurityContextHolder.getContext().setAuthentication(caller);
        try {
            history.of(EstateRange.ONE_HOUR);

            assertThat(seen.get()).isNull();
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(caller);
        } finally {
            SecurityContextHolder.clearContext();
        }
        verify(samples)
                .gaugeTotalByCluster(any(), eq(EstateHistory.BACKLOG), any(), any(), any(), eq(EstateHistory.TIMEOUT));
    }

    @Test
    void aFailureFailsHistoryAloneAndIsHeldForAMinute() {
        when(samples.rateSeriesByCluster(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("canceling statement due to statement timeout"));

        Read failed = history.of(EstateRange.ONE_HOUR);
        Read again = history.of(EstateRange.ONE_HOUR);
        clock.now = NOW.plusSeconds(60);
        history.of(EstateRange.ONE_HOUR);

        assertThat(failed.readable()).isFalse();
        assertThat(failed.failure()).isNotBlank();
        assertThat(failed.samples()).isEmpty();
        assertThat(again).isSameAs(failed);
        verify(samples, times(2)).rateSeriesByCluster(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aFailureOfALongRangeIsNotHeldUntilItsNextBucket() {
        when(samples.rateSeriesByCluster(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("canceling statement due to statement timeout"))
                .thenReturn(List.of());

        Read failed = history.of(EstateRange.THIRTEEN_MONTHS);
        clock.now = NOW.plusSeconds(90);
        Read again = history.of(EstateRange.THIRTEEN_MONTHS);

        assertThat(failed.readable()).isFalse();
        assertThat(again.readable()).isTrue();
        assertThat(again.to()).isEqualTo(failed.to());
    }

    @Test
    void aWindowRetentionCutsIsAdjustedAndSaysWhy() {
        rates();
        when(lifecycle.retention(MetricSampleStore.ID)).thenReturn(Optional.of(Duration.ofDays(5)));
        when(lifecycle.retention(MetricHistoryStore.ID)).thenReturn(Optional.of(Duration.ofDays(5)));

        Read read = history.of(EstateRange.SEVEN_DAYS);

        assertThat(read.adjusted()).isTrue();
        assertThat(read.adjustedReason()).contains("5 days");
        assertThat(read.from()).isAfter(read.to().minus(Duration.ofDays(7)));
    }

    @Test
    void aWindowLongerThanTheSamplesIsReadFromTheHourlyValues() {
        rates();
        when(lifecycle.retention(MetricSampleStore.ID)).thenReturn(Optional.of(Duration.ofDays(7)));
        when(lifecycle.retention(MetricHistoryStore.ID)).thenReturn(Optional.of(Duration.ofDays(400)));

        Read month = history.of(EstateRange.THIRTY_DAYS);
        Read year = history.of(EstateRange.THIRTEEN_MONTHS);

        assertThat(month.adjusted()).isFalse();
        assertThat(month.step()).isEqualTo(Duration.ofHours(3));
        assertThat(month.readFrom()).isEqualTo(month.to().minus(Duration.ofDays(60)));
        assertThat(year.adjusted()).isFalse();
        assertThat(year.step()).isEqualTo(Duration.ofDays(1));
        assertThat(year.from()).isEqualTo(year.to().minus(Duration.ofDays(396)));
    }

    @Test
    void aPreviousWindowOnlyRetentionCutsLeavesTheCurrentWindowAsAsked() {
        rates();
        when(lifecycle.retention(MetricSampleStore.ID)).thenReturn(Optional.of(Duration.ofMinutes(90)));

        Read read = history.of(EstateRange.ONE_HOUR);

        assertThat(read.adjusted()).isFalse();
        assertThat(read.from()).isEqualTo(read.to().minus(Duration.ofHours(1)));
        assertThat(read.readFrom()).isAfter(read.from().minus(Duration.ofHours(1)));
    }
}
