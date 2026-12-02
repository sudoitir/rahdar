package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.feature.resources.CrossNodeAggregator;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionNodeCell;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthService;
import io.github.sudoitir.rahdar.kernel.security.NoCaller;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Bucket;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * One unfiltered summary of each cluster's scrape cache, kept per replica for {@link #TTL} and built once at a time
 * per cluster (ADR-0238). A digest is shared by every caller, so it is built with no security context, from the reads
 * the schedulers use, which check nothing and never open a broker connection; filtering it for a caller is the
 * service's job. A digest never carries the permissions of whoever caused its build.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EstateDigests {

    /** How long a digest is served before it is built again. */
    public static final Duration TTL = Duration.ofSeconds(15);

    public static final Duration RATE_WINDOW = Duration.ofHours(1);
    public static final Duration RATE_STEP = Duration.ofMinutes(2);

    private static final String ENQUEUED = MetricKeys.ENQUEUED.name();

    /** One subscription of a cluster as the cache holds it. */
    public record SubscriptionRow(
            String id,
            String name,
            String destination,
            String destinationName,
            String kindLabel,
            Backlog backlog,
            long consumers,
            long delivering) {}

    /** A subscription whose consumers are not taking its messages. */
    public record StalledRow(String id, String name, Verdict verdict, String cause, long depth, long consumers) {}

    /**
     * What the cache says of one cluster.
     *
     * @param failure why the digest could not be built, or null; the cluster then has no figures
     * @param asOf when the newest subscription reading was taken, or null when there is none
     * @param stale whether that reading is older than twice the slowest scrape interval
     * @param rate the one-hour series of messages added, or null when it could not be read
     * @param emptyIsKnown whether no subscription at all is an answer rather than a first read not yet done
     */
    public record Digest(
            UUID clusterId,
            String name,
            SystemView system,
            UUID environmentId,
            Instant builtAt,
            String failure,
            ClusterHealth.Level health,
            String healthCause,
            ClusterReach reach,
            List<SubscriptionRow> subscriptions,
            Instant asOf,
            boolean stale,
            boolean emptyIsKnown,
            List<Bucket> rate,
            List<StalledRow> stalled,
            DeadLetterCache.Entry deadLetters) {

        boolean readable() {
            return failure == null;
        }
    }

    private record Held(CompletableFuture<Digest> digest, long freshUntil) {}

    private final ClusterDirectory directory;
    private final ClusterKinds kinds;
    private final ClusterService clusterService;
    private final CrossNodeAggregator aggregator;
    private final ObjectProvider<ConsumerHealthService> consumerHealth;
    private final MetricSamples samples;
    private final DeadLetterCache deadLetters;
    private final ScopeHierarchy hierarchy;
    private final ScrapeProperties scrape;

    private final ConcurrentMap<UUID, Held> held = new ConcurrentHashMap<>();

    /** The cluster's digest, shared with every request within {@link #TTL}; concurrent requests wait for one build. */
    public Digest of(RegisteredCluster cluster) {
        UUID id = cluster.getId();
        long now = System.nanoTime();
        CompletableFuture<Digest> mine = new CompletableFuture<>();
        Held winner = held.compute(
                id,
                (k, current) ->
                        current != null && current.freshUntil() > now ? current : new Held(mine, now + TTL.toNanos()));
        if (winner.digest() == mine) {
            try {
                mine.complete(buildWithoutCaller(cluster));
            } catch (Throwable failure) {
                // Whatever happened, those waiting on this build must be released, and the next request builds anew.
                held.remove(id, winner);
                mine.completeExceptionally(failure);
            }
        }
        try {
            return winner.digest().join();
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

    /** Drops what is kept for clusters that are no longer registered. */
    public void retainOnly(Collection<UUID> registered) {
        held.keySet().retainAll(registered);
    }

    private Digest buildWithoutCaller(RegisteredCluster cluster) {
        try {
            return NoCaller.run(() -> build(cluster));
        } catch (RuntimeException e) {
            log.warn("The digest of cluster {} could not be built: {}", cluster.getId(), e.toString());
            return NoCaller.run(() -> unavailable(cluster, "The cache of this cluster could not be read."));
        }
    }

    private Digest unavailable(RegisteredCluster cluster, String failure) {
        UUID id = cluster.getId();
        return new Digest(
                id,
                cluster.getName(),
                kinds.systemOf(id),
                hierarchy.environmentOf(id),
                Instant.now(),
                failure,
                ClusterHealth.Level.UNKNOWN,
                null,
                new ClusterReach(ClusterReach.ReachState.NEVER_CONTACTED, null, 0, 0),
                List.of(),
                null,
                false,
                false,
                null,
                List.of(),
                new DeadLetterCache.Entry(Map.of(), null, null, false));
    }

    private Digest build(RegisteredCluster cluster) {
        UUID id = cluster.getId();
        Instant now = Instant.now();
        List<ClusterNode> nodeRows = directory.nodes(id);
        ClusterReach reach = ClusterReach.of(nodeRows);
        ClusterHealth.Level level = ClusterHealth.Level.UNKNOWN;
        String cause = null;
        try {
            ClusterHealth health = clusterService.healthFor(id);
            level = health.level();
            cause = health.notes().isEmpty() ? null : health.notes().getFirst();
        } catch (RuntimeException e) {
            log.debug("Health of cluster {} not judged: {}", id, e.toString());
        }
        List<SubscriptionView> rows = aggregator.rollUp(id);
        List<SubscriptionRow> slim = rows.stream()
                .map(v -> new SubscriptionRow(
                        v.id(),
                        v.name(),
                        v.destination(),
                        v.destinationName(),
                        v.kindLabel().singular(),
                        v.backlog(),
                        v.totalConsumerCount(),
                        v.totalDeliveringCount()))
                .toList();
        Instant asOf = rows.stream()
                .flatMap(v -> v.perNode().stream())
                .map(SubscriptionNodeCell::lastSeenAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        Duration staleAfter = scrape.tierCInterval().multipliedBy(2);
        boolean stale = asOf != null && asOf.isBefore(now.minus(staleAfter));
        boolean emptyIsKnown = rows.isEmpty()
                && reach.state() != ClusterReach.ReachState.NEVER_CONTACTED
                && cluster.getCreatedAt() != null
                && cluster.getCreatedAt().isBefore(now.minus(staleAfter));
        List<Bucket> rate = null;
        try {
            rate = samples.rateSeries(id, ENQUEUED, null, now.minus(RATE_WINDOW), now, RATE_STEP);
        } catch (RuntimeException e) {
            log.debug("Rate of cluster {} not read: {}", id, e.toString());
        }
        List<StalledRow> stalled = List.of();
        try {
            ConsumerHealthService verdicts = consumerHealth.getIfAvailable();
            stalled = verdicts == null
                    ? List.of()
                    : verdicts.evaluate(id).stream()
                            .filter(h -> (h.verdict() == Verdict.STALLED || h.verdict() == Verdict.NO_CONSUMERS)
                                    && h.depth() > 0)
                            .map(EstateDigests::stalledRow)
                            .toList();
        } catch (RuntimeException e) {
            log.debug("Verdicts of cluster {} not judged: {}", id, e.toString());
        }
        return new Digest(
                id,
                cluster.getName(),
                kinds.systemOf(id),
                hierarchy.environmentOf(id),
                now,
                null,
                level,
                cause,
                reach,
                slim,
                asOf,
                stale,
                emptyIsKnown,
                rate,
                stalled,
                deadLetters.of(id));
    }

    private static StalledRow stalledRow(ConsumerHealth h) {
        return new StalledRow(h.subscriptionId(), h.subscription(), h.verdict(), h.cause(), h.depth(), h.consumers());
    }
}
