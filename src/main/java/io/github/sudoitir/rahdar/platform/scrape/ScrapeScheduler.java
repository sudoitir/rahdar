package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerNotifications;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.ClusterScrape;
import io.github.sudoitir.rahdar.platform.broker.NodeEndpoint;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDutyAcquired;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDutyReleased;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterOwnership;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.NodeStateRecorder;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.event.EventListener;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;

/**
 * The tiered scrape scheduler (ADR-0015). Retires {@code HaRefreshTask}.
 *
 * <ul>
 *   <li><b>Tier A</b> (~5s): one HA-attribute read per manageable node, each on its own
 *       so a stalled node delays only itself, then a per-cluster split-brain corroboration
 *       pass. It is the only tier that decides whether a node is reachable.
 *   <li><b>Tier B</b> (~15s): the first {@code listQueues} page per node and the next few of the others in
 *       turn, so a node of up to a thousand queues is read whole and a larger one well before the full sweep.
 *   <li><b>Tier C</b> (~5m): every {@code listQueues} page per node, one after the
 *       other in the same tick, then reaping rows the sweep did not touch, so a
 *       node is fully known one tick after it is registered.
 *   <li><b>Discovery</b> (~1m): re-run topology discovery per cluster, so a broker that
 *       joined after registration appears without anyone asking (ADR-0119).
 * </ul>
 *
 * <p>Every tier: acquire a per-node permit, do the POST, parse, hand a plain
 * result to a short transaction. Per-node fan-out is on virtual threads so one
 * slow or unreachable broker never blocks its siblings or another cluster. A tier A
 * read that fails to reach the broker lands on {@code broker_node.last_error}; a failure
 * of any other job is logged and leaves the node's reachability as it was.
 */
// ponytail: tier B takes pages in turn. Artemis 2.44 sortColumn / GREATER_THAN both 500 with an NPE (Slice 0),
// so a broker-sorted "hot page" is not fetchable — tier C is the coverage guarantee, tier B is best-effort speed.
@Component
@DependsOn("settingsService")
@RequiredArgsConstructor
@Slf4j
public class ScrapeScheduler implements DisposableBean {

    /**
     * How long a pass waits for the reads it started, all of them together. One still running then is left to finish on
     * its own and is not started again until it does. To wait longer would put off the next pass for every cluster.
     */
    private static final Duration PASS_GRACE = Duration.ofSeconds(1);

    /** How long one read of a cluster may take before a later pass reports it. */
    static final Duration READ_LIMIT = Duration.ofSeconds(10);

    /** The same for a sweep and for discovery, which read every page. */
    static final Duration SWEEP_LIMIT = Duration.ofMinutes(1);

    /**
     * How long any read or probe may run at all before it is interrupted. A request has a time limit until its answer
     * begins, not until it ends, so a broker that dies half way through one would hold its cluster for ever.
     */
    static final Duration STUCK_LIMIT = Duration.ofMinutes(5);

    /** The kind of the read that says whether a cluster read as a whole answers. */
    private static final String NODES = "nodes";

    private static final String SCRAPE_TASK_FAILED = "Scrape task failed unexpectedly: {}";

    /** Why each node's job last failed, by cluster, node and job, so a node that keeps failing the same way is logged once. */
    private final Map<String, String> lastFailures = new ConcurrentHashMap<>();

    /** The tier A probes running on this replica, by node. */
    private final Map<UUID, Running> probesInFlight = new ConcurrentHashMap<>();

    /** A test shortens it. */
    Duration readLimit = READ_LIMIT;

    /** A test shortens it. */
    Duration stuckLimit = STUCK_LIMIT;

    /** The reads running on this replica, by cluster and kind, so a slow one is never started twice. */
    private final Map<String, Running> readsInFlight = new ConcurrentHashMap<>();

    /** A read or a probe on its way. */
    private static final class Running {
        private final long startedNanos = System.nanoTime();
        private final AtomicBoolean reported = new AtomicBoolean();
        private final AtomicReference<Future<?>> work = new AtomicReference<>();

        boolean longerThan(Duration limit) {
            return System.nanoTime() - startedNanos > limit.toNanos();
        }

