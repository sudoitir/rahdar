package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Which plugins hand their audit records over or have done so, and how far the copy of the chain is (ADR-0308). */
@Component
@RequiredArgsConstructor
public class AuditHandOvers {

    private static final String SELECT = """
            SELECT plugin_id, started_at, started_by, done_at, first_seq, boundary_hash, purged_txid, purged_seq, copied_seq,
                   copied_hash, compared_seq, problem
            FROM audit_hand_over""";

    /**
     * @param doneAt when the product went on with it; null while it is being copied
     * @param firstSeq the first entry that is copied, which links to {@code boundaryHash}
     * @param purged the position up to which records have no entry
     * @param copiedSeq the last entry that is here
     * @param comparedSeq up to which entry of the product's own chain it is known that the copy has its record too
     * @param problem why the copy does not go on; null when it does
     */
    public record HandOver(
            String pluginId,
            Instant startedAt,
            String startedBy,
            Instant doneAt,
            long firstSeq,
            String boundaryHash,
            AuditPosition purged,
            long copiedSeq,
            String copiedHash,
            long comparedSeq,
            String problem) {

        public boolean done() {
            return doneAt != null;
        }
    }

    /** @param holdsRecords whether it may hold audit records back */
    public record Installed(boolean active, boolean holdsRecords) {}

    private final JdbcTemplate jdbc;

    public List<HandOver> all() {
        return jdbc.query(SELECT + " ORDER BY plugin_id", (rs, _) -> row(rs));
    }

    public Optional<HandOver> find(String pluginId) {
        return jdbc.query(SELECT + " WHERE plugin_id = ?", (rs, _) -> row(rs), pluginId).stream()
                .findFirst();
    }

    /** It, which nobody else changes until the transaction ends. */
    public Optional<HandOver> lock(String pluginId) {
        return jdbc.query(SELECT + " WHERE plugin_id = ? FOR UPDATE", (rs, _) -> row(rs), pluginId).stream()
                .findFirst();
    }

    public void start(String pluginId, Instant at, String by, long firstSeq, String boundaryHash, AuditPosition purged) {
        jdbc.update(
                """
                INSERT INTO audit_hand_over (started_at, first_seq, purged_txid, purged_seq, copied_seq, plugin_id, started_by,
                    boundary_hash, copied_hash)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                Timestamp.from(at),
                firstSeq,
                purged.txid(),
                purged.seq(),
                firstSeq - 1,
                pluginId,
                by,
                boundaryHash,
                boundaryHash);
    }

    /** Begins the copy anew from another first entry. */
    public void restart(String pluginId, long firstSeq, String boundaryHash, AuditPosition purged) {
        jdbc.update(
                """
                UPDATE audit_hand_over SET first_seq = ?, boundary_hash = ?, purged_txid = ?, purged_seq = ?, copied_seq = ?,
                    copied_hash = ?, compared_seq = 0, problem = NULL
                WHERE plugin_id = ?""",
                firstSeq,
                boundaryHash,
                purged.txid(),
                purged.seq(),
                firstSeq - 1,
                boundaryHash,
                pluginId);
    }

    public void copied(String pluginId, long seq, String hash) {
        jdbc.update(
                "UPDATE audit_hand_over SET copied_seq = ?, copied_hash = ?, problem = NULL WHERE plugin_id = ?",
                seq,
                hash,
                pluginId);
    }

    public void compared(String pluginId, long seq) {
        jdbc.update("UPDATE audit_hand_over SET compared_seq = ? WHERE plugin_id = ?", seq, pluginId);
    }

    public void problem(String pluginId, String problem) {
        jdbc.update(
                "UPDATE audit_hand_over SET problem = ? WHERE plugin_id = ? AND problem IS DISTINCT FROM ?",
                problem,
                pluginId,
                problem);
    }

    public void done(String pluginId, Instant at) {
        jdbc.update(
                "UPDATE audit_hand_over SET done_at = ?, problem = NULL WHERE plugin_id = ?",
                Timestamp.from(at),
                pluginId);
    }

    public void delete(String pluginId) {
        jdbc.update("DELETE FROM audit_hand_over WHERE plugin_id = ?", pluginId);
    }

    /** What the installed plugin declares; empty when it is not installed. */
    public Optional<Installed> installed(String pluginId) {
        return jdbc
                .query(
                        """
                        SELECT status IN ('active', 'activating'),
                               coalesce((descriptor->'audit'->>'retentionHold')::boolean, false)
                        FROM plugin_install WHERE id = ? AND status <> 'uninstalled'""",
                        (rs, _) -> new Installed(rs.getBoolean(1), rs.getBoolean(2)),
                        pluginId)
                .stream()
                .findFirst();
    }

    private static HandOver row(ResultSet rs) throws SQLException {
        Timestamp done = rs.getTimestamp("done_at");
        return new HandOver(
                rs.getString("plugin_id"),
                rs.getTimestamp("started_at").toInstant(),
                rs.getString("started_by"),
                done == null ? null : done.toInstant(),
                rs.getLong("first_seq"),
                rs.getString("boundary_hash"),
                new AuditPosition(rs.getLong("purged_txid"), rs.getLong("purged_seq")),
                rs.getLong("copied_seq"),
                rs.getString("copied_hash"),
                rs.getLong("compared_seq"),
                rs.getString("problem"));
    }
}
