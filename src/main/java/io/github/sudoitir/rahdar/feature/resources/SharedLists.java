package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Whole lists as brokers gave them, one read of each for everybody who asks at about the same time. Every open tab reads
 * its view again every few seconds, and a list can hold 100,000 consumers.
 *
 * <p>A list is shared for ten times as long as it took to read, at least {@link #SHORTEST} and at most {@link #LONGEST}: a
 * broker then spends at most about a tenth of its time on answering the same question, and a quick list is as good as
 * live. After that it is let go, so nothing is held for a view nobody looks at.
 */
@Component
class SharedLists {

    /** Short enough that a view is never visibly behind. */
    static final Duration SHORTEST = Duration.ofSeconds(2);

    static final Duration LONGEST = Duration.ofSeconds(30);

    private static final int TIMES_ITS_COST = 10;

    record Key(UUID clusterId, UUID nodeId, ResourceClass kind) {}

    private final Map<Key, CompletableFuture<List<Resource>>> lists = new ConcurrentHashMap<>();

    /** The list, from a read in progress or one still shared, or else from {@code read}. A failed read is not kept. */
    List<Resource> get(Key key, Supplier<List<Resource>> read) {
        CompletableFuture<List<Resource>> mine = new CompletableFuture<>();
        CompletableFuture<List<Resource>> held = lists.putIfAbsent(key, mine);
        if (held != null) {
            try {
                return held.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException cause ? cause : e;
            }
        }
        long start = System.nanoTime();
        try {
            List<Resource> list = List.copyOf(read.get());
            mine.complete(list);
            Duration shared = sharedFor(Duration.ofNanos(System.nanoTime() - start));
            CompletableFuture.delayedExecutor(shared.toMillis(), TimeUnit.MILLISECONDS, Runnable::run)
                    .execute(() -> lists.remove(key, mine));
            return list;
        } catch (RuntimeException | Error e) {
            lists.remove(key, mine);
            mine.completeExceptionally(e);
            throw e;
        }
    }

    /** Lets go of a cluster's lists, after a change that they would not show. */
    void forget(UUID clusterId) {
        lists.keySet().removeIf(key -> key.clusterId().equals(clusterId));
    }

    static Duration sharedFor(Duration took) {
        Duration shared = took.multipliedBy(TIMES_ITS_COST);
        if (shared.compareTo(SHORTEST) < 0) {
            return SHORTEST;
        }
        return shared.compareTo(LONGEST) > 0 ? LONGEST : shared;
    }

    int held() {
        return lists.size();
    }
}
