package io.github.sudoitir.rahdar.feature.brokerconfig;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Deleting a cluster removes its declared broker configuration: the declaration points at its
 * current revision and every apply points at the revision it ran, so the cascade from the cluster
 * must reach all three tables in one statement.
 */
class BrokerConfigClusterDeleteTest extends PostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void deletingAClusterRemovesItsRevisionsAppliesAndDeclaration() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO cluster (id, name, system) VALUES (?, ?, 'artemis')", id, "delete-" + id);
        Long revision = jdbc.queryForObject("""
                INSERT INTO artemis_config_revision (revision, document, source, created_by, cluster_id)
                VALUES (1, '{}'::jsonb, 'EDIT', 'test', ?) RETURNING id
                """, Long.class, id);
        jdbc.update("""
                INSERT INTO artemis_config_apply (revision_id, plan, outcome, actor, cluster_id, dry_run)
                VALUES (?, '{}'::jsonb, 'APPLIED', 'test', ?, false)
                """, revision, id);
        jdbc.update("""
                INSERT INTO artemis_config_declaration (current_revision_id, cluster_id)
                VALUES (?, ?)
                """, revision, id);

        int deleted = jdbc.update("DELETE FROM cluster WHERE id = ?", id);

        assertThat(deleted).isEqualTo(1);
        for (String table :
                new String[] {"artemis_config_revision", "artemis_config_apply", "artemis_config_declaration"}) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE cluster_id = ?", Long.class, id))
                    .as(table)
                    .isZero();
        }
    }
}
