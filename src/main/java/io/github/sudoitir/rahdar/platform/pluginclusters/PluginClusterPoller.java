package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.core.ShutdownPhases;
import io.github.sudoitir.rahdar.platform.outbound.OutboundClients;
import io.github.sudoitir.rahdar.platform.pluginclusters.ClientPool.StillRunningException;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterStore.Registration;
import io.github.sudoitir.rahdar.platform.pluginclusters.ServedKinds.Served;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Asks for the status of each plugin cluster this replica looks after, as often as its kind says, and keeps the answer. One
 * look at a cluster runs at a time. One that does not answer is asked less often, and one that refuses the sign-in still
 * less, as asking on could lock the account.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class PluginClusterPoller implements SmartLifecycle {

    private static final Duration TICK = Duration.ofSeconds(1);
    private static final Duration STATUS = Duration.ofSeconds(10);
    private static final Duration LONGEST_UNREACHABLE = Duration.ofMinutes(1);
    private static final Duration AFTER_REJECTED = Duration.ofMinutes(5);
    /** The table is written when something changed, and this often to say when it was last looked at. */
    private static final Duration WRITE_EVERY = Duration.ofMinutes(1);

    /** How soon a changed registration, certificate or plugin is looked at, whatever the wait after failures. */
    private static final Duration REFRESH_EVERY = Duration.ofSeconds(5);

    private static final Duration SWEEP_EVERY = Duration.ofSeconds(30);
    private static final Duration IDLE = Duration.ofMinutes(10);

    private final PluginClusterOwnership ownership;
    private final PluginClusterStore store;
    private final ServedKinds kinds;
    private final OutboundClients outbound;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    private final Map<UUID, Watch> watches = new ConcurrentHashMap<>();
    private final AtomicReference<Thread> thread = new AtomicReference<>();
    /** Shorter in a test. */
    Duration statusLimit = STATUS;

    private long sweptAt = System.nanoTime();
    private long refreshedAt = System.nanoTime();

    /** What a look depended on. */
    private record Basis(long revision, Object certificate, long plugin) {}

    /** What this replica remembers of a cluster while it looks after it. It holds nothing of the plugin. */
    private static final class Watch {
        private volatile boolean looking;
        private volatile long dueAt = System.nanoTime();
        private volatile Basis basis;
        /** The last status call, when it did not return in time. */
        private StillRunningException hanging;

        private int failures;
        private final AtomicReference<ClusterStatus> written = new AtomicReference<>();
        private long writtenAt;
    }

    private void run() {
        while (thread.get() == Thread.currentThread()) {
            try {
                tick();
                Thread.sleep(TICK);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                log.warn("The plugin clusters could not be looked at: {}", e.toString());
            }
        }
    }

    private void tick() {
        Set<UUID> owned = ownership.owned();
        watches.keySet().retainAll(owned);
        if (!owned.isEmpty() && System.nanoTime() - refreshedAt > REFRESH_EVERY.toNanos()) {
            refreshedAt = System.nanoTime();
            refresh();
        }
        for (UUID id : owned) {
            Watch watch = watches.computeIfAbsent(id, _ -> new Watch());
            if (!watch.looking && System.nanoTime() - watch.dueAt >= 0) {
                watch.looking = true;
                Thread.ofVirtual().name("plugin-cluster-look").start(() -> look(id, watch));
            }
        }
        if (System.nanoTime() - sweptAt > SWEEP_EVERY.toNanos()) {
            sweptAt = System.nanoTime();
            Set<UUID> registered = store.registrations().keySet();
            kinds.pools().forEach(pool -> pool.sweep(registered, IDLE));
        }
    }

    /** Looks at once at what an operator just corrected. */
    private void refresh() {
        Map<UUID, Registration> registrations = store.registrations();
        watches.forEach((id, watch) -> {
            Registration now = registrations.get(id);
            Basis before = watch.basis;
            if (now == null || before == null) {
                return;
            }
            kinds.current(now.kind())
                    .map(s -> basis(now, s))
                    .filter(b -> !b.equals(before))
                    .ifPresent(_ -> watch.dueAt = System.nanoTime());
        });
    }

    private Basis basis(Registration registration, Served served) {
        return new Basis(
                registration.revision(), outbound.certificateState(registration.certificate()), served.serial());
    }

    private void look(UUID id, Watch watch) {
        Duration next = LONGEST_UNREACHABLE;
        try {
            next = lookOnce(id, watch);
        } catch (RuntimeException e) {
            log.warn("The look at plugin cluster {} was not recorded: {}", id, e.toString());
        } finally {
            double jitter = 0.9 + ThreadLocalRandom.current().nextDouble() * 0.2; // NOSONAR spreads the load, no secret
            watch.dueAt = System.nanoTime() + (long) (next.toNanos() * jitter);
            watch.looking = false;
        }
    }

    /**
     * Looks at the cluster now because somebody asked, on whichever replica that is.
     *
     * @return whether the service refused the sign-in
     */
    boolean lookNow(UUID id) {
        Registration registration = store.registrations().get(id);
        Served served =
                registration == null ? null : kinds.current(registration.kind()).orElse(null);
        StoredCluster cluster = served == null ? null : store.find(id).orElse(null);
        if (cluster == null || cluster.configVersion() > served.kind().configVersion()) {
            return false;
        }
        long started = System.nanoTime();
        boolean rejected = false;
        ClusterStatus status;
        try {
            status = served.pool()
                    .use(served, cluster, statusLimit, (client, access) -> Look.at(served.code(), client, access));
        } catch (StillRunningException e) {
            e.endClient();
            status = ClusterStatus.unreachable(Look.clip(Failures.shown(e)));
        } catch (Exception e) {
            rejected = Failures.rejected(e);
            status = ClusterStatus.unreachable(Look.clip(Failures.shown(e)));
        }
        store.saveState(id, cluster.revision(), status, (System.nanoTime() - started) / 1e6, clock.instant());
        Watch watch = watches.get(id);
        if (watch != null) {
            watch.written.set(
                    null); // the next look writes what it finds, also when it is what it found before this one
        }
        return rejected;
    }

    /** Looks at the cluster now, and says when to look again. */
    private Duration lookOnce(UUID id, Watch watch) {
        Registration registration = store.registrations().get(id);
        Served served =
                registration == null ? null : kinds.current(registration.kind()).orElse(null);
        if (served == null) {
            return TICK; // removed, or its plugin was turned off: the next owner tick takes it away
        }
        Basis basis = basis(registration, served);
        if (!basis.equals(watch.basis)) {
            watch.basis = basis;
            watch.failures = 0;
        }
        Duration every = Duration.ofSeconds(served.kind().pollSeconds());
        long started = System.nanoTime();
        long revision = registration.revision();
        ClusterStatus status;
        Duration next = every;
        try {
            StoredCluster cluster = store.find(id).orElse(null);
            if (cluster == null) {
                return TICK;
            }
            if (cluster.configVersion() > served.kind().configVersion()) {
                return every; // says something about the plugin that runs, and nothing about the cluster
            }
            revision = cluster.revision();
            status = ask(served, cluster, watch);
            watch.failures = 0;
        } catch (DataAccessException e) {
            throw e; // Rahdar's own database
        } catch (Exception e) {
            if (kinds.current(registration.kind()).filter(s -> s == served).isEmpty()) {
                return TICK; // it was turned off or updated meanwhile, which says nothing about the cluster
            }
            watch.failures++;
            if (watch.failures == 1) {
                log.warn("Plugin cluster {} does not answer: {}", id, SecretRedactor.redact(e.toString()));
            }
            status = ClusterStatus.unreachable(Look.clip(Failures.shown(e)));
            next = afterFailure(every, watch.failures, Failures.rejected(e));
        }
        if (ownership.owns(id)) {
            record(id, registration.kind(), revision, watch, status, (System.nanoTime() - started) / 1e6);
        }
        return next;
    }

    private ClusterStatus ask(Served served, StoredCluster cluster, Watch watch) throws Exception {
        if (watch.hanging != null) {
            watch.hanging.endClient(); // it had until now, and a new client may get an answer
            watch.hanging = null;
        }
        try {
            return served.pool()
                    .use(served, cluster, statusLimit, (client, access) -> Look.at(served.code(), client, access));
        } catch (StillRunningException e) {
            watch.hanging = e;
            throw e;
        } catch (DataAccessException e) {
            throw new IllegalStateException("The plugin's own database failed.", e);
        }
    }

    static Duration afterFailure(Duration every, int failures, boolean rejected) {
        if (rejected) {
            return every.compareTo(AFTER_REJECTED) > 0 ? every : AFTER_REJECTED;
        }
        return later(every, failures, LONGEST_UNREACHABLE);
    }

    static Duration later(Duration every, int failures, Duration longest) {
        Duration doubled = every.multipliedBy(1L << Math.min(failures - 1, 10));
        Duration most = every.compareTo(longest) > 0 ? every : longest;
        return doubled.compareTo(most) > 0 ? most : doubled;
    }

    private void record(UUID id, String kind, long revision, Watch watch, ClusterStatus status, double millis) {
        Instant at = clock.instant();
        boolean stale = System.nanoTime() - watch.writtenAt > WRITE_EVERY.toNanos();
        if (stale || !status.equals(watch.written.get())) {
            // Said before it is written, so that a look somebody asks for meanwhile still makes the next one write.
            watch.written.set(status);
            boolean saved = false;
            try {
                saved = store.saveState(id, revision, status, millis, at);
            } finally {
                if (!saved) {
                    watch.written.set(null);
                }
            }
            if (!saved) {
                return; // it was changed or removed meanwhile, and is looked at again
            }
            watch.writtenAt = System.nanoTime();
        }
        events.publishEvent(new PluginClusterObserved(id, kind, status.health(), millis, at));
    }

    @Override
    public void start() {
        Thread t = new Thread(this::run, "rahdar-plugin-clusters");
        t.setDaemon(true);
        if (thread.compareAndSet(null, t)) {
            t.start();
        }
    }

    @Override
    public void stop() {
        Thread t = thread.getAndSet(null);
        if (t != null) {
            t.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return thread.get() != null;
    }

    /** Before the plugins are closed, which then have fewer calls to wait for. */
    @Override
    public int getPhase() {
        return ShutdownPhases.PLUGINS + 1;
    }
}
