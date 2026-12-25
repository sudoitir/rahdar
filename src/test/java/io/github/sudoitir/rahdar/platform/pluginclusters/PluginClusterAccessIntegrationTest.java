package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A cluster of a plugin's kind is reached by the same grants as a broker cluster, and by no others. */
class PluginClusterAccessIntegrationTest extends PostgresIntegrationTest {

    private static final String READ = "cluster:read";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ScopeHierarchy hierarchy;

    @Autowired
    ClusterEnvironmentIndex index;

    @Autowired
    PermissionResolver permissions;

    private UUID production;
    private UUID test;
    private UUID billing;
    private UUID loose;

    @BeforeEach
    void seed() {
        production = environment();
        test = environment();
        billing = cluster("billing", production);
        loose = cluster("loose", null);
        index.invalidate();
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM plugin_cluster WHERE id IN (?, ?)", billing, loose);
        jdbc.update("DELETE FROM environment WHERE id IN (?, ?)", production, test);
        index.invalidate();
    }

    private UUID environment() {
        return jdbc.queryForObject(
                "INSERT INTO environment (name) VALUES (?) RETURNING id", UUID.class, "env-" + UUID.randomUUID());
    }

    private UUID cluster(String name, UUID environment) {
        return jdbc.queryForObject(
                "INSERT INTO plugin_cluster (config_version, name, plugin_id, kind, kind_label, auth_type, config,"
                        + " environment_id) VALUES (1, ?, 'acme', 'acme:service', 'Service', 'none', '{}', ?) RETURNING id",
                UUID.class,
                name,
                environment);
    }

    private static RahdarPrincipal holding(Grant.ScopeType scope, UUID id) {
        return new RahdarPrincipal(UUID.randomUUID(), "someone", Set.of(new Grant(scope, id, Set.of(READ))), false);
    }

    @Test
    void aGrantOnItsEnvironmentReachesIt() {
        RahdarPrincipal ofProduction = holding(Grant.ScopeType.ENVIRONMENT, production);
        assertThat(permissions.can(ofProduction, billing, READ)).isTrue();
        assertThat(permissions.can(ofProduction, loose, READ)).isFalse();
        assertThat(permissions.can(holding(Grant.ScopeType.ENVIRONMENT, test), billing, READ))
                .isFalse();
    }

    @Test
    void aGrantOnItAloneReachesItAlone() {
        RahdarPrincipal ofBilling = holding(Grant.ScopeType.CLUSTER, billing);
        assertThat(permissions.can(ofBilling, billing, READ)).isTrue();
        assertThat(permissions.can(ofBilling, loose, READ)).isFalse();
    }

    @Test
    void movingItMovesWhoReachesIt() {
        jdbc.update("UPDATE plugin_cluster SET environment_id = ? WHERE id = ?", test, billing);
        index.invalidate();
        assertThat(permissions.can(holding(Grant.ScopeType.ENVIRONMENT, production), billing, READ))
                .isFalse();
        assertThat(permissions.can(holding(Grant.ScopeType.ENVIRONMENT, test), billing, READ))
                .isTrue();
    }

    @Test
    void itHasItsNameInTheAuditTrail() {
        assertThat(hierarchy.clusterName(billing)).isEqualTo("billing");
        assertThat(hierarchy.clusterName(UUID.randomUUID())).isNull();
    }
}
