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

    private static final TypeReference<List<ClusterStatus.Fact>> FACTS = new TypeReference<>() {};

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
        jdbc.query("""
                SELECT certificate, name FROM plugin_cluster WHERE certificate IS NOT NULL
                UNION
                SELECT config ->> 'auth.tokenCertificate', name FROM plugin_cluster
                WHERE config ->> 'auth.tokenCertificate' IS NOT NULL
                """, rs -> {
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

    /** A registered cluster as it is shown, whether or not its secrets can be opened. */
    record Row(
            UUID id,
            String name,
            String description,
            String pluginId,
            String kind,
            String kindLabel,
            UUID environmentId,
            String authType,
            String certificate,
            int configVersion,
            long revision,
            Map<String, Object> config,
            Instant createdAt,
            Instant updatedAt,
            String pluginStatus,
            State state) {}

    /** What the last look found; null parts were never known. */
    record State(
            String health,
            String cause,
            String version,
            List<ClusterStatus.Fact> facts,
            Instant observedAt,
            Instant changedAt,
            Instant lastOkAt,
            Double checkMillis) {}

    private static final String ROWS = """
            SELECT c.*, p.status AS plugin_status, s.health, s.cause, s.version, s.facts, s.observed_at, s.changed_at,
                   s.last_ok_at, s.check_ms
            FROM plugin_cluster c
            LEFT JOIN plugin_install p ON p.id = c.plugin_id
            LEFT JOIN plugin_cluster_state s ON s.cluster_id = c.id
            """;

    List<Row> rows() {
        return jdbc.query(ROWS + "ORDER BY c.name, c.id", (rs, _) -> row(rs));
    }

    Optional<Row> row(UUID id) {
        return jdbc.query(ROWS + "WHERE c.id = ?", (rs, _) -> row(rs), id).stream()
                .findFirst();
    }

    private Row row(ResultSet rs) throws SQLException {
        String facts = rs.getString("facts");
        State state = rs.getString("health") == null
                ? null
                : new State(
                        rs.getString("health"),
                        rs.getString("cause"),
                        rs.getString("version"),
                        facts == null ? List.of() : mapper.readValue(facts, FACTS),
                        instant(rs, "observed_at"),
                        instant(rs, "changed_at"),
                        instant(rs, "last_ok_at"),
                        rs.getObject("check_ms", Double.class));
        return new Row(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("plugin_id"),
                rs.getString("kind"),
                rs.getString("kind_label"),
                rs.getObject("environment_id", UUID.class),
                rs.getString("auth_type"),
                rs.getString("certificate"),
                rs.getInt("config_version"),
                rs.getLong("revision"),
                mapper.readValue(rs.getString("config"), VALUES),
                instant(rs, "created_at"),
                instant(rs, "updated_at"),
                rs.getString("plugin_status"),
                state);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }

    boolean isRegistered(UUID id) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM plugin_cluster WHERE id = ?)", Boolean.class, id));
    }

    /** Whether another cluster of the environment, a broker's included, has the name. */
    boolean nameTaken(UUID environmentId, String name, UUID except) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM any_cluster WHERE environment_id = ? AND name = ? AND id <> ?)",
                Boolean.class,
                environmentId,
                name,
                except));
    }

    Optional<UUID> withIdentity(String kind, String identity, UUID except) {
        return jdbc
                .queryForList(
                        "SELECT id FROM plugin_cluster WHERE kind = ? AND identity = ? AND id <> ?",
                        UUID.class,
                        kind,
                        identity,
                        except)
                .stream()
                .findFirst();
    }

    void insert(StoredCluster c, String description, String kindLabel, String identity, UUID environmentId) {
        jdbc.update(
                """
                INSERT INTO plugin_cluster (config_version, name, description, plugin_id, kind, kind_label, auth_type,
                    config, sealed, certificate, identity, id, environment_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)
                """,
                c.configVersion(),
                c.name(),
                description,
                c.pluginId(),
                c.kind(),
                kindLabel,
                c.authType(),
                mapper.writeValueAsString(c.config().values()),
                sealed(c),
                c.certificate(),
                identity,
                c.id(),
                environmentId);
    }

    /**
     * Saves a changed connection. The sealed secrets are written only when one changed: a key rotation may be rewriting
     * them, which does not raise the revision.
     *
     * @return false when it is no longer at that revision
     */
    boolean update(StoredCluster c, String description, String kindLabel, String identity, boolean secretsChanged) {
        int changed = jdbc.update(
                """
                UPDATE plugin_cluster SET updated_at = now(), revision = revision + 1, config_version = ?, name = ?,
                    description = ?, kind_label = ?, auth_type = ?, config = ?::jsonb, certificate = ?, identity = ?
                WHERE id = ? AND revision = ?
                """,
                c.configVersion(),
                c.name(),
                description,
                kindLabel,
                c.authType(),
                mapper.writeValueAsString(c.config().values()),
                c.certificate(),
                identity,
                c.id(),
                c.revision());
        if (changed > 0 && secretsChanged) {
            jdbc.update("UPDATE plugin_cluster SET sealed = ? WHERE id = ?", sealed(c), c.id());
        }
        return changed > 0;
    }

    /** @return false when it is no longer at that revision */
    boolean rename(UUID id, long revision, String name, String description) {
        return jdbc.update(
                        "UPDATE plugin_cluster SET updated_at = now(), revision = revision + 1, name = ?, description = ?"
                                + " WHERE id = ? AND revision = ?",
                        name,
                        description,
                        id,
                        revision)
                > 0;
    }

    boolean move(UUID id, long revision, UUID environmentId) {
        return jdbc.update(
                        "UPDATE plugin_cluster SET updated_at = now(), revision = revision + 1, environment_id = ?"
                                + " WHERE id = ? AND revision = ?",
                        environmentId,
                        id,
                        revision)
                > 0;
    }

    /**
     * Lets no replica take or renew a lease until the transaction ends. Whoever deletes several clusters in one needs it:
     * a replica renews several leases at once, in another order, and each would wait for the other.
     */
    void holdLeases() {
        jdbc.execute("LOCK TABLE plugin_cluster_lease IN SHARE ROW EXCLUSIVE MODE");
    }

    boolean delete(UUID id) {
        return jdbc.update("DELETE FROM plugin_cluster WHERE id = ?", id) > 0;
    }

    private byte[] sealed(StoredCluster c) {
        Map<String, String> secrets = c.config().secrets();
        return secrets.isEmpty()
                ? null
                : vault.seal(SecretVault.aad(c.id(), SEALED_AS), mapper.writeValueAsString(secrets));
    }
}
