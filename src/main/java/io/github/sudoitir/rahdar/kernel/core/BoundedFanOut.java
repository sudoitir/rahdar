package io.github.sudoitir.rahdar.kernel.core;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;

/**
 * Runs one piece of work per item side by side on virtual threads, at most {@code limit} at once, so a request that
 * reads many things (clusters, brokers) never takes more than its share of the database pool or of the brokers.
 *
 * <p>Items start in the order given. An item that has not started when the {@link Token} is cancelled or the deadline
 * passes is not started at all and is reported as {@link State#CANCELLED} or {@link State#TIMED_OUT}; an item that is
 * running sees the same through its token, which it is expected to check before every read. When the deadline passes
 * the token is cancelled and what still runs is interrupted. The answer is always one {@link Outcome} per item, in the
 * order of the items, so a caller reports every one of them and never guesses which were left out.
 */
public final class BoundedFanOut {

    private BoundedFanOut() {}

    /** Why an item has no value. */
    public enum State {
        /** It ran and returned a value. */
        DONE,
        /** It ran and threw. */
        FAILED,
        /** The token was cancelled before it finished or started. */
        CANCELLED,
        /** The deadline passed before it finished or started. */
        TIMED_OUT
    }

    /**
     * What became of one item.
     *
     * @param started whether the work was entered; false for an item that never got its turn
     */
    public record Outcome<T, R>(T item, State state, boolean started, R value, Throwable failure) {

        public boolean done() {
            return state == State.DONE;
        }
    }

    /** A flag the caller raises to stop new work, checked by the work before every read. */
    public static final class Token {

        private final AtomicBoolean cancelled = new AtomicBoolean();

        public void cancel() {
            cancelled.set(true);
        }

        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    /**
     * Runs {@code work} for each item.
     *
     * @param limit how many run at once; at least one
     * @param deadline how long the whole fan-out may take, or null for no bound
     * @param token raised by the caller to stop, and by the fan-out when the deadline passes
     */
    public static <T, R> List<Outcome<T, R>> run(
            List<T> items, int limit, Duration deadline, Token token, BiFunction<T, Token, R> work) {
        long end = deadline == null ? Long.MAX_VALUE : System.nanoTime() + deadline.toNanos();
        Semaphore turns = new Semaphore(Math.max(1, limit), true);
        AtomicBoolean timedOut = new AtomicBoolean();
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
        try {
            List<Future<Outcome<T, R>>> futures = new ArrayList<>(items.size());
            for (T item : items) {
                // The turn is taken here, in the order of the items: virtual threads do not start in the order they
                // were submitted, so taking it inside the task would let a later item run before an earlier one.
                if (takeTurn(turns, end, token)) {
                    futures.add(pool.submit(() -> turn(item, turns, end, token, timedOut, work)));
                } else {
                    futures.add(CompletableFuture.completedFuture(skipped(item, timedOut, token)));
                }
            }
            List<Outcome<T, R>> out = new ArrayList<>(items.size());
            for (int i = 0; i < items.size(); i++) {
                out.add(await(items.get(i), futures.get(i), end, token, timedOut));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Waits for a turn until the deadline. False when there is none to take: the deadline passed, the token was
     * cancelled while waiting, or the caller was interrupted (which also cancels the token). A turn taken is released
     * by the task it was taken for, or here when the item is not to run.
     */
    private static boolean takeTurn(Semaphore turns, long end, Token token) {
        try {
            if (!turns.tryAcquire(Math.max(0, end - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                return false;
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            token.cancel();
            return false;
        }
        if (token.isCancelled() || System.nanoTime() - end >= 0) {
            turns.release();
            return false;
        }
        return true;
    }

    private static <T, R> Outcome<T, R> turn(
            T item, Semaphore turns, long end, Token token, AtomicBoolean timedOut, BiFunction<T, Token, R> work) {
        try {
            if (token.isCancelled() || System.nanoTime() - end >= 0) {
                return skipped(item, timedOut, token);
            }
            try {
                return new Outcome<>(item, State.DONE, true, work.apply(item, token), null);
            } catch (RuntimeException | Error e) {
                return new Outcome<>(item, State.FAILED, true, null, e);
            }
        } finally {
            turns.release();
        }
    }

    private static <T, R> Outcome<T, R> skipped(T item, AtomicBoolean timedOut, Token token) {
        boolean late = !token.isCancelled() || timedOut.get();
        return new Outcome<>(item, late ? State.TIMED_OUT : State.CANCELLED, false, null, null);
    }

    private static <T, R> Outcome<T, R> await(
            T item, Future<Outcome<T, R>> future, long end, Token token, AtomicBoolean timedOut) {
        try {
            long left = end - System.nanoTime();
            return end == Long.MAX_VALUE ? future.get() : future.get(Math.max(0, left), TimeUnit.NANOSECONDS);
        } catch (TimeoutException _) {
            timedOut.set(true);
            token.cancel();
            future.cancel(true);
            return new Outcome<>(item, State.TIMED_OUT, true, null, null);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            token.cancel();
            future.cancel(true);
            return new Outcome<>(item, State.CANCELLED, true, null, null);
        } catch (ExecutionException e) {
            return new Outcome<>(item, State.FAILED, true, null, e.getCause());
        }
    }
}
