package io.github.sudoitir.rahdar.kernel.security;

import io.github.sudoitir.rahdar.kernel.security.internal.AccessChangeLock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * How many people may approve, counted from the tables. The access snapshots that decide requests are dropped only after
 * a commit, so inside a transaction they cannot show its own changes, or those another instance has just committed.
 */
@Component
@RequiredArgsConstructor
public class ApproverHeadcount {

    private final JdbcClient jdbc;
    private final AccessChangeLock lock;

    /**
     * Lets no access change and no change of the approval policies commit until the caller's transaction ends, so that
     * what is counted after this stays true. Take it before the first row is written.
     */
    public void holdStill() {
        lock.take();
    }

    /**
     * Enabled people with a global grant of a role that covers {@code permission}. A permission of cluster scope is held
     * for the whole installation in no other way. Accounts with one email address count as one person, because none of
     * them may approve what another asks for.
     */
    public int holding(String permission) {
        return holders(permission).size();
    }

    /** What {@link #holding} would say if these roles did not have the permission by its name. */
    public int holdingWithout(String permission, Set<UUID> roles) {
        return holders(permission, roles).size();
    }

    /** Who {@link #holding} counts: one account of each person. */
    public List<UUID> holders(String permission) {
        return holders(permission, Set.of());
    }

    private List<UUID> holders(String permission, Set<UUID> without) {
        Map<UUID, Set<String>> byRole = new HashMap<>();
        jdbc.sql("SELECT role_id, action FROM role_permission").query(rs -> {
            byRole.computeIfAbsent(rs.getObject("role_id", UUID.class), _ -> new HashSet<>())
                    .add(rs.getString("action"));
        });
        without.forEach(role -> byRole.getOrDefault(role, new HashSet<>()).remove(permission));
        UUID[] covering = byRole.entrySet().stream()
                .filter(role -> Grant.covers(role.getValue(), permission))
                .map(Map.Entry::getKey)
                .toArray(UUID[]::new);
        if (covering.length == 0) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT DISTINCT ON (person) id
                        FROM (SELECT u.id, coalesce(lower(btrim(u.email)), u.id::text) AS person
                              FROM app_user u
                              JOIN user_role r ON r.user_id = u.id
                              WHERE NOT u.disabled AND u.provider_id <> '#service' AND r.scope_type = 'GLOBAL' AND r.role_id = ANY (?)) approver
                        ORDER BY person, id""").param(covering).query(UUID.class).list();
    }
}
