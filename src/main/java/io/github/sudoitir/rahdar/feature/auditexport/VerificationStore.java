package io.github.sudoitir.rahdar.feature.auditexport;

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
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The verifications: the one that runs, which the database allows once, and the last ones that ended. */
@Component
@RequiredArgsConstructor
class VerificationStore {

    static final int KEPT = 100;

    private static final String SELECT = """
            SELECT id, status, requested_by, requested_at, finished_at, heads::text, progress::text, audit_event_id, version
            FROM audit_chain_verification""";

    /** A field that a later release adds is not in what an earlier one stored. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final JdbcTemplate jdbc;

    /** It throws {@code DuplicateKeyException} when one is running. */
    void add(Verification v) {
        jdbc.update(
                """
                INSERT INTO audit_chain_verification (id, status, requested_by, requested_at, heads, progress, audit_event_id)
                VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?)""",
                v.id(),
                v.status().name(),
                v.requestedBy(),
                Timestamp.from(v.requestedAt()),
                JSON.writeValueAsString(v.heads()),
                JSON.writeValueAsString(v.progress()),
                v.auditEventId());
        jdbc.update("""
                DELETE FROM audit_chain_verification WHERE status <> 'RUNNING' AND recorded AND id NOT IN
                    (SELECT id FROM audit_chain_verification ORDER BY id DESC LIMIT ?)""", KEPT);
    }

    Optional<Verification> running() {
        return jdbc.query(SELECT + " WHERE status = 'RUNNING'", (rs, _) -> verification(rs)).stream()
                .findFirst();
    }

    Optional<Verification> get(UUID id) {
        return jdbc.query(SELECT + " WHERE id = ?", (rs, _) -> verification(rs), id).stream()
                .findFirst();
    }

    /** The newest first, from the one before {@code before} on; null for the newest. */
    List<Verification> list(UUID before, int limit) {
        return jdbc.query(
                SELECT + " WHERE (?::uuid IS NULL OR id < ?::uuid) ORDER BY id DESC LIMIT ?",
                (rs, _) -> verification(rs),
                before,
                before,
                limit);
    }

    /** False when it no longer runs, or another replica went on with it. */
    boolean save(Verification v, VerificationProgress progress) {
        return jdbc.update(
                        "UPDATE audit_chain_verification SET progress = ?::jsonb, version = version + 1"
                                + " WHERE id = ? AND version = ? AND status = 'RUNNING'",
                        JSON.writeValueAsString(progress),
                        v.id(),
                        v.version())
                > 0;
    }

    /** False when it had ended. */
    boolean finish(UUID id, AuditVerificationStatus status, Instant at) {
        return jdbc.update(
                        "UPDATE audit_chain_verification SET status = ?, finished_at = ?, version = version + 1"
                                + " WHERE id = ? AND status = 'RUNNING'",
                        status.name(),
                        Timestamp.from(at),
                        id)
                > 0;
    }

    /** The audit event of this one has its outcome. */
    void recorded(UUID id) {
        jdbc.update("UPDATE audit_chain_verification SET recorded = true WHERE id = ?", id);
    }

    /** Those that ended before {@code before} and whose audit event was not given its outcome, because it stopped there. */
    List<Verification> unrecorded(Instant before) {
        return jdbc.query(
                SELECT + " WHERE status <> 'RUNNING' AND NOT recorded AND finished_at < ? ORDER BY id",
                (rs, _) -> verification(rs),
                Timestamp.from(before));
    }

    private static Verification verification(ResultSet rs) throws SQLException {
        Timestamp finished = rs.getTimestamp("finished_at");
        return new Verification(
                rs.getObject("id", UUID.class),
                AuditVerificationStatus.valueOf(rs.getString("status")),
                rs.getString("requested_by"),
                rs.getTimestamp("requested_at").toInstant(),
                finished == null ? null : finished.toInstant(),
                List.of(JSON.readValue(rs.getString("heads"), ChainHead[].class)),
                JSON.readValue(rs.getString("progress"), VerificationProgress.class),
                rs.getObject("audit_event_id", Long.class),
                rs.getInt("version"));
    }
}
