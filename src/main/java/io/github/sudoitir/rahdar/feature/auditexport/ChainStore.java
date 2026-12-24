package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The tables of the chain (ADR-0306). Whoever writes locks its one state row first, so there is one writer at a time. */
@Component
@RequiredArgsConstructor
class ChainStore {

    private static final String STATE = """
            SELECT running, switched_at, switched_by, head_seq, head_hash, accounted_to, first_seq, boundary_hash,
                   purged_txid, purged_seq, purged_at
            FROM audit_chain""";

    private static final String COLUMNS = "seq, kind, pos_txid, pos_seq, event_id, ts, prev_hash, hash, body";

    private final JdbcTemplate jdbc;

    // ---- the state -----------------------------------------------------------------------------------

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

    /** The entries after {@code seq} up to and with {@code through}, in order. */
    List<ChainEntry> after(long seq, long through, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM audit_chain_entry WHERE seq > ? AND seq <= ? ORDER BY seq LIMIT ?",
                (rs, _) -> entry(rs),
                seq,
                through,
                limit);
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

    /** The ids of the records with an entry up to {@code through}, from {@code fromEventId} on. */
    List<Long> eventIds(long fromEventId, long through, int limit) {
        return jdbc.queryForList(
                "SELECT DISTINCT event_id FROM audit_chain_entry WHERE kind = 'EVENT' AND event_id >= ? AND seq <= ?"
                        + " ORDER BY event_id LIMIT ?",
                Long.class,
                fromEventId,
                through,
                limit);
    }

    /** All entries up to {@code through} of the records with an id in this range, each record's in order. */
    List<ChainEntry> versions(long fromEventId, long throughEventId, long through) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM audit_chain_entry"
                        + " WHERE kind = 'EVENT' AND event_id >= ? AND event_id <= ? AND seq <= ? ORDER BY event_id, seq",
                (rs, _) -> entry(rs),
                fromEventId,
                throughEventId,
                through);
    }

    /** How many of these entries are the oldest one there is of their record. */
    long countOldestOfTheirRecord(List<ChainEntry> entries) {
        if (entries.isEmpty()) {
            return 0;
        }
        Long count = jdbc.query(
                """
                SELECT count(*) FROM unnest(?::bigint[], ?::bigint[]) AS late(seq, event_id)
                WHERE NOT EXISTS (SELECT 1 FROM audit_chain_entry e
                                  WHERE e.kind = 'EVENT' AND e.event_id = late.event_id AND e.seq < late.seq)""",
                ps -> {
                    ps.setArray(
                            1,
                            ps.getConnection()
                                    .createArrayOf(
                                            "bigint",
                                            entries.stream()
                                                    .map(ChainEntry::seq)
                                                    .toArray()));
                    ps.setArray(
                            2,
                            ps.getConnection()
                                    .createArrayOf(
                                            "bigint",
                                            entries.stream()
                                                    .map(ChainEntry::eventId)
                                                    .toArray()));
                },
                rs -> rs.next() ? rs.getLong(1) : 0L);
        return count == null ? 0 : count;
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

    /** The place in the trail up to which it is chained: every record at or before it had an entry. */
    AuditPosition newestPosition(ChainState state) {
        return positionAt(state.headSeq(), state);
    }

    /** The same for the chain up to and with {@code seq}. */
    AuditPosition positionAt(long seq, ChainState state) {
        return jdbc
                .query(
                        "SELECT pos_txid, pos_seq FROM audit_chain_entry WHERE kind = 'EVENT' AND seq <= ?"
                                + " ORDER BY seq DESC LIMIT 1",
                        (rs, _) -> new AuditPosition(rs.getLong(1), rs.getLong(2)),
                        seq)
                .stream()
                .findFirst()
                .orElse(state.purgedPosition());
    }

    /** The number of the first entry of a record behind {@code position}, or the one that follows the newest entry. */
    long seqAfter(AuditPosition position) {
        Long seq = jdbc.queryForObject(
                "SELECT coalesce((SELECT seq FROM audit_chain_entry WHERE kind = 'EVENT' AND (pos_txid, pos_seq) > (?, ?)"
                        + " ORDER BY pos_txid, pos_seq LIMIT 1), (SELECT head_seq + 1 FROM audit_chain))",
                Long.class,
                position.txid(),
                position.seq());
        return seq == null ? 0 : seq;
    }

    Map<Long, String> hashes(Collection<Long> seqs) {
        Map<Long, String> found = new HashMap<>();
        jdbc.query(
                "SELECT seq, hash FROM audit_chain_entry WHERE seq = ANY (?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", seqs.toArray())),
                rs -> {
                    found.put(rs.getLong(1), rs.getString(2));
                });
        return found;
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

    private static ChainEntry entry(ResultSet rs) throws SQLException {
        Long txid = rs.getObject("pos_txid", Long.class);
        return new ChainEntry(
                rs.getLong("seq"),
                AuditChainEntryKind.valueOf(rs.getString("kind")),
                txid == null ? null : new AuditPosition(txid, rs.getLong("pos_seq")),
                rs.getObject("event_id", Long.class),
                instant(rs, "ts"),
                rs.getString("prev_hash"),
                rs.getString("hash"),
                rs.getString("body"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
