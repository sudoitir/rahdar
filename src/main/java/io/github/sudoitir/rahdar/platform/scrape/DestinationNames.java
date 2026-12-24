package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The names of each cluster's destinations (topics, addresses, exchanges) as the discovery tier last listed them
 * (ADR-0239), for a search that must not read the brokers. A failed read keeps the last names.
 */
@Component
@RequiredArgsConstructor
public class DestinationNames {

    /**
     * One name of a cluster's destinations, with its kind's id and its name for people.
     *
     * @param paths the full paths it was listed under, as {@link ResourceIds#subjectOf} writes them, one for each
     *     namespace that has the name; empty where the name is the whole path
     */
    public record Name(UUID clusterId, String kind, String kindLabel, String name, List<String> paths) {

        public Name {
            paths = List.copyOf(paths);
        }

        public Name(UUID clusterId, String kind, String kindLabel, String name) {
            this(clusterId, kind, kindLabel, name, List.of());
        }
    }

    private static final String MATCHING = """
            SELECT cluster_id, kind, kind_label, name, paths FROM destination_name
            WHERE cluster_id IN (:clusterIds) AND lower(name) LIKE :pattern ESCAPE '\\'
            ORDER BY name, cluster_id, kind LIMIT :limit OFFSET :offset
            """;

    private static final String OF_CLUSTER =
            "SELECT cluster_id, kind, kind_label, name, paths FROM destination_name WHERE cluster_id = :clusterId ORDER BY name, kind";

    private static final String EXISTS =
            "SELECT EXISTS (SELECT 1 FROM destination_name WHERE cluster_id = :clusterId AND name = :name)";

    private static final String STATUS =
            "SELECT destinations_read_at, destinations_failure FROM discovery_status WHERE cluster_id = :clusterId";

    private static final String UPSERT_ROW = """
            INSERT INTO destination_name (read_at, name, kind, kind_label, paths, cluster_id)
            VALUES (now(), :name, :kind, :kindLabel, :paths, :clusterId)
            ON CONFLICT (cluster_id, kind, name)
            DO UPDATE SET read_at = now(), kind_label = EXCLUDED.kind_label, paths = EXCLUDED.paths
            """;

    private static final String REAP = "DELETE FROM destination_name WHERE cluster_id = :clusterId AND read_at < now()";

    private static final String MARK_READ = """
            INSERT INTO discovery_status (destinations_read_at, destinations_failure, cluster_id)
            VALUES (now(), NULL, :clusterId)
            ON CONFLICT (cluster_id) DO UPDATE SET destinations_read_at = now(), destinations_failure = NULL
            """;

    private static final String MARK_FAILED = """
            INSERT INTO discovery_status (destinations_failure, cluster_id)
            VALUES (:failure, :clusterId)
            ON CONFLICT (cluster_id) DO UPDATE SET destinations_failure = EXCLUDED.destinations_failure
            """;

    private final NamedParameterJdbcTemplate jdbc;

    /** When the cluster's names were last listed and why the last listing failed; both null when it never ran. */
    public record Status(Instant readAt, String failure) {

        /** Whether the names were ever listed, which is not the same as there being none. */
        public boolean listed() {
            return readAt != null;
        }
    }

    /** Every name of the cluster, by name, in one query. */
    @Transactional(readOnly = true)
    public List<Name> ofCluster(UUID clusterId) {
        return jdbc.query(OF_CLUSTER, Map.of("clusterId", clusterId), DestinationNames::name);
    }

    /** Whether the cluster had a destination of exactly this name when its names were last listed. */
    @Transactional(readOnly = true)
    public boolean exists(UUID clusterId, String name) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(EXISTS, Map.of("clusterId", clusterId, "name", name), Boolean.class));
    }

    /** What the last listing of the cluster's names did. */
    @Transactional(readOnly = true)
    public Status status(UUID clusterId) {
        return jdbc.query(STATUS, Map.of("clusterId", clusterId), rs -> {
            if (!rs.next()) {
                return new Status(null, null);
            }
            Timestamp readAt = rs.getTimestamp("destinations_read_at");
            return new Status(readAt == null ? null : readAt.toInstant(), rs.getString("destinations_failure"));
        });
    }

    /**
     * The names that contain the text, case-insensitively, on the given clusters, by name; at most {@code limit}.
     * The text is matched literally, never as a pattern.
     */
    @Transactional(readOnly = true)
    public List<Name> matching(Collection<UUID> clusterIds, String text, int limit) {
        return matching(clusterIds, text, limit, 0);
    }

    /** {@link #matching(Collection, String, int)} from the given row on, so a caller can read every match in pages. */
    @Transactional(readOnly = true)
    public List<Name> matching(Collection<UUID> clusterIds, String text, int limit, int offset) {
        if (clusterIds.isEmpty()) {
            return List.of();
        }
        String escaped = text.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return jdbc.query(
                MATCHING,
                Map.of("clusterIds", clusterIds, "pattern", "%" + escaped + "%", "limit", limit, "offset", offset),
                DestinationNames::name);
    }

    private static Name name(ResultSet rs, int row) throws SQLException {
        Array paths = rs.getArray("paths");
        return new Name(
                rs.getObject("cluster_id", UUID.class),
                rs.getString("kind"),
                rs.getString("kind_label"),
                rs.getString("name"),
                paths == null ? List.of() : List.of((String[]) paths.getArray()));
    }

    private static SqlParameterSource[] rows(UUID clusterId, List<Name> names) {
        return names.stream()
                .map(n -> new MapSqlParameterSource()
                        .addValue("clusterId", clusterId)
                        .addValue("name", n.name())
                        .addValue("kind", n.kind())
                        .addValue("kindLabel", n.kindLabel())
                        .addValue(
                                "paths",
                                n.paths().isEmpty()
                                        ? null
                                        : new SqlArrayValue("text", n.paths().toArray()),
                                Types.ARRAY))
                .toArray(SqlParameterSource[]::new);
    }

    /** Replaces the cluster's names with what was just listed, and records the read. */
    @Transactional
    void replace(UUID clusterId, List<Name> names) {
        SqlParameterSource[] rows = rows(clusterId, names);
        if (rows.length > 0) {
            jdbc.batchUpdate(UPSERT_ROW, rows);
        }
        jdbc.update(REAP, Map.of("clusterId", clusterId));
        jdbc.update(MARK_READ, Map.of("clusterId", clusterId));
    }

    /**
     * Adds the names a read that reached only some of the nodes found, removes none, and records the failure: a node that
     * did not answer may hold destinations the others do not.
     */
    @Transactional
    void partial(UUID clusterId, List<Name> names, String failure) {
        SqlParameterSource[] rows = rows(clusterId, names);
        if (rows.length > 0) {
            jdbc.batchUpdate(UPSERT_ROW, rows);
        }
        jdbc.update(MARK_FAILED, Map.of("clusterId", clusterId, "failure", failure));
    }

    /** Keeps the last names and records why the read failed. */
    @Transactional
    void failed(UUID clusterId, String failure) {
        jdbc.update(MARK_FAILED, Map.of("clusterId", clusterId, "failure", failure));
    }
}
