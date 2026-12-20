package io.github.sudoitir.rahdar.kernel.core;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Outcome;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.State;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class BoundedFanOutTest {

    private static List<Integer> items(int n) {
        return IntStream.range(0, n).boxed().toList();
    }

    @Test
    void concurrencyNeverExceedsTheLimit() {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();

        List<Outcome<Integer, Integer>> out = BoundedFanOut.run(items(20), 4, null, new Token(), (i, _) -> {
            int now = running.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            sleep(20);
            running.decrementAndGet();
            return i * 2;
        });

        assertThat(peak.get()).isLessThanOrEqualTo(4).isGreaterThan(1);
        assertThat(out)
                .extracting(Outcome::value)
                .containsExactlyElementsOf(items(20).stream().map(i -> i * 2).toList());
        assertThat(out).allMatch(Outcome::done);
    }

    @Test
    void resultsComeInTheOrderOfTheItemsAndAFailureIsOneItemsOwn() {
        List<Outcome<Integer, Integer>> out = BoundedFanOut.run(items(5), 2, null, new Token(), (i, _) -> {
            if (i == 2) {
                throw new IllegalStateException("boom");
            }
            return i;
        });

        assertThat(out).extracting(Outcome::item).containsExactly(0, 1, 2, 3, 4);
        assertThat(out.get(2).state()).isEqualTo(State.FAILED);
        assertThat(out.get(2).failure()).hasMessage("boom");
        assertThat(out.get(3).value()).isEqualTo(3);
    }

    @Test
    void cancelStopsNewWork() {
        Token token = new Token();
        AtomicInteger started = new AtomicInteger();

        List<Outcome<Integer, Integer>> out = BoundedFanOut.run(items(10), 1, null, token, (i, t) -> {
            started.incrementAndGet();
            t.cancel();
            return i;
        });

        assertThat(started.get()).isEqualTo(1);
        assertThat(out.getFirst().done()).isTrue();
        assertThat(out.subList(1, 10)).allSatisfy(o -> {
            assertThat(o.state()).isEqualTo(State.CANCELLED);
            assertThat(o.started()).isFalse();
        });
    }

    @Test
    void theDeadlineCancelsTheTokenAndInterruptsWhatRuns() throws Exception {
        Token token = new Token();
        CountDownLatch interrupted = new CountDownLatch(1);

        List<Outcome<Integer, Integer>> out = BoundedFanOut.run(items(3), 1, Duration.ofMillis(100), token, (i, _) -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return i;
        });

        assertThat(token.isCancelled()).isTrue();
        assertThat(out).extracting(Outcome::state).containsOnly(State.TIMED_OUT);
        assertThat(out.getFirst().started()).isTrue();
        assertThat(out.get(1).started()).isFalse();
        assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }
}