        /** Interrupts it when it has run for so long that it cannot be expected to end. */
        void endIfStuck(Duration limit) {
            Future<?> running = work.get();
            if (running != null && longerThan(limit)) {
                running.cancel(true);
            }
        }
    }

    /** Where every read runs: one virtual thread each, so a stalled node holds nothing but its own. */
    private final ExecutorService probes = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * How many of the reads use the database at once. Clusters are read side by side, so without it a hundred of them
     * would queue for every connection at the same moment, ahead of the requests of people. First come, first served, so
     * no cluster waits for ever.
     */
    private final Semaphore database = new Semaphore(4, true);

    /** Discovery can wait its turn, and all clusters at once would crowd out what cannot. */
    private final Semaphore discovering = new Semaphore(8, true);

    private static final int PAGE_SIZE = 200;

    /** How many pages after the first a tier B read takes, going on where the last one stopped. */
    private static final int ROTATING_PAGES = 4;

    /** By cluster and node, the page the next tier B read goes on from; none when it starts from the second again. */
    private final Map<String, String> resumeAt = new ConcurrentHashMap<>();

    private final SettingsService settings;
    private final ClusterDirectory clusters;
    private final ClusterOwnership ownership;
    private final ClusterService clusterService;
    private final BrokerGateway gateway;
    private final ScrapeCycle scrapeCycle;
    private final NodeStateRecorder persist;
    private final QueueSnapshotUpsert upsert;
    private final MetricSampleWriter metrics;
    private final StreamSignals streamSignals;
    private final BrokerNotifications notifications;
    private final ApplicationEventPublisher eventPublisher;
    private final List<ClusterScrape> systemScrapes;
    private final BrokerSystems systems;
    private final DiscoveryReads discoveryReads;
    private final MeterRegistry meters;

    private record QueuesPage(List<QueueRow> rows, Optional<String> next) {}

    // ---- tiers -------------------------------------------------------------

    /** The probes' threads are not a bean's, so nothing else ends them when the context closes. */
    @Override
    public void destroy() {
        probes.shutdownNow();
    }

    /**
     * Every tier visits the clusters this replica owns, side by side: a cluster that does not answer holds none of
     * the others, and a pass waits for all of them together, once.
     */
    public void tierA() {
        List<Future<?>> reads = new ArrayList<>();
        clusters.owned().forEach(cluster -> reads.add(probes.submit(() -> tierA(cluster.getId()))));
        await(reads);
    }

    /**
     * One tier A pass for one cluster. Each node is probed on its own and never twice at once, so a
     * node that stalls is skipped until it answers while its siblings are probed every pass. The
     * pass waits only {@link #PASS_GRACE} for its probes; the cycle is judged by the last of its
     * probes to finish, so a slow node's reading is part of it. Taking a cluster over runs a pass
     * at once, which can overlap the scheduled one.
     */
    private void tierA(UUID clusterId) {
        List<Future<?>> reads = new ArrayList<>();
        startTierA(clusterId, reads);
        await(reads);
    }

    private void startTierA(UUID clusterId, List<Future<?>> reads) {
        long cycle = scrapeCycle.next(clusterId);
        Optional<ClusterScrape> own = systemScrape(clusterId);
        if (own.isPresent()) {
            startRead(
                    clusterId,
                    NODES,
                    () -> systemNodes(clusterId, own.get(), cycle),
                    () -> afterSystemNodes(clusterId),
                    readLimit,
                    reads);
            return;
        }
        Map<ClusterNode, Running> targets = new LinkedHashMap<>();
        for (ClusterNode node : manageableNodes(clusterId)) {
            Running running = new Running();
            Running last = probesInFlight.putIfAbsent(node.getId(), running);
            if (last == null) {
                targets.put(node, running);
            } else {
                last.endIfStuck(stuckLimit);
            }
        }
        if (targets.isEmpty()) {
            startRead(clusterId, NODES, () -> completeTierA(clusterId), readLimit, reads);
            return;
        }
        AtomicInteger pending = new AtomicInteger(targets.size());
        targets.forEach((node, running) -> {
            Future<?> probe = probes.submit(() -> {
                try {
                    runIsolated(node, "HA read", n -> probe(clusterId, n, cycle));
                } finally {
                    probesInFlight.remove(node.getId(), running);
                    if (pending.decrementAndGet() == 0) {
                        completeTierA(clusterId);
                    }
                }
            });
            running.work.set(probe);
            reads.add(probe);
        });
    }

