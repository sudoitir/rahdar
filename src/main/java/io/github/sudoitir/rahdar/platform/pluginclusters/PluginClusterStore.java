package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.security.ClusterSource;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The registered clusters of the kinds that plugins add, whether or not the plugin runs. */
@Component
@RequiredArgsConstructor
class PluginClusterStore implements ClusterSource {

    private final JdbcTemplate jdbc;

    @Override
    public List<Known> clusters() {
        return jdbc.query(
                "SELECT id, environment_id FROM plugin_cluster",
                (rs, _) -> new Known(rs.getObject("id", UUID.class), rs.getObject("environment_id", UUID.class)));
    }

    @Override
    public String name(UUID clusterId) {
        return jdbc.queryForList("SELECT name FROM plugin_cluster WHERE id = ?", String.class, clusterId).stream()
                .findFirst()
                .orElse(null);
    }
}
