package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.security.TableSealedStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The sealed digests of declared clusters, for key rotation (ADR-0132). */
@Component
class DeclaredClusterSealedStore extends TableSealedStore {

    DeclaredClusterSealedStore(JdbcTemplate jdbc) {
        super(jdbc, "declared_cluster", "cluster_id");
    }
}
