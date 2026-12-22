package io.github.sudoitir.rahdar.feature.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.alerting.AlertCondition.Evaluation;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSpec;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting.Reading;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting.Waiting;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A rule on how long the oldest message has waited. */
class OldestWaitingConditionTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-22T14:00:00Z");

    private final OldestWaiting waits = mock(OldestWaiting.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final AlertRuleSpec rule = mock(AlertRuleSpec.class);
    private final OldestWaitingCondition condition =
            new OldestWaitingCondition(waits, kinds, JsonMapper.builder().build(), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void moreThanTenMinutes() {
        when(kinds.reports(any(), anyString())).thenReturn(true);
        when(rule.thresholdRule()).thenReturn(true);
        when(rule.metric()).thenReturn(OldestWaitingCondition.METRIC);
        when(rule.comparator()).thenReturn("GT");
        when(rule.threshold()).thenReturn(600.0);
    }

    private static Reading waited(int seconds, boolean atLeast, boolean whole) {
        return new Reading("address", new Waiting(NOW.minusSeconds(seconds), atLeast), whole, 1);
    }

    private static Reading nothing(boolean whole) {
        return new Reading("address", null, whole, 1);
    }

    @Test
    void firesOnTheTimeWaited() {
        when(waits.of(CLUSTER))
                .thenReturn(Map.of(
                        "slow", waited(900, false, true), "busy", waited(2, false, true), "empty", nothing(true)));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule);

        assertThat(evaluation.active()).containsOnlyKeys("subscription:slow").containsEntry("subscription:slow", 900.0);
        assertThat(evaluation.universe())
                .containsExactlyInAnyOrder("subscription:slow", "subscription:busy", "subscription:empty");
        assertThat(evaluation.unknown()).isEmpty();
    }

    @Test
    void aLowerBoundThatIsLongEnoughFiresAndAShorterOneSaysNothing() {
        when(waits.of(CLUSTER)).thenReturn(Map.of("long", waited(900, true, true), "restarted", waited(5, true, true)));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule);

        assertThat(evaluation.active()).containsOnlyKeys("subscription:long");
        // An alert on it stays open: that its counter began again does not mean that anything was read.
        assertThat(evaluation.unknown()).containsOnlyKeys("subscription:restarted");
    }

    @Test
    void aLowerBoundNeverShowsThatAWaitIsShort() {
        when(rule.comparator()).thenReturn("LT");
        when(waits.of(CLUSTER)).thenReturn(Map.of("restarted", waited(5, true, true)));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule);

        assertThat(evaluation.active()).isEmpty();
        assertThat(evaluation.unknown()).containsOnlyKeys("subscription:restarted");
    }

    @Test
    void anAlertOnSeveralPartitionsEndsWhenTheirSumSaysSo() {
        Waiting recent = new Waiting(NOW.minusSeconds(3), false);
        Waiting old = new Waiting(NOW.minusSeconds(900), false);
        when(waits.of(CLUSTER))
                .thenReturn(Map.of(
                        "g/caught-up",
                        new Reading("t", recent, true, 12),
                        "g/behind",
                        new Reading("t", old, true, 12)));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule);

        assertThat(evaluation.active()).containsOnlyKeys("subscription:g/behind");
        assertThat(evaluation.universe()).contains("subscription:g/caught-up");
        assertThat(evaluation.unknown()).isEmpty();
    }

    @Test
    void aSilentNodeDoesNotStopTheOthersFromBeingJudged() {
        when(waits.of(CLUSTER))
                .thenReturn(Map.of(
                        "slow-elsewhere", waited(900, false, false),
                        "short-elsewhere", waited(5, false, false),
                        "all-silent", nothing(false)));

        Evaluation evaluation = condition.evaluate(CLUSTER, rule);

        assertThat(evaluation.active()).containsOnlyKeys("subscription:slow-elsewhere");
        assertThat(evaluation.unknown()).containsOnlyKeys("subscription:short-elsewhere", "subscription:all-silent");
    }

    @Test
    void saysNothingWhereArrivalsAreNotCounted() {
        when(kinds.reports(any(), anyString())).thenReturn(false);

        assertThat(condition.evaluate(CLUSTER, rule)).isEqualTo(Evaluation.EMPTY);
    }
}
