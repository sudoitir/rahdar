package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import java.util.List;
import java.util.Map;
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
                "SELECT kind, resource_class, label_singular, label_plural, parent FROM cluster_kind"
                        + " WHERE cluster_id = :clusterId ORDER BY kind",
                Map.of("clusterId", clusterId),
                (rs, i) -> new KindInfo(
                        KindId.of(rs.getString("kind")),
                        new KindName(rs.getString("label_singular"), rs.getString("label_plural")),
                        ResourceClass.valueOf(rs.getString("resource_class")),
                        rs.getString("parent") == null ? null : KindId.of(rs.getString("parent"))));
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
                                "parent", k.parent() == null ? null : k.parent().value()))
                .toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate(
                "INSERT INTO cluster_kind (kind, resource_class, label_singular, label_plural, parent, cluster_id)"
                        + " VALUES (:kind, :class, :singular, :plural, :parent, :clusterId)"
                        + " ON CONFLICT (cluster_id, kind) DO UPDATE SET resource_class = EXCLUDED.resource_class,"
                        + " label_singular = EXCLUDED.label_singular, label_plural = EXCLUDED.label_plural,"
                        + " parent = EXCLUDED.parent",
                rows);
    }
}
