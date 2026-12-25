package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.security.ClusterSource;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.clusters.CertificateUsers;
import io.github.sudoitir.rahdar.platform.clusters.EnvironmentMembers;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** The registered clusters of the kinds that plugins add, whether or not the plugin runs. */
@Component
@RequiredArgsConstructor
class PluginClusterStore implements ClusterSource, EnvironmentMembers, CertificateUsers {

    /** What the sealed secrets are bound to beside the cluster's id. */
    static final String SEALED_AS = "plugin-cluster";

    private static final TypeReference<Map<String, Object>> VALUES = new TypeReference<>() {};
    private static final TypeReference<Map<String, String>> SECRETS = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final SecretVault vault;
    private final ObjectMapper mapper;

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

    @Override
    public List<Member> in(UUID environmentId) {
        return jdbc.query(
                "SELECT id, name FROM plugin_cluster WHERE environment_id = ?",
                (rs, _) -> new Member(rs.getObject("id", UUID.class), rs.getString("name")),
                environmentId);
    }

    @Override
    public Map<String, List<String>> byCertificate() {
        Map<String, List<String>> users = new HashMap<>();
        jdbc.query("SELECT certificate, name FROM plugin_cluster WHERE certificate IS NOT NULL", rs -> {
            users.computeIfAbsent(rs.getString("certificate"), _ -> new ArrayList<>())
                    .add(rs.getString("name"));
        });
        return users;
    }

    List<PluginClusterInfo> ofPlugin(String pluginId) {
        return jdbc.query(
                "SELECT id, kind, name, environment_id FROM plugin_cluster WHERE plugin_id = ? ORDER BY name, id",
                (rs, _) -> new PluginClusterInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("kind"),
                        rs.getString("name"),
                        rs.getObject("environment_id", UUID.class)),
                pluginId);
    }

    /** What a client of a cluster depends on, besides the plugin. */
    record Registration(String kind, long revision, String certificate) {}

    Map<UUID, Registration> registrations() {
        Map<UUID, Registration> registrations = new HashMap<>();
        jdbc.query("SELECT id, kind, revision, certificate FROM plugin_cluster", rs -> {
            registrations.put(
                    rs.getObject("id", UUID.class),
                    new Registration(rs.getString("kind"), rs.getLong("revision"), rs.getString("certificate")));
        });
        return registrations;
    }

    /** @throws PluginClusterUnavailableException when its secrets cannot be opened */
    Optional<StoredCluster> find(UUID id) {
        return jdbc.query("""
                SELECT id, name, plugin_id, kind, config_version, revision, auth_type, certificate, config, sealed
                FROM plugin_cluster WHERE id = ?
                """, (rs, _) -> stored(rs), id).stream().findFirst();
    }

    private StoredCluster stored(ResultSet rs) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        byte[] sealed = rs.getBytes("sealed");
        Map<String, String> secrets = sealed == null ? Map.of() : mapper.readValue(opened(id, sealed), SECRETS);
        return new StoredCluster(
                id,
                rs.getString("name"),
                rs.getString("plugin_id"),
                rs.getString("kind"),
                rs.getInt("config_version"),
                rs.getLong("revision"),
                rs.getString("auth_type"),
                rs.getString("certificate"),
                ClusterConfig.of(mapper.readValue(rs.getString("config"), VALUES), secrets));
    }

    private String opened(UUID id, byte[] sealed) {
        try {
            return vault.open(SecretVault.aad(id, SEALED_AS), sealed);
        } catch (RuntimeException e) {
            throw new PluginClusterUnavailableException(
                    "Its stored secrets cannot be opened with this installation's key.", e);
        }
    }

    /**
     * What the last look found. A cluster that does not answer keeps the version and the facts it last gave.
     *
     * @return false when the registration is no longer the one that was looked at, and nothing was stored
     */
    boolean saveState(UUID id, long revision, ClusterStatus status, double checkMillis, Instant at) {
        boolean answered = status.health() != ClusterStatus.Health.UNREACHABLE;
        Timestamp when = Timestamp.from(at);
        return jdbc.update(
                        """
                INSERT INTO plugin_cluster_state AS s
                    (observed_at, changed_at, last_ok_at, check_ms, health, cause, version, facts, cluster_id)
                SELECT ?, ?, ?, ?, ?, ?, ?, ?::jsonb, id FROM plugin_cluster WHERE id = ? AND revision = ?
                ON CONFLICT (cluster_id) DO UPDATE SET
                    observed_at = EXCLUDED.observed_at,
                    changed_at = CASE WHEN s.health = EXCLUDED.health THEN s.changed_at ELSE EXCLUDED.changed_at END,
                    last_ok_at = coalesce(EXCLUDED.last_ok_at, s.last_ok_at),
                    check_ms = EXCLUDED.check_ms,
                    health = EXCLUDED.health,
                    cause = EXCLUDED.cause,
                    version = CASE WHEN EXCLUDED.last_ok_at IS NULL THEN s.version ELSE EXCLUDED.version END,
                    facts = CASE WHEN EXCLUDED.last_ok_at IS NULL THEN s.facts ELSE EXCLUDED.facts END
                """,
                        when,
                        when,
                        answered ? when : null,
                        checkMillis,
                        status.health().name(),
                        status.cause(),
                        status.version(),
                        mapper.writeValueAsString(status.facts()),
                        id,
                        revision)
                > 0;
    }
}
