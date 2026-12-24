package io.github.sudoitir.rahdar.support;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.awaitility.Awaitility;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * An empty audit chain that only the test adds to: the jobs of this context, and of every other one that is cached, are
 * kept away as another replica would keep them.
 */
public final class AuditChainFixture implements AutoCloseable {

    private static final String FOLLOWER = "feature:auditexport";

    private final JdbcTemplate jdbc;
    private final List<SimpleLock> held = new ArrayList<>();

    public AuditChainFixture(JdbcTemplate jdbc, LockProvider locks) {
        this.jdbc = jdbc;
        // What other tests left of older releases would keep a destination from being added.
        jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now()"
                + " WHERE NOT ('audit-destinations' = ANY (capabilities))");
        for (String job : List.of("audit-chain", "audit-chain-verification", "audit-hand-over")) {
            Awaitility.await("the lock of " + job)
                    .atMost(Duration.ofSeconds(40))
                    .until(() -> locks.lock(
                                    new LockConfiguration(Instant.now(), job, Duration.ofMinutes(5), Duration.ZERO))
                            .map(held::add)
                            .orElse(false));
        }
        try {
            clear();
        } catch (RuntimeException e) {
            held.forEach(SimpleLock::unlock);
            throw e;
        }
    }

    /** Goes on from the end of the trail: the shared database has the records of every earlier test. */
    public void skipTheTrail() {
        // The whole trail is behind it, whatever the chain was told to begin with.
        jdbc.update("""
                UPDATE audit_receiver SET pos_txid = head.txid, pos_seq = head.seq
                FROM (SELECT pos_txid AS txid, pos_seq AS seq FROM audit_event e
                      ORDER BY e.pos_txid DESC, e.pos_seq DESC LIMIT 1) head
                WHERE plugin_id = ?""", FOLLOWER);
    }

    public boolean retentionWaits() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM audit_receiver WHERE plugin_id = ?)", Boolean.class, FOLLOWER));
    }

    public void clear() {
        // Before their places in the trail: the job of a cached context would give them new ones.
        jdbc.execute("TRUNCATE audit_destination");
        // With a hold there, the database refuses a change of what retention has removed.
        jdbc.execute("TRUNCATE audit_legal_hold_release, audit_legal_hold");
        jdbc.execute("TRUNCATE audit_chain_entry, audit_chain_incoming, audit_chain, audit_chain_verification,"
                + " audit_hand_over");
        jdbc.execute("INSERT INTO audit_chain DEFAULT VALUES");
        jdbc.update(
                "DELETE FROM audit_receiver WHERE plugin_id = ? OR starts_with(plugin_id, ?)",
                FOLLOWER,
                FOLLOWER + ":");
        jdbc.update("UPDATE audit_feed_state SET retained_from = NULL");
        jdbc.update("DELETE FROM audit_event WHERE target_type = 'AUDIT_CHAIN'");
    }

    @Override
    public void close() {
        try {
            clear();
        } finally {
            held.forEach(SimpleLock::unlock);
        }
    }
}
