package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress.Course;
import io.github.sudoitir.rahdar.platform.scrape.LogProgress.Progress;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Move;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntToDoubleFunction;
import org.junit.jupiter.api.Test;

/** A group acknowledges in steps. Whether it keeps up shows over a time longer than its steps, and not before. */
class LogProgressTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private static final int PARTITIONS = 12;

    private final MetricSamples samples = mock(MetricSamples.class);
    private final ScrapeCadence cadence = mock(ScrapeCadence.class);
    private final LogProgress logs = new LogProgress(samples, cadence, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID node = UUID.randomUUID();
    private final List<Move> moves = new ArrayList<>();

    @Test
    void aGroupThatCommitsInStepsIsSteadyInEveryPhase() {
        for (int phase = 0; phase < 5; phase++) {
            int shift = phase;
            moves.clear();
            // 100 a second arrive, and at each fifth minute everything is acknowledged.
            each(33, 0, "backlog", minute -> 6000.0 * Math.floorMod(33 - minute + shift, 5) + 50);
            each(33, 0, "acknowledged", minute -> 30000.0 * Math.floorDiv(33 - minute + shift, 5));

            assertThat(progress().course()).as("phase %d", phase).isEqualTo(Course.STEADY);
        }
    }

    /** Looked at a little later in each cycle than the time before, what waits seems to grow from sample to sample. */
    @Test
    void aGroupThatCommitsAboutAsOftenAsItIsSampledIsSteady() {
        for (int drift = -2; drift <= 2; drift++) {
            int perSample = drift;
            moves.clear();
            // 1000 a second arrive, and what waits is what arrived since the last commit, at most a minute before.
            each(33, 0, "backlog", minute -> 1000.0 * Math.floorMod(10 + (33 - minute) * perSample, 60) + 50);
            each(33, 0, "acknowledged", minute -> 60_000.0 * (33 - minute));

            assertThat(progress().course())
                    .as("%d seconds later each time", drift)
                    .isEqualTo(Course.STEADY);
        }
    }

    @Test
    void aGroupThatAcknowledgesLessThanArrivesFallsBehindInEveryPhase() {
        for (int phase = 0; phase < 5; phase++) {
            int shift = phase;
            moves.clear();
            // 1000 a second arrive, and 800 a second are acknowledged, all five minutes at once.
            each(33, 0, "backlog", minute -> {
                int at = 33 - minute + shift;
                return 60_000.0 * at - 240_000.0 * Math.floorDiv(at, 5) + 10_000;
            });
            each(33, 0, "acknowledged", minute -> 240_000.0 * Math.floorDiv(33 - minute + shift, 5));

            assertThat(progress().course()).as("phase %d", phase).isEqualTo(Course.GROWS);
        }
    }

    @Test
    void aGroupThatAcknowledgesNothingHangs() {
        each(33, 0, "backlog", minute -> 9000 + 100 * (33 - minute));
        each(33, 0, "acknowledged", minute -> 500);

        assertThat(progress().course()).isEqualTo(Course.STUCK);
    }

    @Test
    void whatJustArrivedAfterAQuietTimeIsNoTrouble() {
        each(33, 3, "backlog", minute -> 0);
        each(2, 0, "backlog", minute -> 4000);
        each(33, 0, "acknowledged", minute -> 500);

        assertThat(progress().course()).isEqualTo(Course.STEADY);
    }

    @Test
    void aLoadThatIsWorkedOffIsNeverCalledGrowing() {
        // A million arrive in eight minutes, and 20,000 a minute are acknowledged all the time.
        for (int since = 1; since <= 55; since++) {
            int age = since;
            moves.clear();
            each(33, 0, "backlog", minute -> load(age - minute));
            each(33, 0, "acknowledged", minute -> 20_000.0 * Math.max(0, age - minute));

            assertThat(progress().course())
                    .as("%d minutes after it began", since)
                    .isNotIn(Course.GROWS, Course.STUCK);
        }
    }

    private static double load(int minute) {
        return minute <= 0 ? 0 : Math.max(0, 125_000.0 * Math.min(minute, 8) - 20_000.0 * minute);
    }

    @Test
    void theMarksOfTransactionsOnAnIdleTopicAreNoBacklog() {
        each(33, 0, "backlog", minute -> PARTITIONS);
        each(33, 0, "acknowledged", minute -> 500);

        assertThat(progress().course()).isEqualTo(Course.STEADY);
    }

    @Test
    void onePartitionThatHangsAmongManyMakesTheBacklogGrow() {
        // Nine partitions are read as they fill. The tenth is not, and adds 100 a second.
        each(33, 0, "backlog", minute -> 6000 * (33 - minute) + (minute % 2 == 0 ? 40 : 0) + 100);
        each(33, 0, "acknowledged", minute -> 54000 * (33 - minute));

        assertThat(progress().course()).isEqualTo(Course.GROWS);
    }

    @Test
    void aGroupThatCatchesUpInStepsSaysWhenItIsDone() {
        each(33, 0, "backlog", minute -> 2_000_000 - 90_000.0 * Math.floorDiv(33 - minute, 3));
        each(33, 0, "acknowledged", minute -> 90_000.0 * Math.floorDiv(33 - minute, 3));

        assertThat(progress().course()).isEqualTo(Course.SHRINKS);
        // About a million is left, at 30,000 a minute.
        assertThat(progress().left()).isBetween(Duration.ofMinutes(28), Duration.ofMinutes(42));
    }

    @Test
    void theTimeWithoutConsumersIsNotHeldAgainstThemWhenTheyAreBack() {
        each(33, 0, "backlog", minute -> 100_000 + 5_000 * (33 - minute));
        each(33, 0, "acknowledged", minute -> 500);
        each(33, 3, "consumer_count", minute -> 0);
        each(2, 0, "consumer_count", minute -> 2);
        assertThat(progress().course()).isEqualTo(Course.UNKNOWN);

        moves.clear();
        each(33, 2, "backlog", minute -> 100_000 + 5_000 * (33 - minute));
        each(1, 0, "backlog", minute -> 150_000 + 20_000 * minute);
        each(33, 2, "acknowledged", minute -> 500);
        each(1, 0, "acknowledged", minute -> 100_500);
        each(33, 3, "consumer_count", minute -> 0);
        each(2, 0, "consumer_count", minute -> 2);
        assertThat(progress().course()).isEqualTo(Course.SHRINKS);
    }

    @Test
    void whatIsAcknowledgedNeedNotBeKnownToSeeItGrow() {
        each(33, 0, "backlog", minute -> 6000 * (33 - minute) + 100);
        assertThat(progress().course()).isEqualTo(Course.GROWS);

        moves.clear();
        each(33, 0, "backlog", minute -> 9000);
        assertThat(progress().course()).isEqualTo(Course.UNKNOWN);
    }

    @Test
    void anotherNodeThatAnswersGoesOnWithTheSameHistory() {
        each(33, 6, "backlog", minute -> 9000);
        each(33, 6, "acknowledged", minute -> 500);
        UUID other = UUID.randomUUID();
        for (int minute = 5; minute >= 0; minute--) {
            moves.add(new Move("group", other, "openbroker.backlog", at(minute), 9000));
            moves.add(new Move("group", other, "openbroker.acknowledged", at(minute), 500));
        }

        assertThat(progress().course()).isEqualTo(Course.STUCK);
    }

    @Test
    void nothingIsSaidBeforeAWholeStepOrAfterTheReadingsEnded() {
        each(9, 0, "backlog", minute -> 9000);
        each(9, 0, "acknowledged", minute -> 500);
        assertThat(progress().course()).isEqualTo(Course.UNKNOWN);

        moves.clear();
        each(33, 8, "backlog", minute -> 9000);
        each(33, 8, "acknowledged", minute -> 500);
        assertThat(progress().course()).isEqualTo(Course.UNKNOWN);
    }

    private void each(int from, int to, String metric, IntToDoubleFunction value) {
        for (int minute = from; minute >= to; minute--) {
            moves.add(new Move("group", node, name(metric), at(minute), value.applyAsDouble(minute)));
        }
    }

    private static String name(String metric) {
        return "consumer_count".equals(metric) ? MetricKeys.CONSUMER_COUNT.name() : "openbroker." + metric;
    }

    private static Instant at(int minutesAgo) {
        return NOW.minus(Duration.ofMinutes(minutesAgo));
    }

    private Progress progress() {
        when(cadence.rateLookback()).thenReturn(Duration.ofMinutes(3));
        List<Move> inOrder =
                moves.stream().sorted(Comparator.comparing(Move::at)).toList();
        when(samples.moves(eq(CLUSTER), anyCollection(), anyCollection(), any(), any()))
                .thenReturn(inOrder);
        return logs.of(CLUSTER, Map.of("group", PARTITIONS)).get("group");
    }
}
