package io.github.sudoitir.rahdar.feature.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates.Reading;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.SubjectRate;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting.Waiting;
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
 * only the time its messages have waited tells the two apart.
 */
class ConsumerHealthOfLogsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();

    private final CrossNodeAggregator subscriptions = mock(CrossNodeAggregator.class);
    private final CurrentRates rates = mock(CurrentRates.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final OldestWaiting waits = mock(OldestWaiting.class);
    private final MetricSamples samples = mock(MetricSamples.class);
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
                waits,
                cadence,
                new ConsumerHealthProperties(0.01, 1, Duration.ofMinutes(10)),
                mock(ClusterAccessGuard.class),
                mock(PermissionResolver.class),
                kinds,
                mock(UnattendedQueues.class));
    }

    private ConsumerHealth judged(long lag, double in, Double acknowledged, Duration waited, int partitions) {
        when(subscriptions.rollUp(CLUSTER)).thenReturn(List.of(group(lag)));
        when(rates.read(eq(CLUSTER), eq(MetricKeys.ENQUEUED.name()))).thenReturn(Map.of("group", rate(in)));
        when(rates.read(eq(CLUSTER), eq(MetricKeys.ACKNOWLEDGED.name())))
                .thenReturn(acknowledged == null ? Map.of() : Map.of("group", rate(acknowledged)));
        when(waits.of(CLUSTER))
                .thenReturn(Map.of(
                        "group",
                        new OldestWaiting.Reading(
                                "topic",
                                waited == null
                                        ? null
                                        : new Waiting(Instant.now().minus(waited), false),
                                waited != null,
                                partitions)));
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
                null);
    }

    @Test
    void aGroupThatCommitsEveryFiveMinutesIsHealthyBetweenTwoCommits() {
        assertThat(judged(4_000, 20, 0.0, Duration.ofMinutes(4), 12).verdict()).isEqualTo(Verdict.HEALTHY);
    }

    @Test
    void aBusyGroupThatIsSecondsBehindIsHealthyWhicheverWayItsLagGoes() {
        assertThat(judged(500, 101, 100.0, Duration.ofSeconds(5), 12).verdict()).isEqualTo(Verdict.HEALTHY);
        assertThat(judged(500, 100, 101.0, Duration.ofSeconds(5), 12).verdict()).isEqualTo(Verdict.HEALTHY);
    }

    @Test
    void aGroupThatHasAcknowledgedNothingForLongHangs() {
        ConsumerHealth health = judged(9_000, 10, 0.0, Duration.ofMinutes(15), 12);

        assertThat(health.verdict()).isEqualTo(Verdict.STARVED);
        assertThat(health.cause()).contains("cannot process").doesNotContain("selector");
    }

    @Test
    void aGroupThatIsLongBehindAndLosesGroundFallsBehind() {
        assertThat(judged(90_000, 100, 40.0, Duration.ofMinutes(15), 12).verdict())
                .isEqualTo(Verdict.FALLING_BEHIND);
    }

    @Test
    void theMarkOfATransactionOnAnIdleTopicIsNotABacklog() {
        assertThat(judged(12, 0, 0.0, Duration.ofHours(20), 12).verdict()).isEqualTo(Verdict.HEALTHY);
        assertThat(judged(13, 0, 0.0, Duration.ofHours(20), 12).verdict()).isEqualTo(Verdict.STARVED);
    }

    @Test
    void whatIsNotKnownIsNotCalledHealthy() {
        ConsumerHealth soon = judged(500, 10, 10.0, null, 12);
        assertThat(soon.verdict()).isEqualTo(Verdict.INSUFFICIENT_DATA);
        assertThat(soon.measurable()).isTrue();

        ConsumerHealth never = judged(500, 10, null, Duration.ofMinutes(1), 12);
        assertThat(never.verdict()).isEqualTo(Verdict.INSUFFICIENT_DATA);
        assertThat(never.measurable()).isFalse();
        assertThat(never.cause()).contains("is not counted");
    }
}
