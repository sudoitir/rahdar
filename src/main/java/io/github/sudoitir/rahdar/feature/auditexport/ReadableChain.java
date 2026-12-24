package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

/** A chain that a {@link Verifier} can read: the one in use, or the copy of one that a plugin hands over. */
@RequiredArgsConstructor
abstract class ReadableChain {

    protected static final String COLUMNS = "seq, kind, pos_txid, pos_seq, event_id, ts, prev_hash, hash, body";

    protected final JdbcTemplate jdbc;

    /** One of the two names there are, never anything from outside. */
    private final String table;

    abstract ChainState state();

    /** The entries after {@code seq} up to and with {@code through}, in order. */
    List<ChainEntry> after(long seq, long through, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM " + table + " WHERE seq > ? AND seq <= ? ORDER BY seq LIMIT ?",
                (rs, _) -> entry(rs),
                seq,
                through,
                limit);
    }

    /** The ids of the records with an entry up to {@code through}, from {@code fromEventId} on. */
    List<Long> eventIds(long fromEventId, long through, int limit) {
        return jdbc.queryForList(
                "SELECT DISTINCT event_id FROM " + table + " WHERE kind = 'EVENT' AND event_id >= ? AND seq <= ?"
                        + " ORDER BY event_id LIMIT ?",
                Long.class,
                fromEventId,
                through,
                limit);
    }

    /** All entries up to {@code through} of the records with an id in this range, each record's in order. */
    List<ChainEntry> versions(long fromEventId, long throughEventId, long through) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM " + table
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
                WHERE NOT EXISTS (SELECT 1 FROM %s e
                                  WHERE e.kind = 'EVENT' AND e.event_id = late.event_id AND e.seq < late.seq)""".formatted(table),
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

    /** The place in the trail up to which it is chained: every record at or before it had an entry. */
    AuditPosition newestPosition(ChainState state) {
        return positionAt(state.headSeq(), state);
    }

    /** The same for the chain up to and with {@code seq}. */
    AuditPosition positionAt(long seq, ChainState state) {
        return jdbc
                .query(
                        "SELECT pos_txid, pos_seq FROM " + table + " WHERE kind = 'EVENT' AND seq <= ?"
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
                "SELECT coalesce((SELECT seq FROM " + table + " WHERE kind = 'EVENT' AND (pos_txid, pos_seq) > (?, ?)"
                        + " ORDER BY pos_txid, pos_seq LIMIT 1), ?::bigint)",
                Long.class,
                position.txid(),
                position.seq(),
                state().headSeq() + 1);
        return seq == null ? 0 : seq;
    }

    Map<Long, String> hashes(Collection<Long> seqs) {
        Map<Long, String> found = new HashMap<>();
        jdbc.query(
                "SELECT seq, hash FROM " + table + " WHERE seq = ANY (?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", seqs.toArray())),
                rs -> {
                    found.put(rs.getLong(1), rs.getString(2));
                });
        return found;
    }

    protected static ChainEntry entry(ResultSet rs) throws SQLException {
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

    protected static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
