package io.github.sudoitir.rahdar.kernel.plugin.internal.runtime;

import com.zaxxer.hikari.HikariDataSource;
import io.github.sudoitir.rahdar.kernel.plugin.PluginBridge;
import io.github.sudoitir.rahdar.kernel.plugin.PluginHandle;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.internal.trust.PluginTrust;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BiConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.FrameworkServlet;

/**
 * One running instance of a plugin (design.md §3, task 6.2): its own classloader, its own child
 * {@link GenericWebApplicationContext} parented on the curated API context, its own
 * {@link DispatcherServlet}, and its own database pool, {@link EntityManagerFactory} and
 * transaction manager. Built by {@link PluginRuntimeFactory}; the gateway holds the currently
 * active one per plugin id and forwards every call to {@link #servlet()}.
 *
 * <p>{@link #close()} runs the order the design fixes, because each step assumes the one before it
 * already ran: exclude every in-flight call, detach bridges (so no bridge is still holding the
 * context open when it closes), close the context, close the {@link EntityManagerFactory}, close
 * the pool, close the classloader, then clear the JVM-wide caches that would otherwise keep the
 * classloader reachable after every reference this object itself held is gone.
 *
 * <p>"Exclude every in-flight call" is a {@link ReentrantReadWriteLock}, not the poll-sleep drain
 * this design started with: a caller reserves a call with {@link #beginCall()}, which holds the
 * read lock for the call's duration, and {@link #close()} sets {@link #closed} then waits, bounded
 * by {@link #CLOSE_TIMEOUT}, on the write lock — which cannot be granted until every held read
 * lock has been released — before tearing anything down. That makes "no call is still running
 * against a closing runtime" an actual guarantee rather than a best-effort wait: a call that
 * reserved itself a moment after the window closed cannot start running against an already-torn-
 * down context. The wait is bounded, not indefinite: a call that never returns must not wedge
 * shutdown or an update forever, so a timeout leaves the runtime running and {@link #stuck()}
 * instead — see that method.
 */
@Slf4j
public final class PluginRuntime implements AutoCloseable {

    /**
     * How long {@link #close()} waits for in-flight calls to drain before giving up (carry-over
     * from the 6a review): a call that never returns must not be allowed to wedge shutdown or an
     * update forever. On timeout the runtime is left running and marked {@link #stuck()}; the host
     * (task 6.8) detaches it from the gateway and registries and sets the plugin's status to
     * {@code needs_restart}, because tearing a context/pool/classloader down while a call may still
     * be executing against them is unsafe.
     */
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(10);

    /** For the calls to return once the bridges ended what they waited for. */
    private static final Duration LET_GO_TIMEOUT = Duration.ofSeconds(3);

    private final String id;
    private final PluginDescriptor descriptor;
    private final URLClassLoader classLoader;
    private final GenericWebApplicationContext context;
    private final DispatcherServlet servlet;
    private final HikariDataSource dataSource;
    private final EntityManagerFactory entityManagerFactory;
    private final ApplicationContext mainContext;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final PluginHandle handle = new Handle();
    private final String servletContextAttribute;
    private final Path jarPath;
    private final String sha256;
    private volatile boolean closed;
    private volatile boolean stuck;

    /** What {@link PluginRuntimeFactory} built for one plugin version: its context, servlet, pool and JPA stack. */
    record Parts(
            GenericWebApplicationContext context,
            DispatcherServlet servlet,
            HikariDataSource dataSource,
            EntityManagerFactory entityManagerFactory) {}

    PluginRuntime(
            PluginDescriptor descriptor,
            URLClassLoader classLoader,
            Parts parts,
            ApplicationContext mainContext,
            String servletName,
            Path jarPath,
            String sha256) {
        this.id = descriptor.id();
        this.descriptor = descriptor;
        this.classLoader = classLoader;
        this.context = parts.context();
        this.servlet = parts.servlet();
        this.dataSource = parts.dataSource();
        this.entityManagerFactory = parts.entityManagerFactory();
        this.mainContext = mainContext;
        this.servletContextAttribute = FrameworkServlet.SERVLET_CONTEXT_PREFIX + servletName;
        this.jarPath = jarPath;
        this.sha256 = sha256;
    }

