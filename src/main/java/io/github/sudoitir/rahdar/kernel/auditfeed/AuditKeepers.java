package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Stopped;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceivers.Attached;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Asks the plugins that keep the audit trail and can hand it over (ADR-0308). What one throws can quote a credential or a
 * record, so only its kind is told.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AuditKeepers {

    private static final Duration ANSWER = Duration.ofSeconds(15);

    /** Longer than a plugin should wait for its own locks, so that it answers itself. */
    private static final Duration STOP = Duration.ofSeconds(20);

    private static final Duration CLOSE = Duration.ofSeconds(5);

    private final AuditReceivers receivers;
    private final PluginCalls calls;

    /** The ones that run on this replica. */
    public List<String> running() {
        return receivers.keepers();
    }

    public boolean isRunning(String pluginId) {
        return receivers.keeper(pluginId) != null;
    }

    /** @throws KeeperUnavailableException when it does not run here, does not answer in time or fails */
    public <T> T ask(String pluginId, String what, Function<AuditKeeper, T> question) {
        T answer = call(pluginId, what, () -> question.apply(require(pluginId).bean()), ANSWER);
        if (answer == null) {
            throw new KeeperUnavailableException("Plugin \"" + pluginId + "\" did not say its " + what + ".", null);
        }
        return answer;
    }

    /** Stops the plugin. A plugin that answers too late is let go on at once. */
    public Stopped stop(String pluginId, Duration atMost) {
        Attached<AuditKeeper> keeper = require(pluginId);
        AtomicReference<Stopped> late = new AtomicReference<>();
        AtomicBoolean givenUp = new AtomicBoolean();
        try {
            Stopped stopped = call(
                    pluginId,
                    "stop",
                    () -> {
                        late.set(keeper.bean().stop(atMost));
                        if (givenUp.get()) {
                            close(pluginId, late.getAndSet(null));
                        }
                        return late.get();
                    },
                    STOP);
            if (stopped == null) {
                throw new KeeperUnavailableException("Plugin \"" + pluginId + "\" did not stop.", null);
            }
            return stopped;
        } catch (KeeperUnavailableException e) {
            givenUp.set(true);
            close(pluginId, late.getAndSet(null));
            throw e;
        }
    }

    /** Asks while it is stopped. */
    public <T> T askStopped(String pluginId, Stopped stopped, String what, Function<Stopped, T> question) {
        return call(pluginId, "stopped " + what, () -> question.apply(stopped), ANSWER);
    }

    /** It never fails: what a plugin does not end, its time limit does. */
    public void close(String pluginId, Stopped stopped) {
        if (stopped == null) {
            return;
        }
        Future<Void> closing = calls.run(stopped::close);
        try {
            closing.get(CLOSE.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            log.warn(
                    "audit-hand-over plugin={} was not let go on and does it by itself: {}",
                    pluginId,
                    e.getClass().getSimpleName());
        }
    }

    private Attached<AuditKeeper> require(String pluginId) {
        Attached<AuditKeeper> keeper = receivers.keeper(pluginId);
        if (keeper == null) {
            throw new KeeperUnavailableException(
                    "Plugin \"" + pluginId + "\" is not running on this instance, so it cannot be asked.", null);
        }
        return keeper;
    }

    private <T> T call(String pluginId, String what, Callable<T> question, Duration timeout) {
        try {
            return calls.call(
                    "keeper:" + pluginId + ":" + what + ":"
                            + Thread.currentThread().threadId(),
                    require(pluginId).handle(),
                    question,
                    timeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KeeperUnavailableException("Interrupted while asking plugin \"" + pluginId + "\".", e);
        } catch (KeeperUnavailableException e) {
            throw e;
        } catch (Exception e) {
            log.warn(
                    "audit-hand-over plugin={} did not answer about its {}: {}",
                    pluginId,
                    what,
                    e.getClass().getSimpleName());
            throw new KeeperUnavailableException(
                    "Plugin \"" + pluginId + "\" could not be asked about its " + what + " ("
                            + e.getClass().getSimpleName() + "). Its log says more.",
                    null);
        }
    }
}
