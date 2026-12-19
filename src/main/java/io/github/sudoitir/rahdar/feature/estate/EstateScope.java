package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ClusterFiringCountView;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Which clusters the estate reads for a caller: those they may see, ranked worst first, and the 200 that most need
 * attention kept (ADR-0245). The overview and the series share it, so a chart sums the clusters the page lists. A
 * critical cluster is never cut for being named late in the alphabet. The ranking and the cut read only what is cheap:
 * the stored node rows, the stored health level and the firing counts. A full digest is built for the clusters that are
 * listed and for no other, so the cap bounds the work; a cluster past the cut is counted from those cheap inputs.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EstateScope {

    /** The most clusters the estate lists. */
    public static final int MAX_CLUSTERS = 200;

    /** How many reads run at once when the database pool size is not known. */
    static final int FALLBACK_PARALLELISM = 4;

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
     * What is known of a cluster without reading its cache: enough to count it in a total and to rank it.
     *
     * @param reach what its stored node rows add up to
     * @param health its stored health level
     * @param readable whether its digest could be built; true for a cluster whose digest was not built, which is not
     *     known to be unreadable
     */
    public record Standing(
            UUID clusterId, String name, ClusterReach reach, ClusterHealth.Level health, boolean readable) {

        static Standing of(Digest d) {
            return new Standing(d.clusterId(), d.name(), d.reach(), d.health(), d.readable());
        }
    }

    /**
     * What a caller reads of the estate.
     *
     * @param visible every cluster the caller may see: the shown ones first, in the order they are listed, then the
     *     cut ones, worst first
     * @param shown the digests of the first {@link #MAX_CLUSTERS} of them
     * @param firing the open firing alerts
     */
    public record Scope(List<Standing> visible, List<Digest> shown, Firing firing) {

        /** The visible clusters that are not listed. */
        public List<Standing> cut() {
            return visible.subList(shown.size(), visible.size());
        }
    }

    private final ClusterDirectory directory;
    private final EstateDigests digests;
    private final PermissionResolver permissions;
    private final ObjectProvider<AlertService> alerts;
    private final ClusterService clusters;

    /** The database pool's size, so the reads that go to it never take all of it. */
    @Value("${spring.datasource.hikari.maximum-pool-size:0}")
    private int poolSize;

    /** A cluster's standing and when it is read again. Caller-independent, so every request shares it. */
    private record Light(RegisteredCluster cluster, Standing standing, long freshUntil) {}

    private final ConcurrentMap<UUID, Light> lights = new ConcurrentHashMap<>();

    /**
     * The caller's scope: their visible clusters ranked worst first from their cheap standing, and a digest built for
     * each of the {@link #MAX_CLUSTERS} listed. The listed ones are then ranked again on their digests, which also
     * know staleness.
     */
    public Scope scope() {
        List<RegisteredCluster> registered = directory.clusters();
        List<UUID> ids = registered.stream().map(RegisteredCluster::getId).toList();
        digests.retainOnly(ids);
        lights.keySet().retainAll(ids);
        List<RegisteredCluster> visible = registered.stream()
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .toList();
        Firing firing = firing();
        List<Light> ranked = standings(visible).stream()
                .sorted(Comparator.comparingInt((Light l) -> rank(
                                l.standing().reach().state(),
                                l.standing().health(),
                                false,
                                true,
                                firing.byCluster().getOrDefault(l.standing().clusterId(), 0)))
                        .thenComparing(l -> l.standing().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
        int shownCount = Math.min(MAX_CLUSTERS, ranked.size());
        List<Digest> shown =
                rank(inParallel(ranked.subList(0, shownCount), l -> digests.of(l.cluster())), firing.byCluster());
        List<Standing> all = new ArrayList<>(shown.stream().map(Standing::of).toList());
        ranked.subList(shownCount, ranked.size()).forEach(l -> all.add(l.standing()));
        return new Scope(all, shown, firing);
    }

    /** One cluster's digest and the firing counts the caller may read, for the per-cluster read. */
    record One(Digest digest, Firing firing) {}

    /** The digest of one cluster, whether or not the caller may see it: the caller checks that first. */
    One one(UUID clusterId) {
        RegisteredCluster cluster =
                directory.cluster(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        return new One(digests.of(cluster), firing());
    }

    /** The standing of each cluster, read now when it was not read within {@link EstateDigests#TTL}. */
    private List<Light> standings(List<RegisteredCluster> visible) {
        long now = System.nanoTime();
        Map<UUID, Light> current = new HashMap<>();
        List<RegisteredCluster> due = new ArrayList<>();
        for (RegisteredCluster c : visible) {
            Light held = lights.get(c.getId());
            if (held != null && held.freshUntil() > now) {
                current.put(c.getId(), held);
            } else {
                due.add(c);
            }
        }
        if (!due.isEmpty()) {
            Map<UUID, List<ClusterNode>> nodes =
                    directory.allNodes().stream().collect(Collectors.groupingBy(ClusterNode::getClusterId));
            long freshUntil = now + EstateDigests.TTL.toNanos();
            for (Light light : inParallel(
                    due, c -> new Light(c, standing(c, nodes.getOrDefault(c.getId(), List.of())), freshUntil))) {
                lights.put(light.cluster().getId(), light);
                current.put(light.cluster().getId(), light);
            }
        }
        return visible.stream().map(c -> current.get(c.getId())).toList();
    }

    private Standing standing(RegisteredCluster cluster, List<ClusterNode> nodes) {
        ClusterHealth.Level level = ClusterHealth.Level.UNKNOWN;
        try {
            level = clusters.healthFor(cluster.getId()).level();
        } catch (RuntimeException e) {
            log.debug("Health of cluster {} not judged: {}", cluster.getId(), e.toString());
        }
        return new Standing(cluster.getId(), cluster.getName(), ClusterReach.of(nodes), level, true);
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
        return rank(d.reach().state(), d.health(), d.stale(), d.readable(), firing);
    }

    private static int rank(
            ClusterReach.ReachState reach, ClusterHealth.Level health, boolean stale, boolean readable, int firing) {
        if (reach == ClusterReach.ReachState.UNREACHABLE || health == ClusterHealth.Level.CRITICAL) {
            return 1;
        }
        if (health == ClusterHealth.Level.DEGRADED
                || health == ClusterHealth.Level.UNKNOWN
                || reach == ClusterReach.ReachState.PARTIAL) {
            return 2;
        }
        if (stale || reach == ClusterReach.ReachState.NEVER_CONTACTED || !readable) {
            return 3;
        }
        return firing > 0 ? 4 : 5;
    }

    /** Reads each item side by side, at most {@link #parallelism} at once, so the estate never takes the database pool. */
    private <T, R> List<R> inParallel(List<T> items, Function<T, R> read) {
        if (items.size() <= 1) {
            return items.stream().map(read).toList();
        }
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Semaphore turns = new Semaphore(parallelism());
            List<CompletableFuture<R>> futures = items.stream()
                    .map(i -> CompletableFuture.supplyAsync(() -> turn(i, read, turns), pool))
                    .toList();
            return futures.stream().map(CompletableFuture::join).toList();
        }
    }

    /** Half the database pool, so a request that is not the estate still finds a connection. */
    int parallelism() {
        return poolSize > 0 ? Math.max(2, poolSize / 2) : FALLBACK_PARALLELISM;
    }

    private static <T, R> R turn(T item, Function<T, R> read, Semaphore turns) {
        turns.acquireUninterruptibly();
        try {
            return read.apply(item);
        } finally {
            turns.release();
        }
    }

    Firing firing() {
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
