package io.github.sudoitir.rahdar.feature.diagnostics;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Fixed one-minute windows for console error reports: 10 per session and 120 per replica, in memory. A refused
 * report adds to a counter that {@link #summarise()} turns into at most one log line a minute (ADR-0271).
 */
@Component
public class ConsoleErrorLimiter {

    static final int PER_SESSION = 10;
    static final int PER_REPLICA = 120;
    private static final long WINDOW_MILLIS = 60_000L;

    /** Why a report was refused, and the seconds to the end of the window. */
    public record Refusal(String scope, int retryAfterSeconds) {}

    /** One window's count. */
    private static final class Counter {
        private long window = -1;
        private int count;

        synchronized boolean tryAcquire(long current, int limit) {
            if (window != current) {
                window = current;
                count = 0;
            }
            if (count >= limit) {
                return false;
            }
            count++;
            return true;
        }
    }

    private final Clock clock;
    private final ConsoleErrorLog log;
    private final Cache<String, Counter> sessions = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterAccess(Duration.ofMinutes(2))
            .build();
    private final Counter replica = new Counter();
    private final AtomicInteger dropped = new AtomicInteger();

    public ConsoleErrorLimiter(Clock clock, ConsoleErrorLog log) {
        this.clock = clock;
        this.log = log;
    }

    /** Counts a report; empty when it may go on, else the limit it hit. A session refused does not use the replica's. */
    public Optional<Refusal> admit(String sessionKey) {
        long now = clock.millis();
        long window = now / WINDOW_MILLIS;
        String scope = null;
        if (!sessions.get(sessionKey, k -> new Counter()).tryAcquire(window, PER_SESSION)) {
            scope = "the session";
        } else if (!replica.tryAcquire(window, PER_REPLICA)) {
            scope = "the replica";
        }
        if (scope == null) {
            return Optional.empty();
        }
        dropped.incrementAndGet();
        int left = (int) Math.max(1, (WINDOW_MILLIS - now % WINDOW_MILLIS + 999) / 1000);
        return Optional.of(new Refusal(scope, left));
    }

    /** At the start of each minute, one line for the reports refused in the last one. */
    @Scheduled(cron = "0 * * * * *")
    void summarise() {
        int count = dropped.getAndSet(0);
        if (count > 0) {
            log.dropped(count);
        }
    }
}
