package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ClusterFiringCountView;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Which clusters the estate reads for a caller: those they may see, ranked worst first, and the 200 that most need
 * attention kept (ADR-0242). The overview and the series share it, so a chart sums the clusters the page lists. A
 * cluster cut ranks healthy, and a critical cluster is never cut for being named late in the alphabet.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EstateScope {

    /** The most clusters the estate lists. */
    public static final int MAX_CLUSTERS = 200;

    /** How many digests are built at once, so the estate never takes the whole database pool. */
    static final int DIGEST_PARALLELISM = 4;

    /**
     * The open firing alerts the caller may read.
     *
     * @param byCluster each cluster's count
     * @param since when each cluster's earliest open firing started, where the caller sees them all
     * @param installation the installation's own count, or null when the caller may not read them
     * @param installationSince when the earliest of those started
     * @param off whether alerting is turned off in this installation
     * @param failed whether the counts could not be read
     */
    public record Firing(
            Map<UUID, Integer> byCluster,
            Map<UUID, Instant> since,
            Integer installation,
            Instant installationSince,
            boolean off,
            boolean failed) {

        static Firing disabled() {
            return new Firing(Map.of(), Map.of(), null, null, true, false);
        }

        static Firing unread() {
            return new Firing(Map.of(), Map.of(), null, null, false, true);
        }
    }

    /**
     * What a caller reads of the estate.
     *
     * @param visible the digest of every cluster the caller may see, worst first
     * @param shown the first {@link #MAX_CLUSTERS} of them
     * @param firing the open firing alerts
     */
    public record Scope(List<Digest> visible, List<Digest> shown, Firing firing) {

        /** The visible clusters that are not listed. */
        public List<Digest> cut() {
            return visible.subList(shown.size(), visible.size());
        }
    }

    private final ClusterDirectory directory;
    private final EstateDigests digests;
    private final PermissionResolver permissions;
    private final ObjectProvider<AlertService> alerts;

    /** The caller's scope: their visible clusters' digests, ranked worst first. */
    public Scope scope() {
        List<RegisteredCluster> registered = directory.clusters();
        digests.retainOnly(registered.stream().map(RegisteredCluster::getId).toList());
        List<RegisteredCluster> visible = registered.stream()
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .toList();
        Firing firing = firing();
        List<Digest> ranked = rank(digestsOf(visible), firing.byCluster());
        return new Scope(ranked, ranked.subList(0, Math.min(MAX_CLUSTERS, ranked.size())), firing);
    }

    /**
     * Worst first: unreachable or critical; degraded, unknown or partly reachable; stale or never contacted; firing
     * alerts; healthy. Within a rank, by name.
     */
    static List<Digest> rank(List<Digest> all, Map<UUID, Integer> firing) {
        return all.stream()
                .sorted(Comparator.comparingInt((Digest d) -> rank(d, firing.getOrDefault(d.clusterId(), 0)))
                        .thenComparing(Digest::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    static int rank(Digest d, int firing) {
        ClusterReach.ReachState reach = d.reach().state();
        ClusterHealth.Level health = d.health();
        if (reach == ClusterReach.ReachState.UNREACHABLE || health == ClusterHealth.Level.CRITICAL) {
            return 1;
        }
        if (health == ClusterHealth.Level.DEGRADED
                || health == ClusterHealth.Level.UNKNOWN
                || reach == ClusterReach.ReachState.PARTIAL) {
            return 2;
        }
        if (d.stale() || reach == ClusterReach.ReachState.NEVER_CONTACTED || !d.readable()) {
            return 3;
        }
        return firing > 0 ? 4 : 5;
    }

    /** The digests of these clusters, built side by side when they are not yet kept. */
    private List<Digest> digestsOf(List<RegisteredCluster> clusters) {
        if (clusters.size() <= 1) {
            return clusters.stream().map(digests::of).toList();
        }
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Semaphore turns = new Semaphore(DIGEST_PARALLELISM);
            List<CompletableFuture<Digest>> futures = clusters.stream()
                    .map(c -> CompletableFuture.supplyAsync(() -> built(c, turns), pool))
                    .toList();
            return futures.stream().map(CompletableFuture::join).toList();
        }
    }

    /** One digest, built when a turn is free: a read of 200 clusters never holds the database pool. */
    private Digest built(RegisteredCluster cluster, Semaphore turns) {
        turns.acquireUninterruptibly();
        try {
            return digests.of(cluster);
        } finally {
            turns.release();
        }
    }

    private Firing firing() {
        AlertService service = alerts.getIfAvailable();
        if (service == null) {
            return Firing.disabled();
        }
        try {
            Map<UUID, Integer> counts = new HashMap<>();
            Map<UUID, Instant> since = new HashMap<>();
            Integer installation = null;
            Instant installationSince = null;
            for (ClusterFiringCountView c : service.firingCounts()) {
                int count = (int) Math.min(Integer.MAX_VALUE, c.firing());
                if (c.clusterId() == null) {
                    installation = count;
                    installationSince = c.since();
                } else {
                    counts.merge(c.clusterId(), count, Integer::sum);
                    if (c.since() != null) {
                        since.put(c.clusterId(), c.since());
                    }
                }
            }
            return new Firing(counts, since, installation, installationSince, false, false);
        } catch (RuntimeException e) {
            log.warn("Firing alerts could not be counted: {}", e.toString());
            return Firing.unread();
        }
    }
}
