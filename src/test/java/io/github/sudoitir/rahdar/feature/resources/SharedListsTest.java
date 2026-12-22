package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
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

class SharedListsTest {

    private final SharedLists lists = new SharedLists();
    private final UUID cluster = UUID.randomUUID();
    private final SharedLists.Key key = new SharedLists.Key(cluster, UUID.randomUUID(), ResourceClass.CONSUMER);
    private final AtomicInteger reads = new AtomicInteger();

    private Supplier<List<Resource>> counted() {
        return () -> {
            reads.incrementAndGet();
            return List.of();
        };
    }

    @Test
    void everybodyWhoAsksDuringAReadGetsThatRead() throws Exception {
        CountDownLatch end = new CountDownLatch(1);
        try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<List<Resource>>> asked = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                asked.add(readers.submit(() -> lists.get(key, () -> {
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
            for (Future<List<Resource>> one : asked) {
                assertThat(one.get()).isEmpty();
            }
        }
        assertThat(reads).hasValue(1);
    }

    @Test
    void aListIsSharedForTenTimesWhatItCostWithinBounds() {
        assertThat(SharedLists.sharedFor(Duration.ofMillis(20))).isEqualTo(Duration.ofSeconds(2));
        assertThat(SharedLists.sharedFor(Duration.ofMillis(700))).isEqualTo(Duration.ofSeconds(7));
        assertThat(SharedLists.sharedFor(Duration.ofSeconds(9))).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void nothingIsHeldOnceItsTimeIsOver() {
        lists.get(key, counted());
        assertThat(lists.held()).isEqualTo(1);

        await().atMost(Duration.ofSeconds(5)).until(() -> lists.held() == 0);
    }

    @Test
    void aChangeOrAFailureIsFollowedByANewRead() {
        lists.get(key, counted());
        lists.forget(UUID.randomUUID());
        lists.get(key, counted());
        assertThat(reads).hasValue(1);

        lists.forget(cluster);
        lists.get(key, counted());
        assertThat(reads).hasValue(2);

        lists.forget(cluster);
        assertThatThrownBy(() -> lists.get(key, () -> {
                    throw new IllegalStateException("gone");
                }))
                .hasMessage("gone");
        lists.get(key, counted());
        assertThat(reads).hasValue(3);
    }
}