    public String id() {
        return id;
    }

    public PluginDescriptor descriptor() {
        return descriptor;
    }

    public DispatcherServlet servlet() {
        return servlet;
    }

    public URLClassLoader classLoader() {
        return classLoader;
    }

    /** The materialized jar this runtime was built from — {@link PluginAssetController} reads its
     * UI/icon entries directly out of it, so it stays around for as long as this runtime is active. */
    public Path jarPath() {
        return jarPath;
    }

    /** This runtime's own artifact sha256 (task 6.10, design.md §7) — the {@code sha8} a UI asset
     * URL must match, computed once at activation rather than re-read from the install row, so it
     * always names the version actually running here, never a row that may have moved on. */
    public String sha256() {
        return sha256;
    }

    public PluginHandle handle() {
        return handle;
    }

    /** This runtime's own connection pool size ({@code maximumPoolSize=3}, design.md §2) — an admin
     * view and {@code PluginLifecycleIntegrationTest} read this rather than reach into the Hikari instance. */
    public int poolMaxSize() {
        return dataSource.getMaximumPoolSize();
    }

    /**
     * Reserves one in-flight call by holding the read lock for its duration — the gateway wraps
     * every forwarded request in this. Returns {@code false} without reserving anything once
     * {@link #close()} has started, which the caller must treat as "this runtime is gone": look the
     * plugin id up again, or answer the caller with a retry.
     */
    public boolean beginCall() {
        if (closed) {
            return false;
        }
        lock.readLock().lock();
        if (closed) {
            lock.readLock().unlock();
            return false;
        }
        return true;
    }

    public void endCall() {
        lock.readLock().unlock();
    }

    /**
     * Runs {@code call} with the thread context classloader set to this plugin's own, reserved
     * as an in-flight call ({@link #beginCall()}) for the duration so {@link #close()} cannot tear
     * the plugin down while it runs.
     */
    public <T> T runInPlugin(Callable<T> call) throws Exception {
        if (!beginCall()) {
            throw new IllegalStateException("Plugin '" + id + "' is unloading");
        }
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(classLoader);
        try {
            return call.call();
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
            endCall();
        }
    }

    /**
     * Whether {@link #close()} gave up waiting for an in-flight call to drain and left this
     * runtime running, undetached from anything of its own accord. The host must detach it from
     * the gateway/registries itself and set the plugin's status to {@code needs_restart} — this
     * runtime can never be retried, since a call may still be executing against it.
     */
    public boolean stuck() {
        return stuck;
    }

