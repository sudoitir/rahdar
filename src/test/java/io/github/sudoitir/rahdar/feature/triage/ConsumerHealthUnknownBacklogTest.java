package io.github.sudoitir.rahdar.feature.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.feature.alerting.AlertCondition.Evaluation;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSpec;
import io.github.sudoitir.rahdar.feature.events.BrokerEventService;
import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog.Accuracy;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates.Reading;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress;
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
import tools.jackson.databind.json.JsonMapper;

/** A backlog the system did not give is unknown everywhere it is read: never 0, never at the top, never resolved. */
class ConsumerHealthUnknownBacklogTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();

    private final CrossNodeAggregator subscriptions = mock(CrossNodeAggregator.class);
    private final CurrentRates rates = mock(CurrentRates.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private ConsumerHealthService service;

    @BeforeEach
    void setUp() {
        MetricSamples samples = mock(MetricSamples.class);
        when(samples.depthSlopeBySubject(any(), any(), any(), any())).thenReturn(Map.of());
        BrokerEventService events = mock(BrokerEventService.class);
        when(events.recentOfType(any(), any(), any(), any(), anyInt())).thenReturn(List.of());
        ScrapeCadence cadence = mock(ScrapeCadence.class);
        when(cadence.slopeWindow()).thenReturn(Duration.ofMinutes(5));
        PermissionResolver permissions = mock(PermissionResolver.class);
        ResourceFilter everything = mock(ResourceFilter.class);
        when(everything.readable(anyString())).thenReturn(true);
        when(permissions.filter(eq(CLUSTER), eq(ResourceType.SUBSCRIPTION))).thenReturn(everything);
        service = new ConsumerHealthService(
                subscriptions,
                samples,
                events,
                rates,
                mock(OldestWaiting.class),
                mock(LogProgress.class),
                snapshots,
                mock(SystemExtensions.class),
                cadence,
                new ConsumerHealthProperties(0.01, 1, Duration.ofMinutes(10)),
                mock(ClusterAccessGuard.class),
                permissions,
                kinds,
                mock(UnattendedQueues.class));
        // Rates that would read as keeping up if the missing backlog were taken for an empty one.
        when(rates.read(CLUSTER, MetricKeys.ENQUEUED.name())).thenReturn(steady());
        when(rates.read(CLUSTER, MetricKeys.ACKNOWLEDGED.name())).thenReturn(steady());
        when(subscriptions.rollUp(CLUSTER))
                .thenReturn(List.of(
                        view("empty", Backlog.exact(0)),
                        view("unknown", new Backlog(null, Accuracy.UNAVAILABLE, "no committed offsets", false)),
                        view("behind", Backlog.exact(7))));
    }

    private static Map<String, Reading> steady() {
        Reading reading = new Reading(
                Map.of(NODE, new SubjectRate(1.0, Instant.now(), Duration.ofSeconds(30))), Set.of(), Set.of());
        return Map.of("empty", reading, "unknown", reading, "behind", reading);
    }

    private static SubscriptionView view(String name, Backlog backlog) {
        return view(name, backlog, 2, false);
    }

    private static SubscriptionView view(String name, Backlog backlog, long consumers, boolean paused) {
        return new SubscriptionView(
                "kafka.group/" + name,
                "kafka.group",
                new KindName("Group", "Groups"),
                name,
                null,
                Map.of(),
                true,
                backlog,
                consumers,
                0,
                0,
                1,
                1,
                false,
                paused,
                List.of(),
                List.of(),
                null,
                null,
                null);
    }

    private List<String> sortedBy(String sort) {
        return service.page(CLUSTER, ResourceQuery.of(null, 1, 50, sort)).data().stream()
                .map(ConsumerHealth::subscription)
                .toList();
    }

    @Test
    void theListSaysWhyItMayBeShortInEveryOrder() {
        ListGap hidden = ListGap.missing("1 virtual host is hidden from this account: orders");
        when(subscriptions.gaps(CLUSTER)).thenReturn(List.of(hidden));

        for (String sort : new String[] {null, "-depth"}) {
            assertThat(service.page(CLUSTER, ResourceQuery.of(null, 1, 50, sort))
                            .gaps())
                    .containsExactly(hidden);
        }
    }

    @Test
    void theDepthIsNullAndTheVerdictSaysWhy() {
        ConsumerHealth health = service.evaluate(CLUSTER).get(1);

        assertThat(health.depth()).isNull();
        assertThat(health.verdict()).isEqualTo(Verdict.INSUFFICIENT_DATA);
        assertThat(health.cause()).contains("no committed offsets");
        assertThat(service.evaluate(CLUSTER).getFirst().depth()).isZero();
    }

    @Test
    void aSystemThatReportsNoRatesIsNotPromisedOneByTheNextSweep() {
        when(kinds.reports(CLUSTER, MetricKeys.ENQUEUED.name())).thenReturn(true);
        Reading once = new Reading(Map.of(), Set.of(NODE), Set.of());
        when(rates.read(any(), anyString())).thenReturn(Map.of("behind", once));
        assertThat(service.evaluate(CLUSTER).getLast().cause()).contains("one more sweep");

        when(rates.read(any(), anyString())).thenReturn(Map.of());
        when(kinds.reports(CLUSTER, MetricKeys.ENQUEUED.name())).thenReturn(false);
        ConsumerHealth health = service.evaluate(CLUSTER).getLast();
        assertThat(health.verdict()).isEqualTo(Verdict.INSUFFICIENT_DATA);
        assertThat(health.cause()).contains("is not counted").doesNotContain("sweep");
    }

    @Test
    void itStandsBelowEveryKnownBacklogAndIsNotTheSameAsAnEmptyOne() {
        assertThat(sortedBy("-depth")).containsExactly("behind", "empty", "unknown");
        assertThat(sortedBy("depth")).containsExactly("unknown", "empty", "behind");
        assertThat(sortedBy(null)).hasSize(3);
    }

    @Test
    void anAlertRuleReadsItAsUnknownSoItNeitherFiresNorResolves() {
        Evaluation result = evaluated(true);

        assertThat(result.unknown()).containsKey("subscription:unknown");
        assertThat(result.universe()).contains("subscription:empty").doesNotContain("subscription:unknown");
        assertThat(result.active()).isEmpty();
    }

    /** A system that reports no rates, such as Kafka or RabbitMQ, with what the listing alone knows. */
    private void withoutRates(SubscriptionView... rows) {
        when(rates.read(eq(CLUSTER), anyString())).thenReturn(Map.of());
        when(subscriptions.rollUp(CLUSTER)).thenReturn(List.of(rows));
    }

    private Evaluation evaluated(boolean rated) {
        ClusterKinds kinds = mock(ClusterKinds.class);
        when(kinds.reports(eq(CLUSTER), anyString())).thenReturn(rated);
        return new HealthVerdictCondition(service, kinds, JsonMapper.builder().build())
                .evaluate(
                        CLUSTER,
                        new AlertRuleSpec(
                                UUID.randomUUID(), true, HealthVerdictCondition.METRIC, "GTE", 3.0, null, null));
    }

    @Test
    void messagesThatWaitWithNoConsumersAreTroubleWithoutAnyRate() {
        withoutRates(
                view("deserted", Backlog.exact(5_600), 0, false),
                view("caught-up", Backlog.exact(0), 0, false),
                view("closed", Backlog.exact(9), 0, true),
                view("read", Backlog.exact(9), 1, false),
                view("unknown", new Backlog(null, Accuracy.UNAVAILABLE, "not given", false), 0, false));

        assertThat(service.evaluate(CLUSTER))
                .extracting(ConsumerHealth::verdict)
                .containsExactly(
                        Verdict.NO_CONSUMERS,
                        Verdict.INSUFFICIENT_DATA,
                        Verdict.PAUSED,
                        Verdict.INSUFFICIENT_DATA,
                        Verdict.INSUFFICIENT_DATA);
        assertThat(evaluated(false).active()).containsOnlyKeys("subscription:deserted");
    }

    @Test
    void anAlertOnThemEndsWhenConsumersReturnToASystemWithoutRates() {
        withoutRates(
                view("orders", Backlog.exact(40), 1, false),
                view("unknown", new Backlog(null, Accuracy.UNAVAILABLE, "not given", false), 0, false));

        assertThat(evaluated(false).universe()).containsExactly("subscription:orders");
        assertThat(evaluated(false).unknown()).containsOnlyKeys("subscription:unknown");
        // The system counts, and never this one: no later reading would end the alert either.
        when(kinds.reports(eq(CLUSTER), anyString())).thenReturn(true);
        when(snapshots.counted(CLUSTER, MetricKeys.ACKNOWLEDGED.name()))
                .thenReturn(Map.of("orders", new Counted(1, false)));
        assertThat(evaluated(true).universe()).containsExactly("subscription:orders");

        // Where a rate is only missing for now, a stall may still be happening.
        when(snapshots.counted(CLUSTER, MetricKeys.ACKNOWLEDGED.name())).thenReturn(Map.of());
        assertThat(evaluated(true).universe()).isEmpty();
    }
}
