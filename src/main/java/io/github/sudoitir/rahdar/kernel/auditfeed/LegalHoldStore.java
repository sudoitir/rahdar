package io.github.sudoitir.rahdar.kernel.auditfeed;

import static io.github.sudoitir.rahdar.kernel.auditfeed.AuditHoldSql.timestamp;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The legal holds and their releases, two tables that only grow, and the lock with which changing them and deleting audit
 * records take turns.
 */
@Component
@RequiredArgsConstructor
public class LegalHoldStore {

    static final String LOCK = "audit.legal-holds";

    private static final String SELECT = """
            SELECT h.id, h.reason, h.from_ts, h.to_ts, h.cluster_id, h.username, h.action, h.target_type, h.target_name,
                   h.cluster_name, h.placed_by, h.placed_by_username, h.placed_at,
                   r.released_by, r.released_by_username, r.released_at, r.reason AS release_reason
            FROM audit_legal_hold h LEFT JOIN audit_legal_hold_release r ON r.hold_id = h.id""";

    private final JdbcTemplate jdbc;

    /**
     * Until the current transaction ends, nobody else places or releases a hold or deletes an audit record. Taking it
     * again in the same transaction is free.
     */
    void lock() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "The lock of the legal holds lasts as long as a transaction, and there is none.");
        }
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))", _ -> {}, LOCK);
    }

    List<LegalHold> listActive() {
        return jdbc.query(SELECT + " WHERE r.hold_id IS NULL ORDER BY h.id", (rs, _) -> hold(rs));
    }

    /** What every active hold covers. It throws when that cannot be read. */
    List<AuditHold> active() {
        return listActive().stream().map(LegalHold::records).toList();
    }

    int countActive() {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM audit_legal_hold h WHERE NOT EXISTS"
                        + " (SELECT 1 FROM audit_legal_hold_release r WHERE r.hold_id = h.id)",
                Integer.class);
        return count == null ? 0 : count;
    }

    Optional<LegalHold> get(UUID id) {
        return jdbc.query(SELECT + " WHERE h.id = ?", (rs, _) -> hold(rs), id).stream()
                .findFirst();
    }

    /**
     * Holds from the newest to the oldest.
     *
     * @param active only the active ones, or only the released ones; null for both
     * @param after the last hold of the page before, or null for the first page
     */
    List<LegalHold> list(Boolean active, LegalHold after, int limit) {
        Timestamp placedAt = after == null ? null : Timestamp.from(after.placedAt());
        return jdbc.query(
                SELECT
                        + " WHERE (?::boolean IS NULL OR (r.hold_id IS NULL) = ?::boolean)"
                        + " AND (?::timestamptz IS NULL OR (h.placed_at, h.id) < (?::timestamptz, ?::uuid))"
                        + " ORDER BY h.placed_at DESC, h.id DESC LIMIT ?",
                (rs, _) -> hold(rs),
                active,
                active,
                placedAt,
                placedAt,
                after == null ? null : after.id(),
                limit);
    }

    /**
     * Adds a hold as it is, with its id, author and times, and its release when it has one. It takes the {@link #lock}
     * itself, so that no way of adding one can miss a purge. How many there may be, and whether an older release runs, is
     * for the caller to check under the same lock.
     */
    void add(LegalHold hold) {
        lock();
        AuditHold records = hold.records();
        jdbc.update(
                """
                INSERT INTO audit_legal_hold (id, reason, from_ts, to_ts, cluster_id, username, action, target_type,
                    target_name, cluster_name, placed_by, placed_by_username, placed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                hold.id(),
                hold.reason(),
                timestamp(records.from()),
                timestamp(records.to()),
                records.clusterId(),
                records.username(),
                records.action(),
                records.targetType(),
                records.targetName(),
                hold.clusterName(),
                hold.placedBy(),
                hold.placedByUsername(),
                Timestamp.from(hold.placedAt()));
        if (hold.release() != null) {
            release(hold.id(), hold.release());
        }
    }

    /**
     * Takes the {@link #lock} itself, as {@link #add} does.
     *
     * @return false when the hold was released before
     */
    boolean release(UUID id, LegalHold.Release release) {
        lock();
        return jdbc.update(
                        "INSERT INTO audit_legal_hold_release (hold_id, released_by, released_by_username, released_at, reason)"
                                + " VALUES (?, ?, ?, ?, ?) ON CONFLICT (hold_id) DO NOTHING",
                        id,
                        release.releasedBy(),
                        release.releasedByUsername(),
                        Timestamp.from(release.releasedAt()),
                        release.reason())
                > 0;
    }

    /** What the newest audit record of a cluster calls it; empty when no record names the cluster. */
    List<String> recordedClusterName(UUID clusterId) {
        return jdbc.queryForList(
                "SELECT cluster_name FROM audit_event WHERE cluster_id = ? ORDER BY ts DESC LIMIT 1",
                String.class,
                clusterId);
    }

    /** The name of the account in the spelling that its new audit records have; accounts differ in more than upper and lower case. */
    Optional<String> accountName(String username) {
        return jdbc
                .queryForList("SELECT username FROM app_user WHERE lower(username) = lower(?)", String.class, username)
                .stream()
                .findFirst();
    }

    private static LegalHold hold(ResultSet rs) throws SQLException {
        Instant releasedAt = instant(rs, "released_at");
        return new LegalHold(
                rs.getObject("id", UUID.class),
                rs.getString("reason"),
                new AuditHold(
                        instant(rs, "from_ts"),
                        instant(rs, "to_ts"),
                        rs.getObject("cluster_id", UUID.class),
                        rs.getString("username"),
                        rs.getString("action"),
                        rs.getString("target_type"),
                        rs.getString("target_name")),
                rs.getString("cluster_name"),
                rs.getObject("placed_by", UUID.class),
                rs.getString("placed_by_username"),
                instant(rs, "placed_at"),
                releasedAt == null
                        ? null
                        : new LegalHold.Release(
                                rs.getObject("released_by", UUID.class),
                                rs.getString("released_by_username"),
                                releasedAt,
                                rs.getString("release_reason")));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
