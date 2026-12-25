package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginHandle;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.platform.outbound.OutboundClients;
import io.github.sudoitir.rahdar.platform.pluginclusters.ServedKinds.Served;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The open clients of one running version of a plugin, one for each cluster. A client is opened when it is first asked for,
 * and again when the registration or the certificate changed; the replaced one is closed when its last call is over.
 *
 * <p>Whoever ends a client, be it its last call, an opener that gave up or the unload, does it through {@link Open}, which
 * closes it once.
 */
@RequiredArgsConstructor
@Slf4j
class ClientPool {

    @FunctionalInterface
    interface Body<R> {
        R apply(Object client, ClusterAccess access) throws Exception;
    }

    /** Thrown when nobody waits for a call any more that still runs. */
    static final class StillRunningException extends TimeoutException {
        private final transient Runnable end;

        private StillRunningException(String message, Runnable end) {
            super(message);
            this.end = end;
        }

        /** Closes the client under the call if it still has not returned, which usually frees it. The next call gets a new one. */
        void endClient() {
            end.run();
        }
    }

    /** So many calls to one cluster may hang before it gets no more. */
    static final int MOST_HANGING = 5;

    /** How long the calls that were told to stop have before their clients are closed under them. */
    private static final Duration STOP = Duration.ofSeconds(1);

    private static final Duration UPGRADE = Duration.ofSeconds(5);
    private static final Duration OPEN = Duration.ofSeconds(20);
    private static final Duration CLOSE = Duration.ofSeconds(5);
    /** For the thread that closes a client to end the client's own threads too. */
    private static final Duration CLOSED = CLOSE.plusSeconds(2);

    private final OutboundClients outbound;
    private final PluginHandle handle;

    private final Map<UUID, Slot> slots = new ConcurrentHashMap<>();
    /** Every client from before it is opened until it is closed, whether or not a slot still has it. */
    private final Set<Open> clients = ConcurrentHashMap.newKeySet();
    /** The calls with a limit that have not returned, those nobody waits for any more included. */
    private final Set<Limited<?>> running = ConcurrentHashMap.newKeySet();

    /** The threads that close a client now, which nobody interrupts. */
    private final Set<Thread> closers = ConcurrentHashMap.newKeySet();

    private volatile boolean ended;

    /** Where the client of a cluster is. The lock is held while one is opened, so that only one is. */
    private static final class Slot {
        private final ReentrantLock lock = new ReentrantLock();
        private Open open;
        private boolean removed;
    }

    /** One client and who uses it. It is closed when {@code closer} is set, which happens once. */
    private final class Open {
        private final Served served;
        private final OpenAccess access;
        private Object client;
        private int calls;
        private boolean retired;
        private long lastUsed = System.nanoTime();
        private Thread closer;

        private Open(Served served, OpenAccess access) {
            this.served = served;
            this.access = access;
        }

        /** Takes the client the plugin made; false when nobody wants it any more, and the maker has to close it. */
        private synchronized boolean made(Object made) {
            if (closer != null) {
                return false;
            }
            client = made;
            return true;
        }

        private synchronized boolean enter() {
            if (retired) {
                return false;
            }
            calls++;
            return true;
        }

        private synchronized void leave() {
            calls--;
            lastUsed = System.nanoTime();
            if (retired && calls == 0) {
                close();
            }
        }

        /** Closes it after its last call. */
        private synchronized void retire() {
            retired = true;
            if (calls == 0) {
                close();
            }
        }

        /** Closes it now. */
        private synchronized void end() {
            retired = true;
            close();
        }

        private void close() {
            if (closer == null) {
                Object made = client;
                closer = closeApart(() -> {
                    closeClient(served, access, made);
                    clients.remove(this);
                });
            }
        }

        private synchronized boolean idleFor(Duration time) {
            return calls == 0 && System.nanoTime() - lastUsed > time.toNanos();
        }
    }

    /** A call into the plugin on a thread of its own. */
    private final class Limited<T> {
        private final CompletableFuture<T> result = new CompletableFuture<>();
        private final Thread thread;
        private final UUID cluster;
        private volatile boolean abandoned;

        private Limited(UUID cluster, Callable<T> call, Runnable returned) {
            this.cluster = cluster;
            thread = Thread.ofVirtual().name("plugin-cluster-call").unstarted(() -> {
                try {
                    result.complete(handle.runInPlugin(call));
                } catch (Throwable e) { // NOSONAR an Error of the plugin's code is the plugin's failure, not Rahdar's
                    result.completeExceptionally(e);
                } finally {
                    running.remove(this);
                    returned.run();
                }
            });
            running.add(this);
            thread.start();
        }

