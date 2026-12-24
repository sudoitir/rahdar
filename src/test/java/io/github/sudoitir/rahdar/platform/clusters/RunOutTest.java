package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.RunOut.Left;
import io.github.sudoitir.rahdar.platform.clusters.RunOut.Outlook;
import io.github.sudoitir.rahdar.platform.clusters.RunOut.Verdict;
import java.time.LocalDate;
import java.util.List;
import java.util.function.IntToDoubleFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** A date is given only when the days before it bear it out. */
class RunOutTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    /** The last {@code days} days, today last; {@code left} is given the day's number from 0. */
    private static List<Left> days(int days, IntToDoubleFunction left) {
        return IntStream.range(0, days)
                .mapToObj(i -> new Left(TODAY.minusDays(days - 1L - i), left.applyAsDouble(i)))
                .toList();
    }

    private static Verdict verdict(List<Left> days) {
        return RunOut.of(days, TODAY).verdict();
    }

    @Test
    void steadyGrowthHasADate() {
        assertThat(RunOut.of(days(14, i -> 230 - 10 * i), TODAY))
                .isEqualTo(new Outlook(Verdict.RUNS_OUT, TODAY.plusDays(10)));
    }

    @Test
    void oneOddDayDoesNotMoveTheDate() {
        assertThat(RunOut.of(days(14, i -> i == 6 ? 20 : 230 - 10 * i), TODAY).on())
                .isEqualTo(TODAY.plusDays(10));
    }

    @Test
    void aDaysReadingsMayVaryALittle() {
        LocalDate on = RunOut.of(days(28, i -> 410 - 10 * i + (i % 2 == 0 ? 4 : -4)), TODAY)
                .on();
        assertThat(on).isBetween(TODAY.plusDays(12), TODAY.plusDays(15));
    }

    @Test
    void whatDoesNotGrowOrOnlySlowlyLasts() {
        assertThat(verdict(days(14, _ -> 100))).isEqualTo(Verdict.LASTS);
        assertThat(verdict(days(14, i -> 100 + i))).isEqualTo(Verdict.LASTS);
        assertThat(verdict(days(14, i -> 10_000 - i))).isEqualTo(Verdict.LASTS);
    }

    @Test
    void growthThatStoppedOrTurnedHasNoDate() {
        assertThat(verdict(days(28, i -> 60 - Math.min(i, 20)))).isEqualTo(Verdict.LASTS);
        assertThat(verdict(days(28, i -> i < 19 ? 60 - i : 41 + (i - 19)))).isEqualTo(Verdict.LASTS);
    }

    @Test
    void aSawtoothHasNoDate() {
        assertThat(verdict(days(28, i -> 100 - 10 * (i % 7)))).isNotEqualTo(Verdict.RUNS_OUT);
    }

    @Test
    void oneJumpIsNoGrowth() {
        assertThat(verdict(days(14, i -> i < 7 ? 500 : 100))).isNotEqualTo(Verdict.RUNS_OUT);
    }

    @Test
    void aFewDaysOrOldOnesSayNothing() {
        assertThat(verdict(days(6, i -> 100 - 10 * i))).isEqualTo(Verdict.NOT_KNOWN);
        assertThat(verdict(List.of())).isEqualTo(Verdict.NOT_KNOWN);
        assertThat(RunOut.of(days(14, i -> 230 - 10 * i), TODAY.plusDays(3)).verdict())
                .isEqualTo(Verdict.NOT_KNOWN);
    }

    @Test
    void whatIsAtItsBoundIsFull() {
        assertThat(verdict(days(3, _ -> 0))).isEqualTo(Verdict.FULL);
    }
}
