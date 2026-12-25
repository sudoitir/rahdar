package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNode;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SubscriptionStanding;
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
import io.github.sudoitir.rahdar.platform.scrape.QuietMarkChanges.QuietMarksChanged;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeTierCompleted;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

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

    /** How old a digest may be and still be served while the next one is built; after that, whoever asks waits. */
    static final Duration SERVED_FOR = TTL.multipliedBy(4);

    /** How many digests are built at once for nobody in particular, so the estate never takes the database pool. */
    private static final int BUILT_AHEAD_AT_ONCE = 2;

    /** The most health notes a digest keeps; the rest are counted. */
    public static final int MAX_NOTES = 5;

    private static final String ENQUEUED = MetricKeys.ENQUEUED.name();
    private static final String ACKNOWLEDGED = MetricKeys.ACKNOWLEDGED.name();
    private static final String IN_FLIGHT = MetricKeys.IN_FLIGHT.name();

    /** One subscription of a cluster as the cache holds it; {@code standing} is null when it was not judged. */
    public record SubscriptionRow(
            String id,
            String name,
            String destination,
            String destinationName,
            String kindLabel,
            Backlog backlog,
            long consumers,
            long delivering,
            String kind,
            SubscriptionStanding standing) {}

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
     * @param healthNotes why the cluster is not healthy, most severe first, at most {@link #MAX_NOTES}
     * @param healthNotesTruncated how many more notes there were
     * @param healthSince when this replica first saw the cluster at its current level and reachability: a lower
     *     bound, reset by a restart and different on each replica
     * @param reportsAdded whether the cluster's system reports messages added
     * @param reportsInFlight whether the cluster's system reports messages in flight
     * @param reportsAcknowledged whether the cluster's system reports messages acknowledged
     * @param acknowledged the one-hour series of messages acknowledged, or null when it could not be read
     * @param silentNodes the nodes that do not answer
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
            List<String> healthNotes,
            int healthNotesTruncated,
            Instant healthSince,
            ClusterReach reach,
            List<SubscriptionRow> subscriptions,
            Instant asOf,
            boolean stale,
            boolean emptyIsKnown,
            boolean reportsAdded,
            boolean reportsInFlight,
            List<Bucket> rate,
            List<StalledRow> stalled,
            DeadLetterCache.Entry deadLetters,
            boolean reportsAcknowledged,
            List<Bucket> acknowledged,
            List<SilentNode> silentNodes) {

        boolean readable() {
            return failure == null;
        }
    }

    private record Held(CompletableFuture<Digest> digest, long freshUntil) {

        /** Whether it can be shown while the next one is built. */
        boolean servable(long now) {
            return digest.isDone()
                    && !digest.isCompletedExceptionally()
                    && digest.join().readable()
                    && now - freshUntil < SERVED_FOR.minus(TTL).toNanos();
        }
    }

    /** The level and reachability a cluster was last seen at, and when this replica first saw them. */
    private record SeenAt(ClusterHealth.Level level, ClusterReach.ReachState reach, Instant since) {}

    private final ClusterDirectory directory;
    private final ClusterKinds kinds;
    private final ClusterService clusterService;
    private final CrossNodeAggregator aggregator;
    private final ObjectProvider<ConsumerHealthService> consumerHealth;
    private final MetricSamples samples;
    private final DeadLetterCache deadLetters;
    private final ScopeHierarchy hierarchy;
    private final ScrapeCadence cadence;

    private final ConcurrentMap<UUID, Held> held = new ConcurrentHashMap<>();

    /** The clusters whose next digest is being built while the last one is served. */
    private final Set<UUID> ahead = ConcurrentHashMap.newKeySet();

    private final Semaphore turns = new Semaphore(BUILT_AHEAD_AT_ONCE);

    /** Set by tests. */
    LongSupplier clock = System::nanoTime;

    /** In memory only (ADR-0245): pruned to the registered clusters, and reset when a cluster's level changes. */
    private final ConcurrentMap<UUID, SeenAt> healthSince = new ConcurrentHashMap<>();

    private final NodeWatch nodeWatch = new NodeWatch();

    /**
     * The cluster's digest, shared with every request within {@link #TTL}. One that is older is still given, up to
     * {@link #SERVED_FOR}, while the next one is built, so that nobody waits for an estate to be read again; without one
     * to give, concurrent requests wait for one build.
     */
    public Digest of(RegisteredCluster cluster) {
        UUID id = cluster.getId();
        long now = clock.getAsLong();
        Held current = held.get(id);
        if (current != null && current.freshUntil() - now > 0) {
            return joined(current.digest());
        }
        if (current != null && current.servable(now)) {
            buildAhead(cluster, current);
            return joined(current.digest());
        }
        CompletableFuture<Digest> mine = new CompletableFuture<>();
        Held winner = held.compute(
                id,
                (k, other) ->
                        other != null && other.freshUntil() - now > 0 ? other : new Held(mine, now + TTL.toNanos()));
        if (winner.digest() == mine) {
            try {
                mine.complete(buildWithoutCaller(cluster));
            } catch (Throwable failure) {
                // Whatever happened, those waiting on this build must be released, and the next request builds anew.
                held.remove(id, winner);
                mine.completeExceptionally(failure);
            }
        }
        return joined(winner.digest());
    }

    /** Builds the digest that takes the place of the one still served, unless that is under way. */
    private void buildAhead(RegisteredCluster cluster, Held served) {
        UUID id = cluster.getId();
        if (!ahead.add(id)) {
            return;
        }
        Thread.ofVirtual().name("estate-digest").start(() -> {
            try {
                turns.acquire();
                try {
                    Digest next = buildWithoutCaller(cluster);
                    if (!next.readable()) {
                        return; // the last one still says more, for as long as it is served
                    }
                    // Only in the place of the one it was built after: a cluster may be gone, and after a mark this one
                    // may have been read before it.
                    held.replace(
                            id,
                            served,
                            new Held(CompletableFuture.completedFuture(next), clock.getAsLong() + TTL.toNanos()));
                } finally {
                    turns.release();
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                log.warn("The next digest of cluster {} could not be built: {}", id, e.toString());
            } finally {
                ahead.remove(id);
            }
        });
    }

    private static Digest joined(CompletableFuture<Digest> digest) {
        try {
            return digest.join();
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

    /** An operator marked a subscription, on whichever replica: whoever asks next waits for a digest that has it. */
    @TransactionalEventListener(fallbackExecution = true)
    void onMarksChanged(QuietMarksChanged changed) {
        held.remove(changed.clusterId());
    }

    /** Drops what is kept for clusters that are no longer registered. */
    public void retainOnly(Collection<UUID> registered) {
        held.keySet().retainAll(registered);
        healthSince.keySet().retainAll(registered);
        nodeWatch.retainOnly(registered);
    }

    /**
     * Looks at the cluster's nodes right after they were scraped, so since when one is silent does not hang on somebody
     * having the page open. It reads the rows the scrape just wrote, and no broker.
     */
    @EventListener
    void onTierCompleted(ScrapeTierCompleted event) {
        if (event.tier() != ScrapeTierCompleted.Tier.A) {
            return;
        }
        UUID id = event.clusterId();
        try {
            Instant now = Instant.now();
            nodeWatch.observe(id, NoCaller.run(() -> directory.nodes(id)), now);
        } catch (RuntimeException e) {
            log.debug("Nodes of cluster {} not watched: {}", id, e.toString());
        }
    }

    /** When this replica first saw the cluster at this level and reachability; a change of either starts it again. */
    Instant sinceOf(UUID id, ClusterHealth.Level level, ClusterReach.ReachState reach, Instant now) {
        return healthSince
                .compute(
                        id,
                        (k, seen) -> seen != null && seen.level() == level && seen.reach() == reach
                                ? seen
                                : new SeenAt(level, reach, now))
                .since();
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
                List.of(),
                0,
                null,
                new ClusterReach(ClusterReach.ReachState.NEVER_CONTACTED, null, 0, 0),
                List.of(),
                null,
                false,
                false,
                true,
                true,
                null,
                List.of(),
                new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.NOWHERE),
                true,
                null,
                List.of());
    }

    private Digest build(RegisteredCluster cluster) {
        UUID id = cluster.getId();
        Instant now = Instant.now();
        List<ClusterNode> nodeRows = directory.nodes(id);
        ClusterReach reach = ClusterReach.of(nodeRows);
        ClusterHealth.Level level = ClusterHealth.Level.UNKNOWN;
        List<String> notes = List.of();
        int notesTruncated = 0;
        try {
            ClusterHealth health = clusterService.healthFor(id);
            level = health.level();
            notes = health.notes().stream().limit(MAX_NOTES).toList();
            notesTruncated = Math.max(0, health.notes().size() - MAX_NOTES);
        } catch (RuntimeException e) {
            log.debug("Health of cluster {} not judged: {}", id, e.toString());
        }
        List<SubscriptionView> rows = aggregator.rollUp(id);
        List<ConsumerHealth> verdicts = verdicts(id, rows);
        Map<String, SubscriptionStanding> standings = verdicts.stream()
                .collect(Collectors.toMap(ConsumerHealth::subscriptionId, EstateDigests::standing, (a, _) -> a));
        List<SubscriptionRow> slim = rows.stream()
                .map(v -> new SubscriptionRow(
                        v.id(),
                        v.name(),
                        v.destination(),
                        v.destinationName(),
                        v.kindLabel().singular(),
                        v.backlog(),
                        v.totalConsumerCount(),
                        v.totalDeliveringCount(),
                        v.kind(),
                        standings.get(v.id())))
                .toList();
        Instant asOf = rows.stream()
                .flatMap(v -> v.perNode().stream())
                .map(SubscriptionNodeCell::lastSeenAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        Duration staleAfter = cadence.staleAfter();
        boolean stale = asOf != null && asOf.isBefore(now.minus(staleAfter));
        boolean emptyIsKnown = rows.isEmpty()
                && reach.state() != ClusterReach.ReachState.NEVER_CONTACTED
                && cluster.getCreatedAt() != null
                && cluster.getCreatedAt().isBefore(now.minus(staleAfter));
        boolean reportsAdded = kinds.reports(id, ENQUEUED);
        boolean reportsAcknowledged = kinds.reports(id, ACKNOWLEDGED);
        List<StalledRow> stalled = verdicts.stream()
                .filter(h -> (h.verdict() == Verdict.STALLED || h.verdict() == Verdict.NO_CONSUMERS)
                        && h.depth() != null
                        && h.depth() > 0)
                .map(EstateDigests::stalledRow)
                .toList();
        return new Digest(
                id,
                cluster.getName(),
                kinds.systemOf(id),
                hierarchy.environmentOf(id),
                now,
                null,
                level,
                notes.isEmpty() ? null : notes.getFirst(),
                notes,
                notesTruncated,
                sinceOf(id, level, reach.state(), now),
                reach,
                slim,
                asOf,
                stale,
                emptyIsKnown,
                reportsAdded,
                kinds.reports(id, IN_FLIGHT),
                reportsAdded ? hour(id, ENQUEUED, now) : null,
                stalled,
                deadLetters.of(id),
                reportsAcknowledged,
                reportsAcknowledged ? hour(id, ACKNOWLEDGED, now) : null,
                nodeWatch.observe(id, nodeRows, now));
    }

    /** The cluster's last hour of a counter, or null when it could not be read. */
    private List<Bucket> hour(UUID id, String metric, Instant now) {
        try {
            return samples.rateSeries(id, metric, null, now.minus(RATE_WINDOW), now, RATE_STEP);
        } catch (RuntimeException e) {
            log.debug("Rate {} of cluster {} not read: {}", metric, id, e.toString());
            return null;
        }
    }

    /** Every subscription's verdict; empty when consumer health is off or could not judge. */
    private List<ConsumerHealth> verdicts(UUID id, List<SubscriptionView> rows) {
        try {
            ConsumerHealthService service = consumerHealth.getIfAvailable();
            return service == null ? List.of() : service.judged(id, rows);
        } catch (RuntimeException e) {
            log.debug("Verdicts of cluster {} not judged: {}", id, e.toString());
            return List.of();
        }
    }

    private static SubscriptionStanding standing(ConsumerHealth h) {
        return new SubscriptionStanding(
                h.verdict().name(),
                h.cause(),
                h.paused(),
                h.addRate(),
                h.ackRate(),
                h.netRate() != null ? h.netRate() : h.depthSlopePerSecond(),
                h.drainEta() == null ? null : h.drainEta().toSeconds(),
                h.holds(),
                h.newDeadLetters(),
                h.newDeadLetters() == null ? null : h.newDeadLettersAtLeast());
    }

    private static StalledRow stalledRow(ConsumerHealth h) {
        return new StalledRow(h.subscriptionId(), h.subscription(), h.verdict(), h.cause(), h.depth(), h.consumers());
    }
}
