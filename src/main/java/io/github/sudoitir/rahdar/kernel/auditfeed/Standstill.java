package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Chain;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Stopped;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.Taking;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.LockTimeouts;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A plugin that keeps the audit trail stands still in a transaction of its own while the product takes over in the one that
 * disables it (ADR-0308). When that commits, both have changed; when it does not, the plugin goes on as before.
 *
 * <p>The two transactions wait for each other in no direction: this one never touches the plugin's tables, and the plugin
 * takes no lock of the product. Both have a time limit, and this one gives up well before the plugin's ends.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class Standstill {

    /** The plugin may stand still for this long; its own transaction ends then. */
    private static final Duration AT_MOST = Duration.ofSeconds(60);

    /** Nothing is committed later than this after the plugin was asked to stop. */
    private static final Duration COMMIT_BY = Duration.ofSeconds(40);

    private static final String UNKNOWN =
            "The database did not answer at the end, so it is not known whether this happened."
                    + " The status of the plugin says it.";

    private final AuditKeepers keepers;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    /** One plugin that stands still, or that could not be asked and has no {@code stopped}. */
    public final class Plugin {

        private final String id;
        private final Stopped stopped;
        private final Instant commitBy;
        private final Chain chain;

        private Plugin(String id, Stopped stopped, Instant commitBy, Chain chain) {
            this.id = id;
            this.stopped = stopped;
            this.commitBy = commitBy;
            this.chain = chain;
        }

        /** Its chain, which nobody adds to meanwhile. */
        public Chain chain() {
            return chain;
        }

        public <T> T ask(String what, Function<Stopped, T> question) {
            return keepers.askStopped(id, stopped, what, question);
        }

        /** Its transaction can have ended, with the process that held it. Then another replica goes on with its chain. */
        private void requireStandsStill() {
            if (stopped == null) {
                return;
            }
            Chain now;
            try {
                now = ask("chain", Stopped::chain);
            } catch (KeeperUnavailableException _) {
                now = null;
            }
            if (now == null
                    || now.headSeq() != chain.headSeq()
                    || !now.headHash().equals(chain.headHash())
                    || now.firstSeq() != chain.firstSeq()) {
                throw refused("The plugin did not stand still until the end, so nothing was changed. Try again.");
            }
        }

        private void close() {
            keepers.close(id, stopped);
        }
    }

    /**
     * @param takeOver inside the transaction that stops the plugin, before its first write. It throws to keep that from
     *     happening
     * @param happened whether it did, asked when the database did not say
     * @param afterwards once it has; what it returns goes into the audit record
     */
    public record Work(Runnable takeOver, BooleanSupplier happened, Supplier<Object> afterwards) {}

    /** @throws ConflictException when it could not be stopped; the audit record says so */
    public Plugin stop(String pluginId, AuditEvent event) {
        Instant asked = clock.instant();
        Stopped stopped = null;
        try {
            stopped = keepers.stop(pluginId, AT_MOST);
            Stopped standing = stopped;
            Chain chain = keepers.askStopped(pluginId, standing, "chain", Stopped::chain);
            if (chain == null) {
                throw new KeeperUnavailableException("Plugin \"" + pluginId + "\" did not say its chain.", null);
            }
            return new Plugin(pluginId, stopped, asked.plus(COMMIT_BY), chain);
        } catch (KeeperUnavailableException e) {
            keepers.close(pluginId, stopped);
            audit.fail(event, e.getMessage());
            throw refused(e.getMessage());
        }
    }

    /** One that does not run here, so that there is nothing to stop. */
    Plugin absent(String pluginId) {
        return new Plugin(pluginId, null, Instant.MAX, null);
    }

    /** Lets it go on because what had to be done before the transaction failed. */
    public RuntimeException failed(Plugin plugin, AuditEvent event, RuntimeException e) {
        plugin.close();
        RuntimeException told = worded(plugin.id, e);
        audit.fail(event, told.getMessage());
        return told;
    }

    public Taking taking(Plugin plugin, AuditEvent event, Work work) {
        return new Run(plugin, event, work);
    }

    public static ConflictException refused(String why) {
        return new ConflictException(AuditFeedProblems.AUDIT_HAND_OVER_REFUSED, why);
    }

    /** Runs a step that takes a lock, and says what it waited for when it did not get that in time. */
    public static void waitingFor(String what, Runnable step) {
        waitingFor(what, () -> {
            step.run();
            return null;
        });
    }

    public static <T> T waitingFor(String what, Supplier<T> step) {
        try {
            return step.get();
        } catch (DataAccessException e) {
            throw LockTimeouts.is(e) ? heldBy(what) : e;
        }
    }

    private static ConflictException heldBy(String what) {
        return refused("Something else held on to " + what
                + " for more than 5 seconds, so nothing was changed. Try again" + " when it has ended.");
    }

    /** What may be told and recorded: a database error quotes the statement and sometimes a record. */
    public static RuntimeException worded(String pluginId, RuntimeException e) {
        if (e instanceof ConflictException || e instanceof StalePreviewException) {
            return e;
        }
        if (e instanceof KeeperUnavailableException) {
            return refused(e.getMessage());
        }
        if (e instanceof DataAccessException database && LockTimeouts.is(database)) {
            return heldBy("what this needs");
        }
        if (e instanceof QueryTimeoutException) {
            return refused("The database took too long, so nothing was changed. Try again.");
        }
        log.warn(
                "audit-hand-over plugin={} not done: {} at {}",
                pluginId,
                e.getClass().getSimpleName(),
                e.getStackTrace().length == 0 ? "?" : e.getStackTrace()[0]);
        return new IllegalStateException("The audit records could not be taken over ("
                + e.getClass().getSimpleName() + "). Nothing was changed.");
    }

    /** One switch: what it does in the transaction, and that the plugin is let go on once that has ended. */
    private final class Run implements Taking {

        private final Plugin plugin;
        private final AuditEvent event;
        private final Work work;
        private volatile boolean committing;
        private volatile boolean committed;
        private boolean closed;
        private String error = "The plugin was not stopped, so nothing was changed.";

        Run(Plugin plugin, AuditEvent event, Work work) {
            this.plugin = plugin;
            this.event = event;
            this.work = work;
        }

        @Override
        public void takeOver(String leaving) {
            if (!plugin.id.equals(leaving)) {
                return;
            }
            jdbc.execute("SET LOCAL lock_timeout = '5s'");
            jdbc.execute("SET LOCAL statement_timeout = '20s'");
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    step(() -> {
                        plugin.requireStandsStill();
                        requireInTime();
                    });
                    committing = true;
                }

                @Override
                public void afterCompletion(int status) {
                    committed = status == STATUS_COMMITTED;
                    // At once: closing the plugin's runtime can take a while.
                    plugin.close();
                }
            });
            step(() -> {
                work.takeOver().run();
                requireInTime();
            });
        }

        private void step(Runnable step) {
            try {
                step.run();
            } catch (RuntimeException e) {
                RuntimeException told = worded(plugin.id, e);
                error = told.getMessage();
                throw told;
            }
        }

        /** Later the plugin could have gone on by itself, and entries would be missing. */
        private void requireInTime() {
            if (clock.instant().isAfter(plugin.commitBy)) {
                throw refused("It took too long, so nothing was changed and the plugin goes on. Try again.");
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            plugin.close();
            if (committed || committing && happened()) {
                Object detail = work.afterwards().get();
                audit.finish(event, false, 1, null, detail);
            } else if (committing) {
                // A connection that is lost at the commit does not say whether that was still carried out.
                audit.inDoubt(event, UNKNOWN);
            } else {
                audit.fail(event, error);
            }
        }

        private boolean happened() {
            try {
                return work.happened().getAsBoolean();
            } catch (RuntimeException _) {
                return false;
            }
        }
    }
}
