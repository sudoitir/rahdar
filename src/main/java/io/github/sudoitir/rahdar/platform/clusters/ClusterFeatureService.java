package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureRegistry;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Found;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureStore.Look;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureStore.Stored;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.FeatureEntryView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeReach;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * What each cluster can do, assessed once and read everywhere (ADR-0258).
 *
 * <p>The replica that owns a cluster assesses it: every {@link #PERIOD} while its scrape runs, and at once when its
 * duty is acquired, when its connection, nodes or write evidence change, and when a replica says so. The result is
 * stored, so every replica answers a read from one row, and a page view never calls a broker.
 *
 * <p>Two rules keep the console from flickering. A periodic assessment that finds a feature less capable than the
 * stored ledger holds that finding back until the next one agrees; an event (a refusal, an edit, a release change)
 * applies at once, and so does anything that makes a feature more capable. An assessment that cannot reach the cluster
 * keeps what was stored and marks it stale; it never turns what is known into unknown.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ClusterFeatureService {

    /** How often a periodic assessment runs for a cluster. */
    static final Duration PERIOD = Duration.ofSeconds(60);

    /**
     * How long a feature that is missing for a release waits before the brokers are asked again what they serve. A broker
     * upgraded in place is otherwise never seen again, because a connection keeps what its brokers first answered
     * (ADR-0267).
     */
    static final Duration REREAD_AFTER = Duration.ofMinutes(10);

    /**
     * How often a cluster is asked what its lists leave out for the account (ADR-0303). Not every minute, because a
     * broker logs what it refuses.
     */
    static final Duration LOOK_EVERY = Duration.ofMinutes(10);

    /** How often the brokers are asked again because someone asked for it. */
    static final Duration CHECK_EVERY = Duration.ofSeconds(10);

    /** How long a check someone asked for waits for its answer, in steps; an answer later than this reaches the stream. */
    private static final Duration CHECK_STEP = Duration.ofMillis(200);

    private static final int CHECK_STEPS = 40;

    /** The stream topic a viewer is told on when a cluster's ledger changes. */
    public static final String TOPIC = "features";

    /** Tells every replica to have its connection to a cluster read the brokers again. */
    static final String REREAD = "broker-reread";

    /** Why an assessment runs. */
    public enum Cause {
        PERIODIC,
        EVENT
    }

    /**
     * A cluster's features.
     *
     * @param assessedAt when the owner last reached the cluster; null while {@code pending}
     * @param stale the last attempt could not reach the cluster, so the entries are older than they look
     * @param pending no assessment has been stored yet: the entries are what is known without asking a broker
     */
    public record Ledger(long revision, Instant assessedAt, boolean stale, boolean pending, List<Entry> entries) {

        public Optional<Entry> entry(String id) {
            return entries.stream().filter(e -> e.id().equals(id)).findFirst();
        }
    }

    private final FeatureRegistry registry;
    private final ClusterFeatureStore store;
    private final FeatureFactsReader facts;
    private final ClusterOwnership ownership;
    private final CapabilityAssessments assessments;
    private final SseHub hub;
    private final RahdarBus bus;
    private final SystemExtensions extensions;
    private final Clock clock;

    private final Map<UUID, Instant> lastRun = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, FeatureState>> held = new ConcurrentHashMap<>();
    private final Map<UUID, Instant> lastReread = new ConcurrentHashMap<>();
    private final Map<UUID, Instant> lastLook = new ConcurrentHashMap<>();
    private final Set<UUID> running = ConcurrentHashMap.newKeySet();
    /** Clusters that had an event while a pass was running, so one more pass follows it. */
    private final Set<UUID> again = ConcurrentHashMap.newKeySet();

    /** Every cluster feature the enabled modules declare. */
    List<ClusterFeatureDef> definitions() {
        return registry.enabled().stream()
                .flatMap(d -> d.clusterFeatures().stream())
                .toList();
    }

    /** The cluster's ledger: the stored one, or, before the first assessment, what is known without a broker. */
    public Ledger current(UUID clusterId) {
        Optional<Stored> stored = store.load(clusterId);
        if (stored.isPresent()) {
            Stored s = stored.get();
            return new Ledger(s.revision(), s.assessedAt(), s.stale(), false, s.entries());
        }
        List<Entry> entries = FeatureLedger.evaluate(definitions(), facts.quiet(clusterId));
        return new Ledger(store.revisionOf(entries), null, false, true, entries);
    }

    /**
     * What a cluster would be able to do once registered, from what a check of its connection found: the verdicts of
     * the feature ledger over those facts. Nothing is stored and no broker is asked.
     */
    public List<FeatureEntryView> preview(String system, List<AccessFinding> assessments, List<NodeReach> nodes) {
        return ClusterFeatureViews.entries(
                FeatureLedger.evaluate(definitions(), facts.preview(system, assessments, nodes)));
    }

    /**
     * Refuses a request that acts through a feature the cluster cannot do: 409 with the reason when it is unavailable,
     * not found when it cannot exist on the system. Unknown passes, and so does a feature nobody declared. A feature the
     * broker refused the account passes too: the broker has the last word, and the first success after a grant ends the
     * refusal (ADR-0294).
     */
    public void require(UUID clusterId, String featureId) {
        require(clusterId, featureId, true);
    }

    /**
     * As {@link #require(UUID, String)}; a caller who may not see the cluster's details ({@code detailed} false) is told
     * that the feature is unavailable, without the reason, which is what the ledger shows such a caller too.
     */
    public void require(UUID clusterId, String featureId, boolean detailed) {
        Optional<Entry> entry;
        try {
            entry = current(clusterId).entry(featureId);
        } catch (RuntimeException e) {
            // What the cluster can do could not be read: the request is not refused for it. The broker has the last
            // word.
            log.debug("The feature {} of cluster {} could not be checked: {}", featureId, clusterId, e.toString());
            return;
        }
        if (entry.isEmpty()) {
            return;
        }
        Entry e = entry.get();
        if (e.state() == FeatureState.NOT_APPLICABLE) {
            throw new NotFoundException(e.label(), clusterId);
        }
        if (e.state() == FeatureState.UNAVAILABLE) {
            throw new ConflictException(
                    ClustersProblems.FEATURE_UNAVAILABLE,
                    e.label() + " is not available on this cluster." + (detailed ? " " + e.reason() : ""));
        }
    }

    /**
     * Checks the cluster anew because someone changed something on the broker: what it refused is forgotten, every
     * replica reads the brokers again, and the owner assesses at once. Waits a moment for that assessment, and says
     * whether the brokers answered it. Requests within {@link #CHECK_EVERY} of each other ask the brokers once, and the
     * later ones say what came of the first.
     */
    public boolean check(UUID clusterId) {
        Ledger before = current(clusterId);
        Instant now = clock.instant();
        boolean mine = store.claimCheck(clusterId, now, now.minus(CHECK_EVERY));
        if (mine) {
            bus.publish(new ReplicaSignal(REREAD, clusterId.toString()));
        }
        facts.forgetRefusals(clusterId);
        if (!mine) {
            Ledger last = current(clusterId);
            return !last.stale()
                    && last.assessedAt() != null
                    && last.assessedAt().isAfter(now.minus(CHECK_EVERY));
        }
        // After the signal above on the same bus, so each replica has let go of what its brokers first answered.
        bus.publish(new ReplicaSignal(CapabilityAssessments.SIGNAL, clusterId.toString()));
        Ledger after = current(clusterId);
        for (int i = 0; i < CHECK_STEPS && !assessedSince(before, after); i++) {
            try {
                Thread.sleep(CHECK_STEP);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return false;
            }
            after = current(clusterId);
        }
        return !after.stale() && assessedSince(before, after);
    }

    private static boolean assessedSince(Ledger before, Ledger after) {
        return after.stale() != before.stale() || !Objects.equals(after.assessedAt(), before.assessedAt());
    }

    /** Runs a periodic assessment when this replica owns the cluster and the last one is older than {@link #PERIOD}. */
    public void tick(UUID clusterId) {
        Instant last = lastRun.get(clusterId);
        if (last == null || clock.instant().isAfter(last.plus(PERIOD))) {
            assess(clusterId, Cause.PERIODIC);
        }
    }

    /** Assesses the cluster and stores the result, if this replica owns it and no other pass is running. */
    public void assess(UUID clusterId, Cause cause) {
        if (!ownership.owns(clusterId)) {
            return;
        }
        if (!running.add(clusterId)) {
            // An assessment is under way, and what it reads may predate this event: run once more when it ends.
            if (cause != Cause.PERIODIC) {
                again.add(clusterId);
            }
            return;
        }
        try {
            lastRun.put(clusterId, clock.instant());
            FeatureFactsReader.Read read = facts.live(clusterId);
            Optional<Stored> before = store.load(clusterId);
            if (!read.reached() && before.isPresent()) {
                if (store.markStale(clusterId)) {
                    hub.publish(clusterId, TOPIC);
                }
                return;
            }
            List<Entry> next = FeatureLedger.evaluate(definitions(), read.facts());
            List<Entry> applied =
                    before.isPresent() ? settle(clusterId, before.get().entries(), next, cause) : next;
            boolean changed = store.save(
                    clusterId, applied, read.reached() ? look(clusterId, cause) : Optional.empty(), clock.instant());
            if (!read.reached()) {
                store.markStale(clusterId);
            }
            if (changed) {
                hub.publish(clusterId, TOPIC);
            }
            if (cause == Cause.PERIODIC && read.reached()) {
                rereadWhileAReleaseIsMissing(clusterId, applied);
            }
        } catch (RuntimeException e) {
            log.warn("The feature ledger of cluster {} could not be assessed: {}", clusterId, e.toString());
            markStaleIfPossible(clusterId);
        } finally {
            running.remove(clusterId);
            if (again.remove(clusterId)) {
                assess(clusterId, Cause.EVENT);
            }
        }
    }

    /**
     * What the brokers leave out of the cluster's lists, when it is time to ask or something changed. Empty when they
     * were not asked or did not answer: the last answer stands, and the next assessment asks again. So it is for a node
     * that did not answer while others did.
     */
    private Optional<Look> look(UUID clusterId, Cause cause) {
        Instant now = clock.instant();
        Instant last = lastLook.get(clusterId);
        if (cause == Cause.PERIODIC && last != null && now.isBefore(last.plus(LOOK_EVERY))) {
            return Optional.empty();
        }
        Optional<ListVisibility> visibility = extensions.forCluster(clusterId, ListVisibility.class);
        if (visibility.isEmpty()) {
            return Optional.empty();
        }
        // Read first: an edit of the account meanwhile makes the answer count for nobody, and has its own assessment.
        String account = store.account(clusterId);
        try {
            Found found = visibility.get().find(clusterId);
            if (found.silent().isEmpty()) {
                lastLook.put(clusterId, now);
                return Optional.of(new Look(account, found.hidden()));
            }
            lastLook.remove(clusterId);
            List<Hidden> hidden = new ArrayList<>(found.hidden());
            store.gaps(clusterId).stream()
                    .filter(h -> h.node() != null && found.silent().contains(h.node()))
                    .forEach(hidden::add);
            return Optional.of(new Look(account, hidden));
        } catch (RuntimeException e) {
            lastLook.remove(clusterId);
            log.debug("What the lists of cluster {} leave out could not be established: {}", clusterId, e.toString());
            return Optional.empty();
        }
    }

    /** The database may be what failed, and an assessment runs on a thread where nothing catches what it throws. */
    private void markStaleIfPossible(UUID clusterId) {
        try {
            if (store.markStale(clusterId)) {
                hub.publish(clusterId, TOPIC);
            }
        } catch (RuntimeException e) {
            log.warn("The feature ledger of cluster {} could not be marked stale: {}", clusterId, e.toString());
        }
    }

    /**
     * While some feature is missing for a release, the brokers are asked again what they serve, at most once every
     * {@link #REREAD_AFTER}, so that an upgrade is seen without registering the cluster again. A cluster with nothing that
     * an upgrade could light up is never asked again, and the first sighting only starts the clock.
     */
    private void rereadWhileAReleaseIsMissing(UUID clusterId, List<Entry> entries) {
        boolean missing = entries.stream()
                .anyMatch(e -> (e.state() == FeatureState.UNAVAILABLE || e.state() == FeatureState.UNKNOWN)
                        && e.remedy() != null
                        && e.remedy().kind() == RemedyKind.VERSION);
        if (!missing) {
            lastReread.remove(clusterId);
            return;
        }
        Instant now = clock.instant();
        Instant last = lastReread.putIfAbsent(clusterId, now);
        if (last != null && Duration.between(last, now).compareTo(REREAD_AFTER) >= 0) {
            lastReread.put(clusterId, now);
            // Every replica holds a connection of its own that keeps what its brokers first answered.
            bus.publish(new ReplicaSignal(REREAD, clusterId.toString()));
        }
    }

    /**
     * A periodic assessment that finds a feature less capable holds it back until the next one finds the same; an event
     * and anything more capable apply at once.
     */
    private List<Entry> settle(UUID clusterId, List<Entry> before, List<Entry> next, Cause cause) {
        Map<String, Entry> was = new HashMap<>();
        before.forEach(e -> was.put(e.id(), e));
        Map<String, FeatureState> holds = held.computeIfAbsent(clusterId, id -> new ConcurrentHashMap<>());
        List<Entry> out = new ArrayList<>();
        for (Entry n : next) {
            Entry p = was.get(n.id());
            if (cause == Cause.PERIODIC && p != null && rank(n.state()) < rank(p.state())) {
                if (holds.get(n.id()) == n.state()) {
                    holds.remove(n.id());
                    out.add(n);
                } else {
                    holds.put(n.id(), n.state());
                    out.add(p);
                }
            } else {
                holds.remove(n.id());
                out.add(n);
            }
        }
        return out;
    }

    private static int rank(FeatureState state) {
        return switch (state) {
            case AVAILABLE -> 3;
            case UNKNOWN -> 2;
            case REFUSED, UNAVAILABLE, NOT_APPLICABLE -> 1;
        };
    }

    /** The owner found a feature missing for a release: this replica's connection asks its brokers again. */
    @EventListener(condition = "#signal.kind() == 'broker-reread'")
    void onReread(ReplicaSignal signal) {
        facts.rereadBrokers(UUID.fromString(signal.key()));
    }

    @EventListener
    void onDutyAcquired(ClusterDutyAcquired acquired) {
        Thread.startVirtualThread(() -> assess(acquired.clusterId(), Cause.EVENT));
    }

    /** What a cluster can do may have changed: its connection, nodes or write evidence were edited. */
    @EventListener(condition = "#signal.kind() == 'capability-assessment'")
    void onChanged(ReplicaSignal signal) {
        UUID clusterId = UUID.fromString(signal.key());
        Thread.startVirtualThread(() -> {
            assessments.drop(clusterId);
            assess(clusterId, Cause.EVENT);
        });
    }

    @EventListener
    void onDutyReleased(ClusterDutyReleased released) {
        lastRun.remove(released.clusterId());
        lastReread.remove(released.clusterId());
        lastLook.remove(released.clusterId());
        held.remove(released.clusterId());
    }
}