        private void cancel() {
            result.completeExceptionally(new CancellationException("The plugin is being turned off."));
            thread.interrupt();
        }

        private T await(Duration limit) throws Exception {
            try {
                return result.get(limit.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException _) {
                abandoned = true;
                throw new TimeoutException("It did not answer within " + limit.toSeconds() + " s.");
            } catch (ExecutionException e) {
                if (e.getCause() instanceof Exception cause) {
                    throw cause;
                }
                throw new IllegalStateException("The plugin failed: " + e.getCause(), e.getCause());
            } finally {
                if (!result.isDone() || result.isCompletedExceptionally()) {
                    thread.interrupt();
                }
            }
        }
    }

    /**
     * Runs {@code body} on the calling thread with the cluster's client.
     *
     * @throws PluginClusterUnavailableException when there is no client; what {@code body} throws is thrown as it is
     */
    <R> R use(Served served, StoredCluster cluster, Body<R> body) throws Exception {
        Open open = enter(served, cluster);
        try {
            return body.apply(open.client, open.access);
        } finally {
            open.leave();
        }
    }

    /**
     * Runs {@code body} on a thread of its own and waits {@code limit} for it. The client stays in use until it returns.
     *
     * @throws StillRunningException when it has not returned by then
     */
    <R> R use(Served served, StoredCluster cluster, Duration limit, Body<R> body) throws Exception {
        Open open = enter(served, cluster);
        Limited<R> call = new Limited<>(cluster.id(), () -> body.apply(open.client, open.access), open::leave);
        try {
            return call.await(limit);
        } catch (TimeoutException e) {
            if (!running.contains(call)) {
                throw e; // it returned after all, or the plugin's own call timed out
            }
            throw new StillRunningException(e.getMessage(), () -> {
                if (running.contains(call)) {
                    open.end();
                }
            });
        }
    }

    /** Runs {@code body} with a client of its own for values that are not saved, and closes it again. */
    <R> R once(Served served, StoredCluster draft, Duration limit, Body<R> body) throws Exception {
        if (ended) {
            throw new PluginClusterUnavailableException("The plugin of this cluster does not run.", null);
        }
        Open open = open(served, prepared(served, draft));
        try {
            return new Limited<>(draft.id(), () -> body.apply(open.client, open.access), () -> {}).await(limit);
        } finally {
            open.end();
        }
    }

    private Open enter(Served served, StoredCluster stored) {
        if (running.stream()
                        .filter(c -> c.abandoned && c.cluster.equals(stored.id()))
                        .count()
                >= MOST_HANGING) {
            throw new PluginClusterUnavailableException(
                    "Earlier calls to it never returned. Turn the plugin off and on again.", null);
        }
        try {
            StoredCluster cluster = prepared(served, stored);
            while (true) {
                Slot slot = slots.computeIfAbsent(cluster.id(), _ -> new Slot());
                if (!slot.lock.tryLock(OPEN.toMillis(), TimeUnit.MILLISECONDS)) {
                    throw new TimeoutException("Its client is still being opened.");
                }
                try {
                    if (slot.removed) {
                        continue;
                    }
                    Open open = current(slot, served, cluster);
                    if (open.enter()) {
                        return open;
                    }
                    slot.open = null;
                } finally {
                    slot.lock.unlock();
                }
            }
        } catch (PluginClusterUnavailableException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PluginClusterUnavailableException("The call was interrupted.", e);
        } catch (Exception e) {
            throw new PluginClusterUnavailableException(Failures.shown(e), e);
        }
    }

    /** The slot's client, or a new one in its place. */
    private Open current(Slot slot, Served served, StoredCluster cluster) throws Exception {
        if (ended) {
            throw new PluginClusterUnavailableException("The plugin of this cluster does not run.", null);
        }
        Open before = slot.open;
        if (before != null && before.access.isFor(cluster)) {
            return before;
        }
        if (before != null && before.access.isNewerThan(cluster)) {
            // The caller read the registration before it was changed, so it must not bring the old one back.
            throw new PluginClusterUnavailableException("The registration has just changed. Try again.", null);
        }
        slot.open = open(served, cluster);
        if (before != null) {
            before.retire();
        }
        if (ended) { // meanwhile, and maybe before this client was among those it closed
            slot.open.end();
        }
        return slot.open;
    }

    private Open open(Served served, StoredCluster cluster) throws Exception {
        Open open = new Open(served, new OpenAccess(outbound, cluster));
        clients.add(open);
        try {
            return new Limited<>(
                            cluster.id(),
                            () -> {
                                Object made = served.code().open(open.access);
                                if (made == null) {
                                    throw new IllegalStateException("The plugin opened no client.");
                                }
                                if (!open.made(made)) {
                                    closeApart(() -> closeClient(served, open.access, made));
                                }
                                return open;
                            },
                            () -> {})
                    .await(OPEN);
        } catch (Exception e) {
            open.end();
            throw e;
        }
    }