    /** The scrape of the cluster's system, for a system that is not probed node by node. */
    private Optional<ClusterScrape> systemScrape(UUID clusterId) {
        String system = systems.idOf(clusterId);
        return systemScrapes.stream().filter(s -> s.system().equals(system)).findFirst();
    }

    /** The subscriptions of a cluster read as a whole, written as a sweep is: upserted, then the ones gone reaped. */
    private void systemSubscriptions(UUID clusterId, ClusterScrape scrape) {
        String key = clusterId + "/cluster/subscriptions";
        try {
            Instant start = inDatabase(upsert::now);
            ClusterScrape.Subscriptions read = scrape.subscriptions(clusterId);
            List<QueueRow> rows = read.rows();
            store(clusterId, rows);
            inDatabase(() -> {
                if (read.complete()) {
                    // By cluster, not by the nodes in the rows: one that lost its last subscription is in none of them.
                    upsert.reapStaleInCluster(clusterId, start);
                } else {
                    rows.stream().map(QueueRow::nodeId).distinct().forEach(node -> upsert.reapStale(node, start));
                }
            });
            lastFailures.remove(key);
        } catch (RuntimeException e) {
            String why = e.toString();
            if (!why.equals(lastFailures.put(key, why))) {
                log.warn("The subscription scrape of cluster {} failed: {}", clusterId, why);
            }
        }
    }

    /** A tier A pass for a system that reads its cluster as a whole: one read, then the same signals. */
    private void systemNodes(UUID clusterId, ClusterScrape scrape, long cycle) {
        String key = clusterId + "/cluster/nodes";
        try {
            scrape.nodes(clusterId, cycle);
            lastFailures.remove(key);
        } catch (RuntimeException e) {
            String why = e.toString();
            if (!why.equals(lastFailures.put(key, why))) {
                log.warn("The node scrape of cluster {} failed: {}", clusterId, why);
            }
        }
    }

    /** Not part of the read: what waits here for its turn does not mean that the brokers do not answer. */
    private void afterSystemNodes(UUID clusterId) {
        try {
            streamSignals.afterTierA(clusterId, inDatabase(() -> persist.endpoints(clusterId)));
        } catch (RuntimeException e) {
            log.warn("The changes of cluster {} were not announced: {}", clusterId, e.toString());
        }
        eventPublisher.publishEvent(new ScrapeTierCompleted(clusterId, ScrapeTierCompleted.Tier.A));
    }

    /** What follows once every probe of a cycle has finished: corroboration, stream signals and subscriptions. */
    private void completeTierA(UUID clusterId) {
        try {
            List<NodeEndpoint> endpoints = inDatabase(() -> persist.endpoints(clusterId));
            scrapeCycle.corroborate(clusterId, endpoints);
            streamSignals.afterTierA(clusterId, endpoints);
            // Follow failover: reconcile Core notification subscriptions against
            // who is live now. Never in a transaction, on this virtual-thread pool.
            notifications.reconcile(clusterId, endpoints);
            if (!ownership.owns(clusterId)) {
                // Ownership moved while this pass ran, after the release had already dropped its state.
                notifications.forget(clusterId);
            }
        } catch (RuntimeException e) {
            log.warn("Split-brain corroboration failed for cluster {}: {}", clusterId, e.toString());
        }
        eventPublisher.publishEvent(new ScrapeTierCompleted(clusterId, ScrapeTierCompleted.Tier.A));
    }

