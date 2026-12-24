package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The tables of the chain (ADR-0306). Whoever writes locks its one state row first, so there is one writer at a time. */
@Component
class ChainStore extends ReadableChain {

    private static final String STATE = """
            SELECT running, switched_at, switched_by, head_seq, head_hash, accounted_to, first_seq, boundary_hash,
                   purged_txid, purged_seq, purged_at
            FROM audit_chain""";

    ChainStore(JdbcTemplate jdbc) {
        super(jdbc, "audit_chain_entry");
    }

    // ---- the state -----------------------------------------------------------------------------------

    @Override
    ChainState state() {
        return jdbc.queryForObject(STATE, (rs, _) -> state(rs));
    }

    /** The state, which nobody else changes until the transaction ends. */
    ChainState lock() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "The lock of the audit chain lasts as long as a transaction, and there is none.");
        }
        return jdbc.queryForObject(STATE + " FOR UPDATE", (rs, _) -> state(rs));
    }

    void saveHead(long seq, String hash, Instant accountedTo) {
        jdbc.update(
                "UPDATE audit_chain SET head_seq = ?, head_hash = ?, accounted_to = ?",
                seq,
                hash,
                accountedTo == null ? null : Timestamp.from(accountedTo));
    }

    /** An empty chain begins after this place in the trail. */
    void saveBeginning(AuditPosition from) {
        jdbc.update("UPDATE audit_chain SET purged_txid = ?, purged_seq = ?", from.txid(), from.seq());
    }

    void saveRunning(boolean running, Instant at, String by) {
        jdbc.update(
                "UPDATE audit_chain SET running = ?, switched_at = ?, switched_by = ?",
                running,
                Timestamp.from(at),
                by);
    }

    /** The chain goes on after the entries that have just taken the place of its own. It is on from then on. */
    void continueFrom(
            long firstSeq,
            String boundaryHash,
            AuditPosition purged,
            long headSeq,
            String headHash,
            Instant accountedTo,
            Instant at,
            String by) {
        jdbc.update(
                """
                UPDATE audit_chain SET running = true, switched_at = ?, switched_by = ?, head_seq = ?, head_hash = ?,
                    accounted_to = ?, first_seq = ?, boundary_hash = ?, purged_txid = ?, purged_seq = ?, purged_at = NULL""",
                Timestamp.from(at),
                by,
                headSeq,
                headHash,
                accountedTo == null ? null : Timestamp.from(accountedTo),
                firstSeq,
                boundaryHash,
                purged.txid(),
                purged.seq());
    }

    // ---- entries -------------------------------------------------------------------------------------

    void add(List<ChainEntry> entries) {
        jdbc.batchUpdate(
                "INSERT INTO audit_chain_entry (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                entries.stream()
                        .map(e -> new Object[] {
                            e.seq(),
                            e.kind().name(),
                            e.position() == null ? null : e.position().txid(),
                            e.position() == null ? null : e.position().seq(),
                            e.eventId(),
                            Timestamp.from(e.ts()),
                            e.prevHash(),
                            e.hash(),
                            e.body()
                        })
                        .toList());
    }

    /**
     * The entries after {@code seq}, in order, that are about a record behind {@code position} or about none. A destination
     * starts at a place in the trail that the chain may not have reached yet.
     */
    List<ChainEntry> after(long seq, AuditPosition position, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM audit_chain_entry"
                        + " WHERE seq > ? AND (pos_txid IS NULL OR (pos_txid, pos_seq) > (?, ?)) ORDER BY seq LIMIT ?",
                (rs, _) -> entry(rs),
                seq,
                position.txid(),
                position.seq(),
                limit);
    }

    /** The entries before {@code seq}, the newest first. */
    List<ChainEntry> before(long seq, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM audit_chain_entry WHERE seq < ? ORDER BY seq DESC LIMIT ?",
                (rs, _) -> entry(rs),
                seq,
                limit);
    }

    /**
     * The oldest entry that was written at {@code from} or later: none before it was. Empty when all are older. It reads all that
     * are, so it may take longer than other questions: the times follow the numbers, but nothing promises that they never go
     * back, and an index for this alone would cost every record.
     */
    Optional<ChainEntry> firstSince(Instant from) {
        return StatementTimeout.inLongTransaction(
                jdbc,
                () -> jdbc
                        .query(
                                "SELECT seq, kind, pos_txid, pos_seq, event_id, ts, prev_hash, hash, '' AS body FROM audit_chain_entry"
                                        + " WHERE ts >= ? ORDER BY seq LIMIT 1",
                                (rs, _) -> entry(rs),
                                Timestamp.from(from))
                        .stream()
                        .findFirst());
    }

    /** Which of these places in the trail have an entry. */
    Set<AuditPosition> chained(AuditPosition after, AuditPosition through) {
        return new HashSet<>(jdbc.query(
                "SELECT pos_txid, pos_seq FROM audit_chain_entry"
                        + " WHERE kind = 'EVENT' AND (pos_txid, pos_seq) > (?, ?) AND (pos_txid, pos_seq) <= (?, ?)",
                (rs, _) -> new AuditPosition(rs.getLong(1), rs.getLong(2)),
                after.txid(),
                after.seq(),
                through.txid(),
                through.seq()));
    }

    // ---- retention -----------------------------------------------------------------------------------

    /**
     * Removes the oldest entries that were written before {@code cutoff}, at most {@code limit}, and keeps the hash the
     * oldest one left links to. The newest entry stays, because the next one links to it, and so does the first one that
     * {@code waits} is true for, with all that follow it.
     *
     * @return what was removed, without the bodies
     */
    List<ChainEntry> removeOldest(Instant cutoff, int limit, Instant now, Predicate<ChainEntry> waits) {
        ChainState state = lock();
        List<ChainEntry> old = jdbc
                .query(
                        "SELECT seq, kind, pos_txid, pos_seq, event_id, ts, prev_hash, hash, '' AS body FROM audit_chain_entry"
                                + " WHERE seq < ? ORDER BY seq LIMIT ?",
                        (rs, _) -> entry(rs),
                        state.headSeq(),
                        limit)
                .stream()
                .takeWhile(e -> e.ts().isBefore(cutoff) && !waits.test(e))
                .toList();
        if (old.isEmpty()) {
            return old;
        }
        AuditPosition purged = old.reversed().stream()
                .map(ChainEntry::position)
                .filter(p -> p != null)
                .findFirst()
                .orElse(state.purgedPosition());
        ChainEntry last = old.getLast();
        jdbc.update(
                "UPDATE audit_chain SET first_seq = ?, boundary_hash = ?, purged_txid = ?, purged_seq = ?, purged_at = ?",
                last.seq() + 1,
                last.hash(),
                purged.txid(),
                purged.seq(),
                Timestamp.from(now));
        jdbc.update("DELETE FROM audit_chain_entry WHERE seq <= ?", last.seq());
        return old;
    }

    /**
     * How many entries {@link #removeOldest} would remove in all, when those after {@code delivered} that were written at
     * {@code waitsSince} or later wait.
     */
    long countOldest(Instant cutoff, long delivered, Instant waitsSince) {
        Long rows = jdbc.queryForObject("""
                SELECT count(*) FROM audit_chain_entry
                WHERE seq < least((SELECT head_seq FROM audit_chain),
                    coalesce((SELECT seq FROM audit_chain_entry WHERE ts >= ? OR (seq > ? AND ts >= ?) ORDER BY seq LIMIT 1),
                        9223372036854775807))""", Long.class, Timestamp.from(cutoff), delivered, Timestamp.from(waitsSince));
        return rows == null ? 0 : rows;
    }

    // ---- rows ----------------------------------------------------------------------------------------

    private static ChainState state(ResultSet rs) throws SQLException {
        return new ChainState(
                rs.getBoolean("running"),
                instant(rs, "switched_at"),
                rs.getString("switched_by"),
                rs.getLong("head_seq"),
                rs.getString("head_hash"),
                instant(rs, "accounted_to"),
                rs.getLong("first_seq"),
                rs.getString("boundary_hash"),
                new AuditPosition(rs.getLong("purged_txid"), rs.getLong("purged_seq")),
                instant(rs, "purged_at"));
    }
}
