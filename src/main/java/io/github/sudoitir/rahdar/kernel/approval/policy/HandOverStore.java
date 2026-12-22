package io.github.sudoitir.rahdar.kernel.approval.policy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** What a plugin handed over and what waits for the moment it is disabled. Callers own the transactions. */
@Component
class HandOverStore {

    private static final String STAGED = "approval_policy_staged";
    private static final String INSERT_STAGED = "INSERT INTO " + STAGED + ApprovalPolicyStore.VERSION_VALUES;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<LeftOut>> LEFT_OUT = new TypeReference<>() {};

    /**
     * @param managePermission the plugin's permission that corresponds to managing policies, or {@code null}
     * @param leftOut the policies in force in the plugin that could not be taken
     */
    record HandOver(
            Instant stagedAt,
            String pluginId,
            String stagedBy,
            String approverPermission,
            String managePermission,
            List<LeftOut> leftOut) {}

    record LeftOut(UUID id, String name, String reason) {}

    /** A permission a role got for the hand-over, and the one it got it for. */
    record Granted(UUID roleId, String permission, String heldPermission) {}

    private final JdbcTemplate jdbc;

    HandOverStore(JdbcTemplate shared) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(shared.getDataSource()));
        this.jdbc.setQueryTimeout(ApprovalPolicyStore.TIMEOUT_SECONDS);
    }

    Optional<HandOver> current() {
        return jdbc
                .query(
                        "SELECT staged_at, plugin_id, staged_by, approver_permission, manage_permission,"
                                + " left_out::text AS left_out FROM approval_hand_over",
                        (rs, _) -> new HandOver(
                                rs.getTimestamp("staged_at").toInstant(),
                                rs.getString("plugin_id"),
                                rs.getString("staged_by"),
                                rs.getString("approver_permission"),
                                rs.getString("manage_permission"),
                                JSON.readValue(rs.getString("left_out"), LEFT_OUT)))
                .stream()
                .findFirst();
    }

    void save(HandOver handOver) {
        jdbc.update(
                "INSERT INTO approval_hand_over (staged_at, plugin_id, staged_by, approver_permission,"
                        + " manage_permission, left_out) VALUES (?, ?, ?, ?, ?, ?::jsonb)"
                        + " ON CONFLICT (singleton) DO UPDATE SET staged_at = excluded.staged_at,"
                        + " plugin_id = excluded.plugin_id, staged_by = excluded.staged_by,"
                        + " approver_permission = excluded.approver_permission,"
                        + " manage_permission = excluded.manage_permission, left_out = excluded.left_out",
                Timestamp.from(handOver.stagedAt()),
                handOver.pluginId(),
                handOver.stagedBy(),
                handOver.approverPermission(),
                handOver.managePermission(),
                JSON.writeValueAsString(handOver.leftOut()));
    }

    /** Every version that waits, oldest first. */
    List<PolicyVersion> versions() {
        return jdbc.query(
                "SELECT " + ApprovalPolicyStore.COLUMNS + " FROM " + STAGED + " ORDER BY policy_id, version",
                (rs, _) -> ApprovalPolicyStore.version(rs));
    }

    void add(PolicyVersion version) {
        ApprovalPolicyStore.insert(jdbc, INSERT_STAGED, version);
    }

    /** Makes what waits part of the policies; a version that is there already stays as it is. How many moved. */
    int takeOver() {
        return jdbc.update("INSERT INTO approval_policy_version (" + ApprovalPolicyStore.COLUMNS + ") SELECT "
                + ApprovalPolicyStore.COLUMNS + " FROM " + STAGED + " ON CONFLICT (policy_id, version) DO NOTHING");
    }

    List<Granted> grants() {
        return jdbc.query(
                "SELECT role_id, permission, held_permission FROM approval_hand_over_grant ORDER BY role_id, permission",
                (rs, _) -> new Granted(
                        rs.getObject("role_id", UUID.class),
                        rs.getString("permission"),
                        rs.getString("held_permission")));
    }

    void add(Granted granted) {
        jdbc.update(
                "INSERT INTO approval_hand_over_grant (role_id, permission, held_permission) VALUES (?, ?, ?)"
                        + " ON CONFLICT (role_id, permission) DO UPDATE SET held_permission = excluded.held_permission",
                granted.roleId(),
                granted.permission(),
                granted.heldPermission());
    }

    void remove(Granted granted) {
        jdbc.update(
                "DELETE FROM approval_hand_over_grant WHERE role_id = ? AND permission = ?",
                granted.roleId(),
                granted.permission());
    }

    /** The role keeps what it has, and nothing takes it back. */
    void forgetGrantsOf(UUID roleId) {
        jdbc.update("DELETE FROM approval_hand_over_grant WHERE role_id = ?", roleId);
    }

    /** Forgets the hand-over. The roles keep what they got unless that was taken back first. */
    void clear() {
        jdbc.update("DELETE FROM " + STAGED);
        jdbc.update("DELETE FROM approval_hand_over_grant");
        jdbc.update("DELETE FROM approval_hand_over");
    }
}
