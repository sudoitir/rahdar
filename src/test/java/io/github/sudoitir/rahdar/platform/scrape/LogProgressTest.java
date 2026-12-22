package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.platform.scrape.LogProgress.Progress;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Move;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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
    void aGroupThatCommitsEveryFiveMinutesNeitherHangsNorFallsBehind() {
        // 100 a second arrive, and at each fifth minute everything is acknowledged.
        for (int phase = 0; phase < 5; phase++) {
            int shift = phase;
            moves.clear();
            each(20, 0, "backlog", minute -> 6000.0 * Math.floorMod(20 - minute + shift, 5));
            each(20, 0, "acknowledged", minute -> 30000.0 * Math.floorDiv(20 - minute + shift, 5));

            Progress progress = progress();

            assertThat(progress.stuck(PARTITIONS)).isFalse();
            assertThat(progress.grows()).isFalse();
            assertThat(progress.shrinks()).isFalse();
        }
    }

    @Test
    void aGroupThatAcknowledgesNothingHangs() {
        each(20, 0, "backlog", minute -> 9000 + 100 * (20 - minute));
        each(20, 0, "acknowledged", minute -> 500);

        assertThat(progress().stuck(PARTITIONS)).isTrue();
    }

    @Test
    void whatArrivedAfterAQuietTimeHasNotWaitedYet() {
        each(20, 3, "backlog", minute -> 0);
        each(2, 0, "backlog", minute -> 4000);
        each(20, 0, "acknowledged", minute -> 500);

        assertThat(progress().stuck(PARTITIONS)).isFalse();
    }

    @Test
    void theMarksOfTransactionsOnAnIdleTopicAreNoBacklog() {
        each(20, 0, "backlog", minute -> PARTITIONS);
        each(20, 0, "acknowledged", minute -> 500);

        assertThat(progress().stuck(PARTITIONS)).isFalse();
    }

    @Test
    void onePartitionThatHangsAmongManyMakesTheBacklogGrow() {
        // Nine partitions are read as they fill. The tenth is not, and adds 100 a second.
        each(20, 0, "backlog", minute -> 6000 * (20 - minute) + (minute % 2 == 0 ? 40 : 0));
        each(20, 0, "acknowledged", minute -> 54000 * (20 - minute));

        assertThat(progress().stuck(PARTITIONS)).isFalse();
        assertThat(progress().grows()).isTrue();
    }

    @Test
    void aGroupThatCatchesUpInStepsShrinksAndDoesNotHang() {
        each(20, 0, "backlog", minute -> 2_000_000 - 90_000.0 * Math.floorDiv(20 - minute, 3));
        each(20, 0, "acknowledged", minute -> 90_000.0 * Math.floorDiv(20 - minute, 3));

        assertThat(progress().stuck(PARTITIONS)).isFalse();
        assertThat(progress().shrinks()).isTrue();
    }

    @Test
    void anotherNodeThatAnswersGoesOnWithTheSameHistory() {
        each(20, 6, "backlog", minute -> 9000);
        each(20, 6, "acknowledged", minute -> 500);
        UUID other = UUID.randomUUID();
        for (int minute = 5; minute >= 0; minute--) {
            moves.add(new Move("group", other, "openbroker.backlog", at(minute), 9000));
            moves.add(new Move("group", other, "openbroker.acknowledged", at(minute), 500));
        }

        assertThat(progress().stuck(PARTITIONS)).isTrue();
    }

    @Test
    void nothingIsSaidBeforeAWholeStepOrAfterTheReadingsEnded() {
        each(9, 0, "backlog", minute -> 9000);
        each(9, 0, "acknowledged", minute -> 500);
        assertThat(progress()).isNull();

        moves.clear();
        each(20, 8, "backlog", minute -> 9000);
        each(20, 8, "acknowledged", minute -> 500);
        assertThat(progress()).isNull();

        moves.clear();
        each(20, 0, "backlog", minute -> 9000);
        assertThat(progress()).isNull();
    }

    private void each(int from, int to, String metric, IntToDoubleFunction value) {
        for (int minute = from; minute >= to; minute--) {
            moves.add(new Move(
                    "group", node, "openbroker." + metric, at(minute), value.applyAsDouble(minute)));
        }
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
        return logs.of(CLUSTER, List.of("group")).get("group");
    }
}
