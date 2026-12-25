package io.github.sudoitir.rahdar.platform.pluginclusters;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * How often a connection may be checked, on all replicas together. A refused sign-in counts far more than another check, so
 * that nobody guesses a service's password through Rahdar. An attempt is counted before it is made: many at once are no way
 * around it.
 */
@Component
class CheckLimits {

    static final Duration WINDOW = Duration.ofMinutes(15);
    static final Duration BETWEEN_LOOKS = Duration.ofSeconds(10);
    static final Duration AFTER_REFUSED_LOOK = Duration.ofMinutes(5);
    static final int CHECKS = 60;
    static final int REFUSED_BY_USER = 5;
    static final int REFUSED_BY_ANYONE = 20;

    private static final String TAKE = """
            INSERT INTO plugin_cluster_check_window AS w (ends_at, count, key)
            VALUES (now() + make_interval(secs => ?), 1, ?)
            ON CONFLICT (key) DO UPDATE SET
                count = CASE WHEN w.ends_at <= now() THEN 1 ELSE w.count + 1 END,
                ends_at = CASE WHEN w.ends_at <= now() THEN EXCLUDED.ends_at ELSE w.ends_at END
            WHERE w.ends_at <= now() OR w.count < ?
            """;

    private final JdbcTemplate jdbc;
    /** Commits on its own: a check that fails still counts. */
    private final TransactionTemplate ownTransaction;

    CheckLimits(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** One counted check. */
    final class Attempt {
        private final List<String> signIns;

        private Attempt(List<String> signIns) {
            this.signIns = signIns;
        }

        /** The service did not refuse the sign-in, so this was no guess that failed. */
        void notRefused() {
            giveBack(signIns);
        }
    }

    /** @throws TooManyChecksException when the user checked too often lately */
    void count(UUID user) {
        take("checks|" + user, CHECKS);
    }

    /**
     * @param servers whom the sign-in is shown to, as far as it is known
     * @param all whether these are all. If not, the user's refusals by this kind count together too, but nobody else's, as
     *     those need not be of the same service
     * @throws TooManyChecksException when there were too many lately
     */
    Attempt begin(UUID user, String kind, List<String> servers, boolean all) {
        List<String> taken = new ArrayList<>();
        List<String> counted = new ArrayList<>(servers);
        if (!all) {
            counted.add("");
        }
        for (String server : counted) {
            String target = kind + "|" + server;
            if (!tryTake("refused|" + user + "|" + target, REFUSED_BY_USER)) {
                giveBack(taken);
                throw new TooManyChecksException(WINDOW);
            }
            taken.add("refused|" + user + "|" + target);
            if (server.isEmpty()) {
                continue;
            }
            if (!tryTake("refused|" + target, REFUSED_BY_ANYONE)) {
                giveBack(taken);
                throw new TooManyChecksException(WINDOW);
            }
            taken.add("refused|" + target);
        }
        return new Attempt(taken);
    }

    /** Whether this registration was not looked at on request a moment ago, nor refused the sign-in lately. */
    boolean mayLook(UUID cluster, long revision) {
        return tryTake(look(cluster, revision), 1, BETWEEN_LOOKS);
    }

    /** Asking again soon could lock the account; a corrected registration has another revision. */
    void lookRefused(UUID cluster, long revision) {
        ownTransaction.executeWithoutResult(_ -> jdbc.update(
                "UPDATE plugin_cluster_check_window SET ends_at = now() + make_interval(secs => ?) WHERE key = ?",
                (double) AFTER_REFUSED_LOOK.toSeconds(),
                look(cluster, revision)));
    }

    private static String look(UUID cluster, long revision) {
        return "look|" + cluster + "|" + revision;
    }

    private void take(String key, int most) {
        if (!tryTake(key, most)) {
            throw new TooManyChecksException(WINDOW);
        }
    }

    private boolean tryTake(String key, int most) {
        return tryTake(key, most, WINDOW);
    }

    private boolean tryTake(String key, int most, Duration window) {
        return Boolean.TRUE.equals(ownTransaction.execute(_ -> {
            jdbc.update("DELETE FROM plugin_cluster_check_window WHERE ends_at < now() - interval '1 hour'");
            return jdbc.update(TAKE, (double) window.toSeconds(), key, most) > 0;
        }));
    }

    private void giveBack(List<String> keys) {
        ownTransaction.executeWithoutResult(_ -> keys.forEach(key -> jdbc.update(
                "UPDATE plugin_cluster_check_window SET count = count - 1 WHERE key = ? AND count > 0", key)));
    }
}