    /**
     * {@link AutoCloseable#close()}: waits up to {@link #CLOSE_TIMEOUT} for every in-flight call
     * to drain, then tears down. On timeout, leaves the runtime running and sets {@link #stuck()}
     * instead of tearing down under a call that may still be executing — see {@link #stuck()}.
     */
    @Override
    public void close() {
        if (closed || stuck) {
            return;
        }
        closed = true;
        tellBridges("told that it closes", PluginBridge::closing);
        // Blocks up to CLOSE_TIMEOUT for every call that already holds the read lock (i.e.
        // already reserved via beginCall()) to release it via endCall(); a call that checks
        // `closed` after this point sees true and never reserves one. Teardown below only starts
        // once the lock is actually granted.
        boolean acquired;
        try {
            acquired = lock.writeLock().tryLock(CLOSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (!acquired) {
                tellBridges("made to let go", PluginBridge::letGo);
                acquired = lock.writeLock().tryLock(LET_GO_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        if (!acquired) {
            // An in-flight call did not finish within the timeout: closed stays true (no further
            // call is admitted via beginCall()), but nothing is torn down while it may still be
            // running against the context/pool/classloader. The host marks the plugin
            // needs_restart and detaches this runtime from the gateway/registries on its own.
            stuck = true;
            log.warn(
                    "Plugin '{}' close() timed out after {}s waiting for an in-flight call to finish;"
                            + " runtime left running and marked stuck. Restart Rahdar to unload it.",
                    id,
                    CLOSE_TIMEOUT.toSeconds());
            return;
        }
        try {
            teardown();
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void tellBridges(String what, BiConsumer<PluginBridge, PluginHandle> call) {
        mainContext.getBeanProvider(PluginBridge.class).orderedStream().forEach(bridge -> {
            try {
                call.accept(bridge, handle);
            } catch (RuntimeException e) {
                log.warn("Plugin bridge {} threw while plugin '{}' was {}.", bridge, id, what, e);
            }
        });
    }

    private void teardown() {
        List<PluginBridge> bridges =
                mainContext.getBeanProvider(PluginBridge.class).orderedStream().toList();
        for (PluginBridge bridge : bridges.reversed()) {
            try {
                bridge.detach(handle);
            } catch (RuntimeException e) {
                log.warn("Plugin bridge {} threw on detach for plugin '{}'; unload continues.", bridge, id, e);
            }
        }
        try {
            // FrameworkServlet.init() registers the plugin's own WebApplicationContext as an
            // attribute of the *shared* main-application ServletContext, keyed by servlet name.
            // That ServletContext outlives every plugin activation, so the attribute is a strong
            // reference nothing else ever clears — found by walking a heap dump of an unload that
            // didn't collect: the plugin's classloader was reachable only through it.
            // FrameworkServlet.destroy() does not remove it (it only closes the context, which the
            // servlet constructor's "context injected" flag then even skips, since we already close
            // it ourselves below), so this removal is on us.
            context.getServletContext().removeAttribute(servletContextAttribute);
        } catch (RuntimeException e) {
            log.warn("Plugin '{}' could not remove its ServletContext attribute; unload continues.", id, e);
        }
        try {
            servlet.destroy();
        } catch (RuntimeException e) {
            log.warn("Plugin '{}' servlet.destroy() threw; unload continues.", id, e);
        }
        try {
            context.close();
        } catch (RuntimeException e) {
            log.warn("Plugin '{}' context.close() threw; unload continues.", id, e);
        }
        try {
            entityManagerFactory.close();
        } catch (RuntimeException e) {
            log.warn("Plugin '{}' EntityManagerFactory.close() threw; unload continues.", id, e);
        }
        try {
            dataSource.close();
        } catch (RuntimeException e) {
            log.warn("Plugin '{}' pool close() threw; unload continues.", id, e);
        }
        try {
            classLoader.close();
        } catch (IOException e) {
            log.warn("Plugin '{}' classloader close() threw; unload continues.", id, e);
        }
        PluginClassloaderCaches.clear(classLoader);
        // Rahdar's own mapper serialized the plugin's types for its MCP tools and stream events,
        // and caches a serializer per type for as long as the JVM runs.
        mainContext
                .getBeanProvider(tools.jackson.databind.json.JsonMapper.class)
                .ifAvailable(tools.jackson.databind.ObjectMapper::clearCaches);
    }

    private final class Handle implements PluginHandle {
        @Override
        public String id() {
            return id;
        }

        @Override
        public PluginDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public ApplicationContext applicationContext() {
            return context;
        }

        @Override
        public ClassLoader classLoader() {
            return classLoader;
        }

        @Override
        public boolean verified() {
            return mainContext.getBean(PluginTrust.class).verified(id);
        }

        @Override
        public <T> T runInPlugin(Callable<T> call) throws Exception {
            return PluginRuntime.this.runInPlugin(call);
        }
    }
}
