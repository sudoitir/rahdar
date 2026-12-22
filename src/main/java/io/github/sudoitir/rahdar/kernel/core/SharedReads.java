package io.github.sudoitir.rahdar.kernel.core;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Answers that cost much and are the same for everybody: one read for all who ask at about the same time. Every open tab
 * reads its view again every few seconds, and what is behind it can be a list of 100,000 consumers.
 *
 * <p>An answer is shared for ten times as long as it took to read, at least {@link #SHORTEST} and at most {@link #LONGEST}:
 * whoever gives it then spends at most about a tenth of its time on the same question, and a quick answer is as good as
 * live. After that it is let go, so nothing is held for a view nobody looks at. Never put in what depends on the caller.
 */
public final class SharedReads<K, V> {

    /** Short enough that a view is never visibly behind. */
    public static final Duration SHORTEST = Duration.ofSeconds(2);

    public static final Duration LONGEST = Duration.ofSeconds(30);

    private static final int TIMES_ITS_COST = 10;

    private final Map<K, CompletableFuture<V>> held = new ConcurrentHashMap<>();

    /** The answer, from a read in progress or one still shared, or else from {@code read}. A failed read is not kept. */
    public V get(K key, Supplier<V> read) {
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> shared = held.putIfAbsent(key, mine);
        if (shared != null) {
            try {
                return shared.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException cause ? cause : e;
            }
        }
        long start = System.nanoTime();
        try {
            V value = read.get();
            mine.complete(value);
            Duration time = sharedFor(Duration.ofNanos(System.nanoTime() - start));
            CompletableFuture.delayedExecutor(time.toMillis(), TimeUnit.MILLISECONDS, Runnable::run)
                    .execute(() -> held.remove(key, mine));
            return value;
        } catch (RuntimeException | Error e) {
            held.remove(key, mine);
            mine.completeExceptionally(e);
            throw e;
        }
    }

    /** Lets go of the answers of these keys, after a change they would not show. */
    public void forget(Predicate<K> keys) {
        held.keySet().removeIf(keys);
    }

    static Duration sharedFor(Duration took) {
        Duration shared = took.multipliedBy(TIMES_ITS_COST);
        if (shared.compareTo(SHORTEST) < 0) {
            return SHORTEST;
        }
        return shared.compareTo(LONGEST) > 0 ? LONGEST : shared;
    }

    int size() {
        return held.size();
    }
}
