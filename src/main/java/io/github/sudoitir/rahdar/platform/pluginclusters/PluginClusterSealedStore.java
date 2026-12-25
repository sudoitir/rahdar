package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.security.TableSealedStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The sealed cluster and bridge credentials, for key rotation (ADR-0132). */
@Component
class PluginClusterSealedStore extends TableSealedStore {

    PluginClusterSealedStore(JdbcTemplate jdbc) {
        super(jdbc, "plugin_cluster", "id");
    }

    @Override
    public boolean reachesBrokers() {
        return true;
    }
}
