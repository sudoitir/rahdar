package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.sql.QueryResult.Bound;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class QueryBudgetTest {

    private static QueryBudget budget(long scanCap, int rows) {
        return new QueryBudget(50, scanCap, rows, Duration.ofSeconds(30));
    }

    @Test
    void aReservationGetsWhatIsLeftAndThenNothing() {
        QueryBudget b = budget(100, 10);

        assertThat(b.reserve(60)).isEqualTo(60);
        assertThat(b.reserve(60)).isEqualTo(40);
        assertThat(b.reserve(60)).isZero();
        assertThat(b.exhausted().kind()).isEqualTo(Bound.Kind.SCAN_CAP);
    }

    @Test
    void whatAReadDidNotUseIsGivenBack() {
        QueryBudget b = budget(100, 10);
        long granted = b.reserve(100);

        b.refund(granted - 30);

        assertThat(b.examined()).isEqualTo(30);
        assertThat(b.exhausted()).isNull();
    }

    @Test
    void clustersReadingAtOnceNeverSpendMoreThanTheCapTogether() {
        QueryBudget b = budget(1_000, 10);
        AtomicLong total = new AtomicLong();

        IntStream.range(0, 16).parallel().forEach(i -> {
            long got;
            while ((got = b.reserve(7)) > 0) {
                total.addAndGet(got);
            }
        });

        assertThat(total.get()).isEqualTo(1_000);
    }

    @Test
    void rowsStopAtTheCapAndSayWhichBoundItWas() {
        QueryBudget b = budget(1_000, 2);

        assertThat(b.takeRow()).isTrue();
        assertThat(b.takeRow()).isTrue();
        assertThat(b.takeRow()).isFalse();
        assertThat(b.exhausted().kind()).isEqualTo(Bound.Kind.ROW_LIMIT);
    }

    @Test
    void thePastDeadlineIsTheFirstBound() {
        QueryBudget b = new QueryBudget(50, 1_000, 10, Duration.ZERO);

        assertThat(b.exhausted().kind()).isEqualTo(Bound.Kind.TIMEOUT);
        assertThat(b.timeLeft()).isEqualTo(Duration.ZERO);
    }
}
