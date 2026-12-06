package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import java.sql.Array;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** A cluster's kinds in the database, so every replica has them without a broker connection (ADR-0238). */
@Component
@RequiredArgsConstructor
public class ClusterKindStore {

    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<KindInfo> load(UUID clusterId) {
        return jdbc.query(
                "SELECT kind, resource_class, label_singular, label_plural, parent, metrics FROM cluster_kind"
                        + " WHERE cluster_id = :clusterId ORDER BY kind",
                Map.of("clusterId", clusterId),
                (rs, i) -> new KindInfo(
                        KindId.of(rs.getString("kind")),
                        new KindName(rs.getString("label_singular"), rs.getString("label_plural")),
                        ResourceClass.valueOf(rs.getString("resource_class")),
                        rs.getString("parent") == null ? null : KindId.of(rs.getString("parent")),
                        metrics(rs.getArray("metrics"))));
    }

    private static Set<String> metrics(Array stored) throws SQLException {
        return stored == null ? Set.of() : Set.of((String[]) stored.getArray());
    }

    /**
     * Makes the stored kinds the given ones. An upsert, so two threads or two replicas loading the same cluster at once
     * both succeed instead of one failing on the primary key.
     */
    @Transactional
    public void replace(UUID clusterId, List<KindInfo> kinds) {
        if (kinds.isEmpty()) {
            jdbc.update("DELETE FROM cluster_kind WHERE cluster_id = :clusterId", Map.of("clusterId", clusterId));
            return;
        }
        jdbc.update(
                "DELETE FROM cluster_kind WHERE cluster_id = :clusterId AND kind NOT IN (:kinds)",
                new MapSqlParameterSource()
                        .addValue("clusterId", clusterId)
                        .addValue(
                                "kinds", kinds.stream().map(k -> k.id().value()).toList()));
        SqlParameterSource[] rows = kinds.stream()
                .map(k -> new MapSqlParameterSource()
                        .addValue("clusterId", clusterId)
                        .addValue("kind", k.id().value())
                        .addValue("class", k.resourceClass().name())
                        .addValue("singular", k.label().singular())
                        .addValue("plural", k.label().plural())
                        .addValue(
                                "parent", k.parent() == null ? null : k.parent().value())
                        .addValue(
                                "metrics",
                                String.join(",", k.metrics().stream().sorted().toList())))
                .toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate(
                "INSERT INTO cluster_kind (kind, resource_class, label_singular, label_plural, parent, metrics, cluster_id)"
                        + " VALUES (:kind, :class, :singular, :plural, :parent, string_to_array(:metrics, ','), :clusterId)"
                        + " ON CONFLICT (cluster_id, kind) DO UPDATE SET resource_class = EXCLUDED.resource_class,"
                        + " label_singular = EXCLUDED.label_singular, label_plural = EXCLUDED.label_plural,"
                        + " parent = EXCLUDED.parent, metrics = EXCLUDED.metrics",
                rows);
    }
}