    /** What is stored as the running version of the plugin reads it, without its defaults. */
    ClusterConfig upgraded(Served served, StoredCluster stored) {
        int from = stored.configVersion();
        if (from >= served.kind().configVersion()) {
            return stored.config();
        }
        try {
            return new Limited<>(stored.id(), () -> served.code().upgrade(from, stored.config()), () -> {})
                    .await(UPGRADE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PluginClusterUnavailableException("The call was interrupted.", e);
        } catch (Exception e) {
            throw new PluginClusterUnavailableException(Failures.shown(e), e);
        }
    }

    /** With the values as the running version reads them. */
    private StoredCluster prepared(Served served, StoredCluster cluster) throws Exception {
        PluginDescriptor.ClusterKind kind = served.kind();
        int stored = cluster.configVersion();
        if (stored > kind.configVersion()) {
            throw new PluginClusterUnavailableException(
                    "The cluster was registered with a newer version of the plugin.", null);
        }
        ClusterConfig config = upgraded(served, cluster);
        Map<String, Object> values = new HashMap<>();
        kind.fields().stream()
                .filter(f -> f.defaultValue() != null)
                .forEach(f -> values.put(f.name(), f.defaultValue()));
        values.putAll(config.values());
        return cluster.with(kind.configVersion(), ClusterConfig.of(values, config.secrets()));
    }

    /** Closes the clients of clusters that are gone, and those nobody used for a while. */
    void sweep(Set<UUID> registered, Duration idle) {
        slots.forEach((id, slot) -> {
            if (slot.lock.tryLock()) {
                try {
                    if (!registered.contains(id) || slot.open == null || slot.open.idleFor(idle)) {
                        slot.removed = true;
                        slots.remove(id, slot);
                        if (slot.open != null) {
                            slot.open.retire();
                        }
                    }
                } finally {
                    slot.lock.unlock();
                }
            }
        });
    }

    /** Ends what the plugin's calls may be waiting for, on the clients that were replaced too. */
    void letGo() {
        running.forEach(Limited::cancel);
        clients.forEach(open -> open.access.close());
    }

    /** Closes every client. A call still runs only when the plugin did not start after all, or when it hangs. */
    void closeAll() {
        ended = true;
        List<Limited<?>> left = List.copyOf(running);
        left.forEach(Limited::cancel);
        long stopped = System.nanoTime() + STOP.toNanos();
        try {
            for (Limited<?> call : left) {
                call.thread.join(Duration.ofNanos(Math.max(1, stopped - System.nanoTime())));
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
        clients.forEach(Open::end);
        long until = System.nanoTime() + CLOSED.toNanos();
        try {
            for (Thread closer : closers) {
                closer.join(Duration.ofNanos(Math.max(1, until - System.nanoTime())));
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
        slots.clear();
    }

    /** Whether none of the calls with a limit runs, for a test. */
    boolean idle() {
        return running.isEmpty();
    }

    private Thread closeApart(Runnable close) {
        Thread thread = Thread.ofVirtual().name("plugin-client-close").unstarted(() -> {
            try {
                close.run();
            } finally {
                closers.remove(Thread.currentThread());
            }
        });
        closers.add(thread);
        thread.start();
        return thread;
    }

    /** Not through the handle, which takes no call once the plugin is being unloaded. */
    private void closeClient(Served served, OpenAccess access, Object client) {
        if (client != null) {
            Thread thread = Thread.ofVirtual().name("plugin-client-close").start(() -> {
                Thread.currentThread().setContextClassLoader(handle.classLoader());
                try {
                    closeWith(served.code(), client);
                } catch (Exception | LinkageError e) {
                    log.warn(
                            "Plugin '{}' could not close a client of {}: {}",
                            handle.id(),
                            access.clusterId(),
                            e.getClass().getName());
                }
            });
            try {
                if (!thread.join(CLOSE)) {
                    log.warn(
                            "Plugin '{}' did not close a client of {} within {} s",
                            handle.id(),
                            access.clusterId(),
                            CLOSE.toSeconds());
                    thread.interrupt();
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        }
        access.close();
        List<String> left = access.leftThreads();
        if (!left.isEmpty()) {
            log.warn(
                    "Plugin '{}' left threads running after it closed a client: {}. They keep it from being unloaded.",
                    handle.id(),
                    left);
        }
    }

    @SuppressWarnings("unchecked") // the client is what this code's own open returned
    private static <C> void closeWith(PluginClusterKind<C> code, Object client) throws Exception {
        code.close((C) client);
    }
}
