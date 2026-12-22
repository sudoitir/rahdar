package io.github.sudoitir.rahdar.kernel.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class SharedReadsTest {

    private final SharedReads<UUID, List<String>> lists = new SharedReads<>();
    private final UUID cluster = UUID.randomUUID();
    private final AtomicInteger reads = new AtomicInteger();

    private Supplier<List<String>> counted() {
        return () -> {
            reads.incrementAndGet();
            return List.of();
        };
    }

    @Test
    void everybodyWhoAsksDuringAReadGetsThatRead() throws Exception {
        CountDownLatch end = new CountDownLatch(1);
        try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<List<String>>> asked = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                asked.add(readers.submit(() -> lists.get(cluster, () -> {
                    reads.incrementAndGet();
                    try {
                        end.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return List.of();
                })));
            }
            await().until(() -> reads.get() == 1);
            end.countDown();
            for (Future<List<String>> one : asked) {
                assertThat(one.get()).isEmpty();
            }
        }
        assertThat(reads).hasValue(1);
    }

    @Test
    void aListIsSharedForTenTimesWhatItCostWithinBounds() {
        assertThat(SharedReads.sharedFor(Duration.ofMillis(20))).isEqualTo(Duration.ofSeconds(2));
        assertThat(SharedReads.sharedFor(Duration.ofMillis(700))).isEqualTo(Duration.ofSeconds(7));
        assertThat(SharedReads.sharedFor(Duration.ofSeconds(9))).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void nothingIsHeldOnceItsTimeIsOver() {
        lists.get(cluster, counted());
        assertThat(lists.size()).isEqualTo(1);

        await().atMost(Duration.ofSeconds(5)).until(() -> lists.size() == 0);
    }

    @Test
    void aChangeOrAFailureIsFollowedByANewRead() {
        lists.get(cluster, counted());
        lists.forget(UUID.randomUUID()::equals);
        lists.get(cluster, counted());
        assertThat(reads).hasValue(1);

        lists.forget(cluster::equals);
        lists.get(cluster, counted());
        assertThat(reads).hasValue(2);

        lists.forget(cluster::equals);
        assertThatThrownBy(() -> lists.get(cluster, () -> {
                    throw new IllegalStateException("gone");
                }))
                .hasMessage("gone");
        lists.get(cluster, counted());
        assertThat(reads).hasValue(3);
    }
}
