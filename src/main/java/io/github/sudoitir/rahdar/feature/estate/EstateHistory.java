package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.kernel.security.NoCaller;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.ClusterBucket;
import io.github.sudoitir.rahdar.platform.scrape.MetricWindow;
import io.github.sudoitir.rahdar.platform.scrape.MetricWindow.Window;
import io.github.sudoitir.rahdar.platform.scrape.SeriesHistory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The estate's history, one read for every registered cluster per range and bucket,
 * shared by every viewer (ADR-0245). A read is built once at a time (single flight, as {@link EstateDigests}), with no
 * signed-in caller, so it can never carry the permissions of whoever asked first; filtering it for a caller is
 * {@link EstateSeriesService}'s job. It holds for as long as its newest complete bucket is the newest: one step. A
 * statement that fails or runs past {@link #TIMEOUT} fails history alone, and is held for {@link #RETRY} so a slow
 * database is not asked again on every request.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EstateHistory {

    /** How long one statement may run. */
    static final Duration TIMEOUT = Duration.ofSeconds(10);

    static final String ENQUEUED = MetricKeys.ENQUEUED.name();
    static final String ACKNOWLEDGED = MetricKeys.ACKNOWLEDGED.name();
    static final String BACKLOG = MetricKeys.BACKLOG.name();

    /**
     * What one read holds.
     *
     * @param from the start of the current window (after retention)
     * @param readFrom the start of everything read: the previous window's start, after retention
     * @param to the end of the newest complete bucket
     * @param step the bucket width actually read
     * @param adjusted whether the step or the window is not the range's
     * @param adjustedReason why, or null
     * @param failure why nothing could be read, or null
     * @param samples each cluster's buckets by metric; a bucket with no sample is absent
     */
    public record Read(
            EstateRange range,
            Instant from,
            Instant readFrom,
            Instant to,
            Duration step,
            boolean adjusted,
            String adjustedReason,
            String failure,
            Map<UUID, Map<String, NavigableMap<Instant, Double>>> samples) {

        public boolean readable() {
            return failure == null;
        }
    }

    /** How long a failure is held: a slow database is not asked again at once, and a long range not only after a day. */
    private static final Duration RETRY = Duration.ofMinutes(1);

    private record Held(Instant to, Instant since, CompletableFuture<Read> read) {

        boolean serves(Instant end, Instant now) {
            boolean failed = read.isDone()
                    && !read.isCompletedExceptionally()
                    && !read.join().readable();
            return to.equals(end) && !(failed && now.isAfter(since.plus(RETRY)));
        }
    }

    private final ClusterDirectory directory;
    private final SeriesHistory history;
    private final Clock clock;

    /** One entry per range. */
    private final ConcurrentMap<EstateRange, Held> held = new ConcurrentHashMap<>();

    /** The range's read for its newest bucket; concurrent callers wait for one build. */
    public Read of(EstateRange range) {
        Instant now = clock.instant();
        Instant to = range.to(now);
        CompletableFuture<Read> mine = new CompletableFuture<>();
        Held winner = held.compute(
                range, (k, current) -> current != null && current.serves(to, now) ? current : new Held(to, now, mine));
        if (winner.read() == mine) {
            try {
                mine.complete(NoCaller.run(() -> build(range, to)));
            } catch (Throwable failure) {
                held.remove(range, winner);
                mine.completeExceptionally(failure);
            }
        }
        try {
            return winner.read().join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw e;
        }
    }

    private Read build(EstateRange range, Instant to) {
        Instant from = to.minus(range.window());
        Duration retention = history.retention();
        Window window = history.window(from.minus(range.window()), to, range.step());
        String reason = adjustment(range, from, window, retention);
        Instant currentFrom = window.from().isAfter(from) ? window.from() : from;
        try {
            List<UUID> ids =
                    directory.clusters().stream().map(RegisteredCluster::getId).toList();
            List<ClusterBucket> rates = history.byCluster(
                    false, ids, List.of(ENQUEUED, ACKNOWLEDGED), window.from(), to, window.step(), TIMEOUT);
            List<ClusterBucket> backlog =
                    history.byCluster(true, ids, List.of(BACKLOG), window.from(), to, window.step(), TIMEOUT);
            Map<UUID, Map<String, NavigableMap<Instant, Double>>> byCluster = new HashMap<>();
            for (ClusterBucket b : rates) {
                put(byCluster, b);
            }
            for (ClusterBucket b : backlog) {
                put(byCluster, b);
            }
            return new Read(
                    range, currentFrom, window.from(), to, window.step(), reason != null, reason, null, byCluster);
        } catch (RuntimeException e) {
            log.warn("The estate's {} history could not be read: {}", range.wire(), e.toString());
            return new Read(
                    range,
                    currentFrom,
                    window.from(),
                    to,
                    window.step(),
                    reason != null,
                    reason,
                    "The history could not be read.",
                    Map.of());
        }
    }

    private static void put(Map<UUID, Map<String, NavigableMap<Instant, Double>>> into, ClusterBucket b) {
        into.computeIfAbsent(b.clusterId(), k -> new HashMap<>())
                .computeIfAbsent(b.metric(), k -> new TreeMap<>())
                .put(b.ts(), b.value());
    }

    /** Why the window or step is not the range's: retention cut the current window, or the point cap widened the step. */
    private static String adjustment(EstateRange range, Instant from, Window window, Duration retention) {
        StringBuilder reason = new StringBuilder();
        if (window.step().compareTo(range.step()) != 0) {
            reason.append("Buckets are ")
                    .append(window.step().toSeconds())
                    .append(" s wide so the window holds at most ")
                    .append(MetricWindow.MAX_POINTS)
                    .append(" points. ");
        }
        if (window.from().isAfter(from)) {
            reason.append("History is kept for ")
                    .append(retention.toDays())
                    .append(" days, so the window starts later.");
        }
        return reason.isEmpty() ? null : reason.toString().trim();
    }
}
