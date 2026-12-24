package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What people say of a cluster's destinations and subscriptions. It is of a name, so it outlives the resource, and one
 * made again under the name keeps it. Who owns a resource is not here: a team's patterns say so.
 *
 * <p>It checks no permission: whoever writes or shows a description does.
 */
@Component
@RequiredArgsConstructor
public class ResourceDescriptions {

    private static final String SELECT = """
            SELECT updated_at, resource_type, name, description, link, tags, updated_by, cluster_id
              FROM resource_description
             WHERE cluster_id IN (:clusterIds)
            """;

    private static final String LOCK_ONE = SELECT + " AND resource_type = :type AND name = :name FOR UPDATE";

    private static final String INSERT = """
            INSERT INTO resource_description
                   (updated_at, resource_type, name, description, link, tags, updated_by, cluster_id)
            VALUES (now(), :type, :name, :description, :link, :tags, :by, :clusterId)
            ON CONFLICT (cluster_id, resource_type, name)
            """;

    private static final String RETURNING = " RETURNING updated_at, description, link, tags, updated_by";

    private static final String FIRST = INSERT + "DO NOTHING" + RETURNING;

    private static final String UPSERT = INSERT + """
            DO UPDATE SET
               updated_at  = EXCLUDED.updated_at,
               description = EXCLUDED.description,
               link        = EXCLUDED.link,
               tags        = EXCLUDED.tags,
               updated_by  = EXCLUDED.updated_by
            """ + RETURNING;

    private static final String DELETE =
            "DELETE FROM resource_description WHERE cluster_id = :clusterId AND resource_type = :type AND name = :name";

    /** Which resource of a cluster: a destination's name, or the name a subscription's rows are kept under. */
    public record Key(ResourceType type, String name) {}

    /** What is said; {@code text} and {@code link} are null when nothing is. */
    public record Said(String text, String link, List<String> tags) {

        boolean nothing() {
            return text == null && link == null && tags.isEmpty();
        }
    }

    public record Description(Said said, String by, Instant at) {}

    private final NamedParameterJdbcTemplate jdbc;

    /** Each given cluster's descriptions, in one query however many clusters there are. */
    @Transactional(readOnly = true)
    public Map<UUID, Map<Key, Description>> ofClusters(Collection<UUID> clusterIds) {
        Map<UUID, Map<Key, Description>> all = new HashMap<>();
        clusterIds.forEach(id -> all.put(id, new HashMap<>()));
        if (!all.isEmpty()) {
            jdbc.query(SELECT, Map.of("clusterIds", all.keySet()), rs -> {
                all.get(rs.getObject("cluster_id", UUID.class))
                        .put(
                                new Key(ResourceType.valueOf(rs.getString("resource_type")), rs.getString("name")),
                                description(rs));
            });
        }
        return all;
    }

    @Transactional(readOnly = true)
    public Optional<Description> of(UUID clusterId, Key key) {
        return Optional.ofNullable(ofClusters(List.of(clusterId)).get(clusterId).get(key));
    }

    /** One description, held until the transaction ends, for a change that depends on what it is now. */
    @Transactional
    Optional<Description> locked(UUID clusterId, Key key) {
        MapSqlParameterSource params = key(clusterId, key).addValue("clusterIds", List.of(clusterId));
        return jdbc.query(LOCK_ONE, params, (rs, _) -> description(rs)).stream().findFirst();
    }

    /** Describes a resource that is not described yet. Empty when someone else just did. */
    @Transactional
    Optional<Description> putFirst(UUID clusterId, Key key, Said said, String by) {
        return jdbc.query(FIRST, params(clusterId, key, said, by), (rs, _) -> description(rs)).stream()
                .findFirst();
    }

    @Transactional
    Description put(UUID clusterId, Key key, Said said, String by) {
        return jdbc.queryForObject(UPSERT, params(clusterId, key, said, by), (rs, _) -> description(rs));
    }

    @Transactional
    void remove(UUID clusterId, Key key) {
        jdbc.update(DELETE, key(clusterId, key));
    }

    private static MapSqlParameterSource key(UUID clusterId, Key key) {
        return new MapSqlParameterSource("clusterId", clusterId)
                .addValue("type", key.type().name())
                .addValue("name", key.name());
    }

    private static MapSqlParameterSource params(UUID clusterId, Key key, Said said, String by) {
        return key(clusterId, key)
                .addValue("description", said.text())
                .addValue("link", said.link())
                .addValue("tags", said.tags().toArray(String[]::new), Types.ARRAY, "text")
                .addValue("by", by);
    }

    private static Description description(ResultSet rs) throws SQLException {
        Array tags = rs.getArray("tags");
        return new Description(
                new Said(rs.getString("description"), rs.getString("link"), List.of((String[]) tags.getArray())),
                rs.getString("updated_by"),
                rs.getTimestamp("updated_at").toInstant());
    }
}
