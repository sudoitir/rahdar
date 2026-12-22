package io.github.sudoitir.rahdar.support;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.transaction.support.TransactionTemplate;

/** Two changes at the same moment: one has written its rows and not committed when the other starts. */
public final class RowRace {

    private RowRace() {}

    /** {@link #against(TransactionTemplate, JdbcTemplate, Runnable, Runnable, Runnable)} with nothing to look at. */
    public static Throwable against(
            TransactionTemplate transactions, JdbcTemplate jdbc, Runnable write, Runnable change) {
        return against(transactions, jdbc, write, change, () -> {});
    }

    /**
     * Runs {@code write} in a transaction, starts {@code change} as the current user while it is open, waits until the
     * change waits for one of its rows, runs {@code whileItWaits} in the same transaction, and commits.
     *
     * @return what the change threw, or null when it went through
     */
    public static Throwable against(
            TransactionTemplate transactions,
            JdbcTemplate jdbc,
            Runnable write,
            Runnable change,
            Runnable whileItWaits) {
        CompletableFuture<Throwable> outcome = new CompletableFuture<>();
        transactions.executeWithoutResult(_ -> {
            write.run();
            Thread.ofVirtual().start(new DelegatingSecurityContextRunnable(() -> {
                try {
                    change.run();
                    outcome.complete(null);
                } catch (RuntimeException e) {
                    outcome.complete(e);
                }
            }));
            Integer self = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
            for (int i = 0; i < 200 && !outcome.isDone(); i++) {
                // Not pg_stat_activity: a transaction keeps its first reading of that, without a connection opened
                // since.
                Integer waiting = jdbc.queryForObject(
                        "SELECT count(*) FROM pg_locks WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid))",
                        Integer.class,
                        self);
                if (waiting != null && waiting > 0) {
                    whileItWaits.run();
                    return;
                }
                pause();
            }
            throw new AssertionError("The change never met the row the other one holds.");
        });
        try {
            return outcome.get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("The change did not end once the other one had.", e);
        }
    }

    private static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