    private static void await(List<Future<?>> started) {
        long deadline = System.nanoTime() + PASS_GRACE.toNanos();
        for (Future<?> read : started) {
            try {
                read.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException _) {
                // Still running: it lands its own result when it answers.
            } catch (ExecutionException e) {
                log.warn(SCRAPE_TASK_FAILED, e.getCause() != null ? e.getCause() : e, e);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** A cluster just became this replica's: scrape it now, so its state and subscriptions do not wait a tick. */
    @EventListener
    void onDutyAcquired(ClusterDutyAcquired acquired) {
        Thread.startVirtualThread(() -> {
            try {
                tierA(acquired.clusterId());
                // The last owner may have stopped half way, and this replica's own next pass can be a whole interval
                // off.
                startSweep(acquired.clusterId(), new ArrayList<>());
                startDiscovery(acquired.clusterId(), new ArrayList<>());
            } catch (RuntimeException e) {
                log.warn(
                        "First scrape of cluster {} after taking it over failed: {}",
                        acquired.clusterId(),
                        e.toString());
            }
        });
    }

    /**
     * A cluster stopped being this replica's: drop what it holds for it, namely Core notification
     * subscriptions (the new owner subscribes, and two would insert every event twice), the scrape
     * cycle and its corroboration ratchet, and the stream signatures. It costs the new owner one
     * extra cycle, the same as a restart.
     */
    @EventListener
    void onDutyReleased(ClusterDutyReleased released) {
        UUID clusterId = released.clusterId();
        scrapeCycle.forget(clusterId);
        streamSignals.forget(clusterId);
        lastFailures.keySet().removeIf(key -> key.startsWith(clusterId + "/"));
        resumeAt.keySet().removeIf(key -> key.startsWith(clusterId + "/"));
        Thread.startVirtualThread(() -> notifications.forget(clusterId));
    }

    public void tierB() {
        List<Future<?>> reads = new ArrayList<>();
        for (RegisteredCluster cluster : clusters.owned()) {
            UUID clusterId = cluster.getId();
            // Every replica that scrapes a cluster keeps its kinds loaded, so what reads the cache without a
            // broker connection (the roll-up, the estate digest) has them (ADR-0238).
            startRead(clusterId, "kinds", () -> discoveryReads.warm(clusterId), readLimit, reads);
            startRead(clusterId, "subscriptions", () -> readSubscriptions(clusterId), readLimit, reads);
        }
        await(reads);
    }

    private void readSubscriptions(UUID clusterId) {
        Optional<ClusterScrape> own = systemScrape(clusterId);
        if (own.isPresent()) {
            systemSubscriptions(clusterId, own.get());
        } else {
            fanOut(manageableNodes(clusterId), "hot queue read", node -> scrapeHotQueues(clusterId, node));
        }
        completed(clusterId, ScrapeTierCompleted.Tier.B);
    }

    /** Says a tier is done, unless Rahdar is stopping or the cluster moved: then it was not read to the end. */
    private void completed(UUID clusterId, ScrapeTierCompleted.Tier tier) {
        if (!Thread.currentThread().isInterrupted() && ownership.owns(clusterId)) {
            eventPublisher.publishEvent(new ScrapeTierCompleted(clusterId, tier));
        }
    }

    /**
     * Starts a read of one cluster on the pool, unless the last one of the same kind is still running; one that has
     * taken longer than {@code limit} by now is reported, once.
     */
    private void startRead(UUID clusterId, String kind, Runnable read, Duration limit, List<Future<?>> started) {
        startRead(clusterId, kind, read, () -> {}, limit, started);
    }

    /** @param then what follows the read, which may already be started again by then */
    private void startRead(
            UUID clusterId, String kind, Runnable read, Runnable then, Duration limit, List<Future<?>> started) {
        String key = clusterId + "/" + kind;
        Running running = new Running();
        Running last = readsInFlight.putIfAbsent(key, running);
        if (last != null) {
            if (last.longerThan(limit) && last.reported.compareAndSet(false, true)) {
                overdue(clusterId, kind, limit);
            }
            last.endIfStuck(stuckLimit);
            return;
        }
        Future<?> work = probes.submit(() -> {
            Timer.Sample timed = Timer.start(meters);
            try {
                read.run();
            } finally {
                timed.stop(meters.timer("rahdar.scrape.read", "kind", kind));
                readsInFlight.remove(key, running);
            }
            then.run();
        });
        running.work.set(work);
        started.add(work);
    }

    /** A cluster read as a whole has no probe of each node, so its nodes are marked here. */
    private void overdue(UUID clusterId, String kind, Duration limit) {
        log.warn(
                "Reading the {} of cluster {} has taken more than {}; it is read again once that ends",
                kind,
                clusterId,
                limit);
        if (NODES.equals(kind) && systemScrape(clusterId).isPresent()) {
            clusters.nodes(clusterId)
                    .forEach(node -> persist.recordNodeError(
                            node.getId(),
                            "The cluster did not answer within " + limit.toSeconds() + " seconds.",
                            BrokerConnectionException.Kind.UNREACHABLE));
        }
    }

    public void tierC() {
        List<Future<?>> reads = new ArrayList<>();
        clusters.owned().forEach(cluster -> startSweep(cluster.getId(), reads));
        await(reads);
    }

    private void startSweep(UUID clusterId, List<Future<?>> reads) {
        if (systemScrape(clusterId).isPresent()) {
            return; // tier B reads all of it, and files a queue under a node of its own choosing
        }
        startRead(
                clusterId,
                "sweep",
                () -> {
                    fanOut(manageableNodes(clusterId), "queue sweep", node -> sweepQueues(clusterId, node));
                    completed(clusterId, ScrapeTierCompleted.Tier.C);
                },
                SWEEP_LIMIT,
                reads);
    }

    public void discovery() {
        List<Future<?>> reads = new ArrayList<>();
        clusters.owned().forEach(cluster -> startDiscovery(cluster.getId(), reads));
        await(reads);
    }

    private void startDiscovery(UUID clusterId, List<Future<?>> reads) {
        startRead(clusterId, "discovery", () -> discover(clusterId), SWEEP_LIMIT, reads);
    }

    private void discover(UUID clusterId) {
        discovering.acquireUninterruptibly();
        try {
            clusterService.rediscover(clusterId);
        } catch (RuntimeException e) {
            log.warn("Topology discovery failed for cluster {}: {}", clusterId, e.toString());
        } finally {
            discovering.release();
        }
        discoveryReads.read(clusterId);
    }

    // ---- per-node jobs ---------------------------------------------------

    /**
     * The reachability probe, and the only job that writes or clears {@code broker_node.last_error}.
     * A read that never got an answer marks the node; an answer that carries an error is a failed
     * observation, so the node keeps the state and the error it had.
     */
    private void probe(UUID clusterId, ClusterNode node, long cycle) {
        NodeDescription ha;
        try {
            ha = gateway.cluster(clusterId)
                    .nodes()
                    .describe(Scope.node(BrokerGateway.idOf(node.getId())))
                    .orThrow()
                    .getFirst();
        } catch (BrokerException failure) {
            RuntimeException e = BrokerFailures.translate(failure);
            // An answer that carries an error is a failed observation: the node keeps its state and error.
            if (failure.info().metadata().containsKey(BrokerFailures.NATIVE_ERROR)) {
                throw e;
            }
            // Rahdar held the read back itself, so the node was never asked and nothing is known of it.
            BrokerConnectionException.Kind kind = e instanceof BrokerConnectionException bce ? bce.kind() : null;
            if (kind != BrokerConnectionException.Kind.THROTTLED) {
                String message =
                        e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                persist.recordNodeError(node.getId(), message, kind);
            }
            throw e;
        }
        inDatabase(() -> persist.applyTierA(node.getId(), ha, cycle));
    }

    private void scrapeHotQueues(UUID clusterId, ClusterNode node) {
        String key = clusterId + "/" + node.getId();
        QueuesPage page = listQueues(clusterId, node, Optional.empty());
        store(clusterId, page.rows());
        Optional<String> next = Optional.ofNullable(resumeAt.remove(key)).or(page::next);
        for (int i = 0; i < ROTATING_PAGES && next.isPresent() && ownership.owns(clusterId); i++) {
            page = listQueues(clusterId, node, next);
            store(clusterId, page.rows());
            next = page.next();
        }
        next.ifPresent(from -> resumeAt.put(key, from));
    }

    private void store(UUID clusterId, List<QueueRow> rows) {
        inDatabase(() -> {
            upsert.upsertBatch(rows);
            metrics.appendQueueSamples(rows);
        });
        streamSignals.afterQueueScrape(clusterId, rows);
    }

    private void inDatabase(Runnable use) {
        inDatabase(() -> {
            use.run();
            return null;
        });
    }

    private <T> T inDatabase(Supplier<T> use) {
        database.acquireUninterruptibly();
        try {
            return use.get();
        } finally {
            database.release();
        }
    }

    /**
     * Reads every page of the node's queues, each written as it arrives so memory holds one page, then
     * reaps the rows the walk did not touch. A walk that fails, or ends because the cluster moved, reaps nothing:
     * the next tick starts over. Each page is one POST through the node's rate limiter.
     */
    private void sweepQueues(UUID clusterId, ClusterNode node) {
        Instant sweepStart = inDatabase(upsert::now);
        Optional<String> next = Optional.empty();
        do {
            if (Thread.currentThread().isInterrupted() || !ownership.owns(clusterId)) {
                return;
            }
            QueuesPage page = listQueues(clusterId, node, next);
            store(clusterId, page.rows());
            next = page.next();
        } while (next.isPresent());
        int reaped = inDatabase(() -> upsert.reapStale(node.getId(), sweepStart));
        if (reaped > 0) {
            log.info("Sweep of {} complete: reaped {} stale queue rows", node.getName(), reaped);
        }
    }

    // ---- plumbing -------------------------------------------------------

    /** One page of the node's queues; each is one request through the node's rate ceiling. */
    private QueuesPage listQueues(UUID clusterId, ClusterNode node, Optional<String> from) {
        ResourceQuery query = ResourceQuery.of(ResourceClass.SUBSCRIPTION)
                .in(Scope.node(BrokerGateway.idOf(node.getId())))
                .limit(PAGE_SIZE);
        ResourcePage page;
        try {
            page = gateway.cluster(clusterId)
                    .resources()
                    .read(from.map(query::continueFrom).orElse(query))
                    .orThrow();
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
        List<QueueRow> rows = page.items().stream()
                .map(r -> QueueRow.of(clusterId, node.getId(), r))
                .toList();
        return new QueuesPage(rows, page.continueToken());
    }

    private List<ClusterNode> manageableNodes(UUID clusterId) {
        return inDatabase(() -> clusters.nodes(clusterId)).stream()
                .filter(n -> n.getManagementUrl() != null)
                .toList();
    }

    private void fanOut(List<ClusterNode> targets, String jobName, NodeJob job) {
        List<Future<?>> futures = targets.stream()
                .<Future<?>>map(node -> probes.submit(() -> runIsolated(node, jobName, job)))
                .toList();
        for (Future<?> f : futures) {
            try {
                f.get();
            } catch (ExecutionException e) {
                log.warn(SCRAPE_TASK_FAILED, e.getCause() != null ? e.getCause() : e, e);
            } catch (InterruptedException _) {
                futures.forEach(future -> future.cancel(true));
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void runIsolated(ClusterNode node, String jobName, NodeJob job) {
        String key = node.getClusterId() + "/" + node.getId() + "/" + jobName;
        try {
            // The client waits for the node's ceiling before each request it sends (ADR-0076).
            job.run(node);
            lastFailures.remove(key);
        } catch (RuntimeException e) {
            // Only the tier A probe says whether a node is reachable; what failed here is not that.
            Throwable root = NestedExceptionUtils.getMostSpecificCause(e);
            String why = root == e ? e.toString() : e + ", caused by " + root;
            if (!why.equals(lastFailures.put(key, why))) {
                log.warn(
                        "The {} of {} ({}) failed: {}",
                        jobName,
                        node.getName(),
                        AddressSecrets.withoutSecrets(node.getManagementUrl()),
                        why);
            }
        }
    }

    @FunctionalInterface
    private interface NodeJob {
        void run(ClusterNode node);
    }
}
