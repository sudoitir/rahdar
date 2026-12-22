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
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates.Reading;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.SubjectRate;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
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
                cadence,
                new ConsumerHealthProperties(0.01, 1, Duration.ofMinutes(10)),
                mock(ClusterAccessGuard.class),
                permissions);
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
        return new SubscriptionView(
                "kafka.group/" + name,
                "kafka.group",
                new KindName("Group", "Groups"),
                name,
                null,
                Map.of(),
                true,
                backlog,
                2,
                0,
                0,
                1,
                1,
                false,
                List.of(),
                List.of(),
                null,
                null);
    }

    private List<String> sortedBy(String sort) {
        return service.page(CLUSTER, ResourceQuery.of(null, 1, 50, sort)).data().stream()
                .map(ConsumerHealth::subscription)
                .toList();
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
    void itStandsBelowEveryKnownBacklogAndIsNotTheSameAsAnEmptyOne() {
        assertThat(sortedBy("-depth")).containsExactly("behind", "empty", "unknown");
        assertThat(sortedBy("depth")).containsExactly("unknown", "empty", "behind");
        assertThat(sortedBy(null)).hasSize(3);
    }

    @Test
    void anAlertRuleReadsItAsUnknownSoItNeitherFiresNorResolves() {
        Evaluation result = new HealthVerdictCondition(
                        service, JsonMapper.builder().build())
                .evaluate(
                        CLUSTER,
                        new AlertRuleSpec(
                                UUID.randomUUID(), true, HealthVerdictCondition.METRIC, "GTE", 3.0, null, null));

        assertThat(result.unknown()).containsKey("subscription:unknown");
        assertThat(result.universe()).contains("subscription:empty").doesNotContain("subscription:unknown");
        assertThat(result.active()).isEmpty();
    }
}
