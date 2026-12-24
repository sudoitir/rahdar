package io.github.sudoitir.rahdar.feature.requests;

import io.github.sudoitir.rahdar.feature.requests.ResourceRequest.State;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The {@code resource_request} table. */
@Repository
@RequiredArgsConstructor
class ResourceRequests {

    private static final String SELECT = """
            SELECT id, cluster_id, resource_type, kind, name, reason, requested_by, requested_by_name, requested_at,
                   state, answered_by_name, answered_at, answer, access, team_id,
                   (SELECT t.name FROM team t WHERE t.id = team_id) AS team_name
            FROM resource_request""";

    private final JdbcTemplate jdbc;

    /** The new request's id, for a team's access when {@code accessFor} names one; nothing when the same user already has an open one for the name. */
    Optional<Long> open(
            UUID clusterId,
            ResourceType type,
            String kind,
            String name,
            String reason,
            UUID by,
            String byName,
            UUID accessFor) {
        return jdbc
                .queryForList(
                        """
                        INSERT INTO resource_request
                            (cluster_id, resource_type, kind, name, reason, requested_by, requested_by_name, access,
                             team_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (requested_by, cluster_id, resource_type, name) WHERE state = 'OPEN' DO NOTHING
                        RETURNING id""",
                        Long.class,
                        clusterId,
                        type.name(),
                        kind,
                        name,
                        reason,
                        by,
                        byName,
                        accessFor != null,
                        accessFor)
                .stream()
                .findFirst();
    }

    int openOf(UUID userId) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM resource_request WHERE requested_by = ? AND state = 'OPEN'",
                Integer.class,
                userId);
        return n == null ? 0 : n;
    }

    Optional<ResourceRequest> find(long id) {
        return jdbc.query(SELECT + " WHERE id = ?", ResourceRequests::row, id).stream()
                .findFirst();
    }

    /** Every open one for the team's access on the cluster, oldest first. */
    List<ResourceRequest> openAccessOf(UUID clusterId, UUID teamId) {
        return jdbc.query(
                SELECT + " WHERE cluster_id = ? AND team_id = ? AND access AND state = 'OPEN' ORDER BY id",
                ResourceRequests::row,
                clusterId,
                teamId);
    }

    /** Every open one to create the name, oldest first. */
    List<ResourceRequest> openFor(UUID clusterId, ResourceType type, String name) {
        return jdbc.query(
                SELECT
                        + " WHERE cluster_id = ? AND resource_type = ? AND name = ? AND NOT access AND state = 'OPEN' ORDER BY id",
                ResourceRequests::row,
                clusterId,
                type.name(),
                name);
    }

    /** The newest open or closed ones, whoever asked. */
    List<ResourceRequest> newest(boolean open, int limit) {
        return jdbc.query(
                SELECT + " WHERE state " + (open ? "=" : "<>") + " 'OPEN' ORDER BY id DESC LIMIT ?",
                ResourceRequests::row,
                limit);
    }

    /** Whether this call closed it; false when someone else had. */
    boolean close(long id, State state, String byName, String answer) {
        return jdbc.update("""
                        UPDATE resource_request SET state = ?, answered_by_name = ?, answered_at = now(), answer = ?
                        WHERE id = ? AND state = 'OPEN'""", state.name(), byName, answer, id) > 0;
    }

    private static ResourceRequest row(ResultSet rs, int i) throws SQLException {
        return new ResourceRequest(
                rs.getLong("id"),
                rs.getObject("cluster_id", UUID.class),
                ResourceType.valueOf(rs.getString("resource_type")),
                rs.getString("kind"),
                rs.getString("name"),
                rs.getString("reason"),
                rs.getObject("requested_by", UUID.class),
                rs.getString("requested_by_name"),
                rs.getTimestamp("requested_at").toInstant(),
                State.valueOf(rs.getString("state")),
                rs.getString("answered_by_name"),
                instant(rs.getTimestamp("answered_at")),
                rs.getString("answer"),
                rs.getBoolean("access"),
                team(rs.getObject("team_id", UUID.class), rs.getString("team_name")));
    }

    private static TeamRef team(UUID id, String name) {
        return id == null || name == null ? null : new TeamRef(id, name);
    }

    private static Instant instant(Timestamp at) {
        return at == null ? null : at.toInstant();
    }
}
