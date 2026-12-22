package io.github.sudoitir.rahdar.kernel.security;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Gives a permission to every role that holds a corresponding one, for a change of what stands for the same right. A role
 * is granted at a scope, so whoever has it gets the permission exactly where they have the other one. A role that holds
 * everything needs nothing. Built-in roles are not left out: a migration is not somebody editing them.
 *
 * <p>Call it inside a transaction that has taken {@link ApproverHeadcount#holdStill()}.
 */
@Component
@RequiredArgsConstructor
public class RolePermissionCopies {

    private final JdbcClient jdbc;
    private final AccessChanges changes;
    private final AdministrationAudit audit;

    /** A role, and how many users are granted it directly. */
    public record Role(UUID id, String name, int users) {}

    /** The roles that hold {@code held} and not {@code wanted}, by name. */
    public List<Role> lacking(String held, String wanted) {
        return jdbc.sql("""
                        SELECT r.id, r.name,
                               (SELECT count(DISTINCT u.user_id) FROM user_role u WHERE u.role_id = r.id) AS users
                        FROM role r
                        WHERE EXISTS (SELECT 1 FROM role_permission p WHERE p.role_id = r.id AND p.action = ANY (?))
                          AND NOT EXISTS (SELECT 1 FROM role_permission p WHERE p.role_id = r.id AND p.action = ANY (?))
                        ORDER BY r.name, r.id""")
                .params(covering(held), covering(wanted))
                .query(RolePermissionCopies::role)
                .list();
    }

    public Optional<Role> role(UUID roleId) {
        return jdbc.sql("""
                        SELECT r.id, r.name,
                               (SELECT count(DISTINCT u.user_id) FROM user_role u WHERE u.role_id = r.id) AS users
                        FROM role r WHERE r.id = ?""")
                .param(roleId)
                .query(RolePermissionCopies::role)
                .optional();
    }

    private static Role role(ResultSet rs, int row) throws SQLException {
        return new Role(rs.getObject("id", UUID.class), rs.getString("name"), rs.getInt("users"));
    }

    /** Whether the role holds the permission, by name or by a wildcard. */
    public boolean holds(UUID roleId, String permission) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM role_permission WHERE role_id = ? AND action = ANY (?))")
                .params(roleId, covering(permission))
                .query(Boolean.class)
                .single();
    }

    public void add(UUID roleId, String role, String permission, String because) {
        int added = jdbc.sql("INSERT INTO role_permission (role_id, action) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(roleId, permission)
                .update();
        if (added > 0) {
            audit.changed("ROLE_UPDATE", "role", role, Map.of("granted", permission, "because", because));
            changes.changed();
        }
    }

    public void remove(UUID roleId, String permission, String because) {
        String role = role(roleId).map(Role::name).orElse(null);
        int removed = jdbc.sql("DELETE FROM role_permission WHERE role_id = ? AND action = ?")
                .params(roleId, permission)
                .update();
        if (removed > 0) {
            audit.changed("ROLE_UPDATE", "role", role, Map.of("revoked", permission, "because", because));
            changes.changed();
        }
    }

    /** What a role may hold to have the permission; the counterpart of {@link Grant#covers}. */
    private static String[] covering(String permission) {
        int colon = permission.indexOf(':');
        return colon < 0
                ? new String[] {Permissions.WILDCARD, permission}
                : new String[] {Permissions.WILDCARD, permission, permission.substring(0, colon) + ":*"};
    }
}
