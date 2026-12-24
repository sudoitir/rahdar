package io.github.sudoitir.rahdar.feature.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.feature.events.BrokerEventService;
import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates.Reading;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress.Course;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress.Progress;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.SubjectRate;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots.Counted;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Groups that read a log. They acknowledge in steps, so between two of them a healthy group looks like one that hangs, and
 * only a longer time tells the two apart.
 */
class ConsumerHealthOfLogsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();
    private static final Counted TWELVE = new Counted(12, true);

    private final CrossNodeAggregator subscriptions = mock(CrossNodeAggregator.class);
    private final CurrentRates rates = mock(CurrentRates.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final MetricSamples samples = mock(MetricSamples.class);
    private final LogProgress logs = mock(LogProgress.class);
    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private ConsumerHealthService service;

    @BeforeEach
    void aClusterOfLogs() {
        when(kinds.sharesLogs(CLUSTER)).thenReturn(true);
        when(kinds.reports(CLUSTER, MetricKeys.ENQUEUED.name())).thenReturn(true);
        when(kinds.reports(CLUSTER, MetricKeys.ACKNOWLEDGED.name())).thenReturn(true);
        when(samples.depthSlopeBySubject(any(), any(), any(), any())).thenReturn(Map.of("group", 5.0));
        BrokerEventService events = mock(BrokerEventService.class);
        when(events.recentOfType(any(), any(), any(), any(), anyInt())).thenReturn(List.of());
        ScrapeCadence cadence = mock(ScrapeCadence.class);
        when(cadence.slopeWindow()).thenReturn(Duration.ofMinutes(5));
        service = new ConsumerHealthService(
                subscriptions,
                samples,
                events,
                rates,
                mock(OldestWaiting.class),
                logs,
                snapshots,
                mock(SystemExtensions.class),
                cadence,
                new ConsumerHealthProperties(0.01, 1, Duration.ofMinutes(10)),
                mock(ClusterAccessGuard.class),
                mock(PermissionResolver.class),
                kinds,
                mock(UnattendedQueues.class));
    }

    private ConsumerHealth judged(long lag, Counted counted, Progress progress) {
        when(subscriptions.rollUp(CLUSTER)).thenReturn(List.of(group(lag)));
        when(rates.read(eq(CLUSTER), any())).thenReturn(Map.of("group", rate(10)));
        when(snapshots.counted(CLUSTER, MetricKeys.ACKNOWLEDGED.name())).thenReturn(Map.of("group", counted));
        when(logs.of(eq(CLUSTER), any())).thenReturn(progress == null ? Map.of() : Map.of("group", progress));
        return service.evaluate(CLUSTER).getFirst();
    }

    private static Reading rate(double perSecond) {
        return new Reading(
                Map.of(NODE, new SubjectRate(perSecond, Instant.now(), Duration.ofSeconds(60))), Set.of(), Set.of());
    }

    private static SubscriptionView group(long lag) {
        return new SubscriptionView(
                "kafka.group/group",
                "kafka.group",
                new KindName("Group", "Groups"),
                "group",
                null,
                Map.of(),
                true,
                Backlog.exact(lag),
                2,
                0,
                0,
                1,
                1,
                false,
                false,
                List.of(),
                List.of(),
                null,
                null,
                null);
    }

    @Test
    void aGroupBetweenTwoCommitsIsHealthy() {
        assertThat(judged(4_000, TWELVE, course(Course.STEADY, 0, 4_000)).verdict())
                .isEqualTo(Verdict.HEALTHY);
    }

    @Test
    void aGroupThatAcknowledgesNothingHangs() {
        ConsumerHealth health = judged(9_000, TWELVE, course(Course.STUCK, 8_000, 9_000));

        assertThat(health.verdict()).isEqualTo(Verdict.STARVED);
        assertThat(health.cause()).contains("10 minutes").doesNotContain("selector");
    }

    @Test
    void aBacklogThatGrowsFromStepToStepIsFallingBehind() {
        ConsumerHealth health = judged(90_000, TWELVE, course(Course.GROWS, 30_000, 90_000));

        assertThat(health.verdict()).isEqualTo(Verdict.FALLING_BEHIND);
        assertThat(health.cause()).contains("30,000, and 90,000 10 minutes later");
    }

    @Test
    void aGroupThatCatchesUpSaysWhenItIsDone() {
        ConsumerHealth health = judged(30_000, TWELVE, course(Course.SHRINKS, 90_000, 30_000));

        assertThat(health.verdict()).isEqualTo(Verdict.DRAINING);
        assertThat(health.drainEta()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void theTimeUntilItIsDoneKeepsItsMinutes() {
        assertThat(judged(65_400, TWELVE, course(Course.SHRINKS, 71_400, 65_400))
                        .cause())
                .contains("clears in about 1h 49m");
    }

    @Test
    void theMarkOfATransactionOnEachPartitionIsNotABacklog() {
        assertThat(judged(12, TWELVE, null).verdict()).isEqualTo(Verdict.HEALTHY);
        verify(logs).of(CLUSTER, Map.of());
    }

    @Test
    void whatIsNotKnownIsNotCalledHealthy() {
        ConsumerHealth soon = judged(500, TWELVE, null);
        assertThat(soon.verdict()).isEqualTo(Verdict.INSUFFICIENT_DATA);
        assertThat(soon.measurable()).isTrue();

        ConsumerHealth never = judged(500, new Counted(12, false), null);
        assertThat(never.verdict()).isEqualTo(Verdict.INSUFFICIENT_DATA);
        assertThat(never.measurable()).isFalse();
        assertThat(never.cause()).contains("is not counted");
    }

    /** What it did commit is read to the end, and on another partition it never committed anything. */
    @Test
    void aGroupThatIsNotCountedEverywhereIsNotCalledHealthy() {
        ConsumerHealth health = judged(0, new Counted(12, false), null);

        assertThat(health.verdict()).isEqualTo(Verdict.INSUFFICIENT_DATA);
        assertThat(health.cause()).contains("committed no offset");
    }

    private static Progress course(Course course, double then, double now) {
        return new Progress(course, then, now, Duration.ofMinutes(10));
    }
}
