package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The {@code approval_policy_version} table, which only grows: the newest version of a policy is the policy, and a policy
 * whose newest version is a deletion is gone. Every statement has a short timeout, because the gate asks on every change.
 */
@Component
class ApprovalPolicyStore {

    static final int TIMEOUT_SECONDS = 2;

    static final String COLUMNS = "policy_id, version, deleted, created_at, created_by, created_by_username, name,"
            + " types, traits, environment_ids, cluster_ids, min_count, ttl_seconds, tolerance_pct, mfa_required";

    /** Every value of a version, in the order of {@link #COLUMNS}. */
    static final String VERSION_VALUES = " (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String INSERT_VERSION = "INSERT INTO approval_policy_version" + VERSION_VALUES;

    /** The versions that are policies now; the key of the table answers whether a newer one exists. */
    private static final String CURRENT = " FROM approval_policy_version v WHERE NOT v.deleted AND NOT EXISTS (SELECT 1"
            + " FROM approval_policy_version newer WHERE newer.policy_id = v.policy_id AND newer.version > v.version)";

    private final JdbcTemplate jdbc;

    ApprovalPolicyStore(JdbcTemplate shared) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(shared.getDataSource()));
        this.jdbc.setQueryTimeout(TIMEOUT_SECONDS);
    }

    /** Whether there is any policy. It throws when that cannot be read. */
    boolean any() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT EXISTS (SELECT 1" + CURRENT + ")", Boolean.class));
    }

    /** Every version of every policy, oldest first, the deletions included. */
    List<PolicyVersion> all() {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM approval_policy_version ORDER BY policy_id, version",
                (rs, _) -> version(rs));
    }

    /** Every policy as it is now, by name. */
    List<PolicyVersion> current() {
        return jdbc.query(
                "SELECT " + COLUMNS + CURRENT + " ORDER BY lower(v.name), v.policy_id", (rs, _) -> version(rs));
    }

    /** The newest version of a policy, or empty when there is none or it was deleted. */
    Optional<PolicyVersion> current(UUID policyId) {
        return jdbc
                .query("SELECT " + COLUMNS + CURRENT + " AND v.policy_id = ?", (rs, _) -> version(rs), policyId)
                .stream()
                .findFirst();
    }

    Optional<PolicyVersion> version(UUID policyId, int version) {
        return jdbc
                .query(
                        "SELECT " + COLUMNS + " FROM approval_policy_version WHERE policy_id = ? AND version = ?",
                        (rs, _) -> version(rs),
                        policyId,
                        version)
                .stream()
                .findFirst();
    }

    /** The versions of a policy older than {@code before}, newest first, a deletion included. */
    List<PolicyVersion> versions(UUID policyId, int before, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM approval_policy_version WHERE policy_id = ? AND version < ?"
                        + " ORDER BY version DESC LIMIT ?",
                (rs, _) -> version(rs),
                policyId,
                before,
                limit);
    }

    /** Adds a version, in the caller's transaction, and returns it as it is stored. */
    PolicyVersion add(
            UUID policyId, int version, boolean deleted, PolicyDraft policy, UUID createdBy, String createdByUsername) {
        return jdbc.query(
                        connection -> {
                            PreparedStatement insert = connection.prepareStatement(
                                    "INSERT INTO approval_policy_version (policy_id, version, deleted, created_by,"
                                            + " created_by_username, name, types, traits, environment_ids, cluster_ids,"
                                            + " min_count, ttl_seconds, tolerance_pct, mfa_required)"
                                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING "
                                            + COLUMNS);
                            insert.setObject(1, policyId);
                            insert.setInt(2, version);
                            insert.setBoolean(3, deleted);
                            insert.setObject(4, createdBy);
                            insert.setString(5, createdByUsername);
                            insert.setString(6, policy.name());
                            insert.setArray(
                                    7,
                                    connection.createArrayOf(
                                            "text", policy.types().toArray()));
                            insert.setArray(
                                    8,
                                    connection.createArrayOf(
                                            "text",
                                            policy.traits().stream()
                                                    .map(Trait::name)
                                                    .toArray()));
                            insert.setArray(
                                    9,
                                    connection.createArrayOf(
                                            "uuid", policy.environmentIds().toArray()));
                            insert.setArray(
                                    10,
                                    connection.createArrayOf(
                                            "uuid", policy.clusterIds().toArray()));
                            insert.setLong(11, policy.minCount());
                            insert.setInt(12, policy.ttlSeconds());
                            insert.setInt(13, policy.tolerancePct());
                            insert.setBoolean(14, policy.mfaRequired());
                            return insert;
                        },
                        (rs, _) -> version(rs))
                .getFirst();
    }

    /** Adds a version that was made elsewhere, with its own author and time, in the caller's transaction. */
    void insert(PolicyVersion version) {
        insert(jdbc, INSERT_VERSION, version);
    }

    /** Writes a version as it is, with a constant statement that ends in {@link #VERSION_VALUES}. */
    static void insert(JdbcTemplate jdbc, String statement, PolicyVersion version) {
        PolicyDraft policy = version.policy();
        jdbc.update(connection -> {
            PreparedStatement insert = connection.prepareStatement(statement);
            insert.setObject(1, version.policyId());
            insert.setInt(2, version.version());
            insert.setBoolean(3, version.deleted());
            insert.setTimestamp(4, Timestamp.from(version.createdAt()));
            insert.setObject(5, version.createdBy());
            insert.setString(6, version.createdByUsername());
            insert.setString(7, policy.name());
            insert.setArray(8, connection.createArrayOf("text", policy.types().toArray()));
            insert.setArray(
                    9,
                    connection.createArrayOf(
                            "text", policy.traits().stream().map(Trait::name).toArray()));
            insert.setArray(
                    10, connection.createArrayOf("uuid", policy.environmentIds().toArray()));
            insert.setArray(
                    11, connection.createArrayOf("uuid", policy.clusterIds().toArray()));
            insert.setLong(12, policy.minCount());
            insert.setInt(13, policy.ttlSeconds());
            insert.setInt(14, policy.tolerancePct());
            insert.setBoolean(15, policy.mfaRequired());
            return insert;
        });
    }

    static PolicyVersion version(ResultSet rs) throws SQLException {
        return new PolicyVersion(
                rs.getObject("policy_id", UUID.class),
                rs.getInt("version"),
                rs.getBoolean("deleted"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getObject("created_by", UUID.class),
                rs.getString("created_by_username"),
                new PolicyDraft(
                        rs.getString("name"),
                        texts(rs.getArray("types")),
                        texts(rs.getArray("traits")).stream()
                                .map(Trait::valueOf)
                                .toList(),
                        List.of((UUID[]) rs.getArray("environment_ids").getArray()),
                        List.of((UUID[]) rs.getArray("cluster_ids").getArray()),
                        rs.getLong("min_count"),
                        rs.getInt("ttl_seconds"),
                        rs.getInt("tolerance_pct"),
                        rs.getBoolean("mfa_required")));
    }

    private static List<String> texts(Array array) throws SQLException {
        return Arrays.asList((String[]) array.getArray());
    }
}
