package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.kernel.security.SecretVault.SecretDecryptException;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Which clusters the file declares, and what was last applied for each. */
@Component
@RequiredArgsConstructor
class DeclaredClusterStore {

    /** Additional authenticated data kind of the sealed digest. */
    private static final String AAD_KIND = "declared-cluster.digest";

    private final JdbcTemplate jdbc;
    private final SecretVault vault;
    private final ClusterFileProperties properties;

    /** @param digest null when the entry has to be applied again, whatever it says */
    record Applied(UUID clusterId, String digest) {}

    /** Whether the console leaves the cluster to the file. Nothing is declared while no file is configured. */
    boolean isDeclared(UUID clusterId) {
        return properties.given()
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM declared_cluster WHERE cluster_id = ?)",
                        Boolean.class,
                        clusterId));
    }

    void requireNotDeclared(ClusterEntity cluster) {
        if (isDeclared(cluster.getId())) {
            throw new ConflictException(
                    ClustersProblems.CLUSTER_DECLARED,
                    cluster.getName() + " is declared in the clusters file. Change it there.");
        }
    }

    /** An environment the file gives is not changed by hand. */
    void requireEnvironmentNotDeclared(UUID clusterId) {
        if (properties.given()
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM declared_cluster WHERE cluster_id = ? AND environment IS NOT NULL)",
                        Boolean.class,
                        clusterId))) {
            throw new ConflictException(
                    ClustersProblems.CLUSTER_DECLARED,
                    "The clusters file gives this cluster its environment. Change it there.");
        }
    }

    Map<String, Applied> applied() {
        Map<String, Applied> byName = new HashMap<>();
        jdbc.query(
                "SELECT d.name, d.environment, e.name AS current, d.cluster_id, d.sealed FROM declared_cluster d"
                        + " JOIN cluster c ON c.id = d.cluster_id LEFT JOIN environment e ON e.id = c.environment_id",
                row -> {
                    UUID clusterId = row.getObject("cluster_id", UUID.class);
                    String environment = row.getString("environment");
                    // An environment that was renamed or deleted took the cluster with it.
                    boolean moved = environment != null && !Objects.equals(environment, row.getString("current"));
                    byName.put(
                            row.getString("name"),
                            new Applied(clusterId, moved ? null : digest(clusterId, row.getBytes("sealed"))));
                });
        return byName;
    }

    /** A digest whose key is lost says nothing: the entry is applied again and sealed with the key of today. */
    private String digest(UUID clusterId, byte[] sealed) {
        try {
            return vault.open(SecretVault.aad(clusterId, AAD_KIND), sealed);
        } catch (SecretDecryptException _) {
            return null;
        }
    }

    void put(UUID clusterId, String name, String environment, String digest) {
        jdbc.update(
                "INSERT INTO declared_cluster (applied_at, name, environment, sealed, cluster_id) VALUES (now(), ?, ?, ?, ?)"
                        + " ON CONFLICT (cluster_id) DO UPDATE SET applied_at = now(), name = excluded.name, environment = excluded.environment,"
                        + " sealed = excluded.sealed",
                name,
                environment,
                vault.seal(SecretVault.aad(clusterId, AAD_KIND), digest),
                clusterId);
    }

    /** The clusters stay registered, and the console edits them again. */
    int releaseAllBut(Set<String> names) {
        return jdbc.update(
                "DELETE FROM declared_cluster WHERE NOT (name = ANY (?))", (Object) names.toArray(String[]::new));
    }
}
