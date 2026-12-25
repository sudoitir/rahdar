package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.core.Counts;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.plugin.CatalogueEntry;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureRegistry;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamMemberEntity;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Says what an access change does, for whoever reads it before it runs: which permissions, for whom and where. */
@Component
@RequiredArgsConstructor
class AccessWords {

    private static final String GLOBAL = "GLOBAL";
    private static final String ENVIRONMENT = "ENVIRONMENT";

    private final RoleRepository roles;
    private final RolePermissionRepository rolePermissions;
    private final AppUserRepository users;
    private final ScopeHierarchy scopes;
    private final FeatureRegistry features;

    RoleEntity role(UUID roleId) {
        return roles.findById(roleId).orElseThrow(() -> new NotFoundException("role", roleId));
    }

    String roleName(UUID roleId) {
        return role(roleId).getName();
    }

    /** The permissions of the role, sorted; none for {@code null}. */
    List<String> permissions(UUID roleId) {
        return roleId == null
                ? List.of()
                : rolePermissions.findByIdRoleId(roleId).stream()
                        .map(RolePermissionEntity::getAction)
                        .sorted()
                        .toList();
    }

    /**
     * One row for the permissions gained and one for those lost, or one that says neither changes. A wildcard counts for
     * what it covers: from {@code subscription:*} to {@code subscription:read} is only a loss, of all the others. A
     * wildcard that comes or goes has a row of its own, whatever else allows the same today: it also covers what an
     * upgrade or a plugin adds later.
     */
    List<DisplayRow> permissionRows(Collection<String> before, Collection<String> after) {
        List<DisplayRow> rows = new ArrayList<>();
        String gained = beyond(after, before);
        String lost = beyond(before, after);
        if (!gained.isEmpty()) {
            rows.add(DisplayRow.of("Permissions gained", gained));
        }
        if (!lost.isEmpty()) {
            rows.add(new DisplayRow("Permissions lost", lost, null));
        }
        String wildcardsGained = wildcards(after, before);
        String wildcardsLost = wildcards(before, after);
        if (!wildcardsGained.isEmpty()) {
            rows.add(DisplayRow.of("Wildcards gained", wildcardsGained));
        }
        if (!wildcardsLost.isEmpty()) {
            rows.add(new DisplayRow("Wildcards lost", wildcardsLost, null));
        }
        if (rows.isEmpty()) {
            rows.add(DisplayRow.of("Permissions", "unchanged"));
        }
        return rows;
    }

    /** What a change of a role's permissions means to those who hold it, as a sentence. */
    String turn(Collection<String> before, Collection<String> after) {
        long gained = count(beyond(after, before));
        long lost = count(beyond(before, after));
        if (gained == 0 && lost == 0) {
            return "Everyone who holds it may do what they could before.";
        }
        String gains = "gains " + Counts.of(gained, "permission", "permissions");
        String loses = "loses " + (gained == 0 ? Counts.of(lost, "permission", "permissions") : String.valueOf(lost));
        String both = lost == 0 ? gains : gained == 0 ? loses : gains + " and " + loses;
        return "Everyone who holds it " + both + ".";
    }

    private static long count(String joined) {
        return joined.isEmpty() ? 0 : joined.split(", ").length;
    }

    /** The wildcards of {@code permissions} that {@code others} do not name, each with what it covers now. */
    private String wildcards(Collection<String> permissions, Collection<String> others) {
        return permissions.stream()
                .filter(permission -> permission.endsWith("*") && !others.contains(permission))
                .distinct()
                .sorted()
                .map(this::covering)
                .collect(Collectors.joining("; "));
    }

    private String covering(String wildcard) {
        if (Permissions.WILDCARD.equals(wildcard)) {
            return wildcard + " (every permission, and any added later)";
        }
        List<String> covered = covered(wildcard);
        return wildcard + " (" + (covered.isEmpty() ? "nothing now" : String.join(", ", covered))
                + ", and any added later)";
    }

    /** The permissions there are now that this one allows. */
    private List<String> covered(String permission) {
        return features.catalogue().stream()
                .map(CatalogueEntry::action)
                .filter(action -> Grant.covers(Set.of(permission), action))
                .sorted()
                .toList();
    }

    /** What {@code permissions} allow and {@code others} do not. */
    private String beyond(Collection<String> permissions, Collection<String> others) {
        Set<String> allowed = new HashSet<>(others);
        return permissions.stream()
                .filter(permission -> !Grant.covers(allowed, permission))
                .flatMap(permission -> uncovered(permission, allowed))
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));
    }

    /** The permission itself, or of a wildcard that {@code allowed} covers in part, the ones it does not. */
    private Stream<String> uncovered(String permission, Set<String> allowed) {
        List<String> meant = covered(permission);
        List<String> missing =
                meant.stream().filter(action -> !Grant.covers(allowed, action)).toList();
        return missing.size() == meant.size() ? Stream.of(permission) : missing.stream();
    }

    /** Where a grant reaches: everywhere, or the named environment or cluster. */
    String scope(String scopeType, UUID scopeId) {
        if (GLOBAL.equals(scopeType)) {
            return "everywhere";
        }
        String name = scopeName(scopeType, scopeId);
        return (ENVIRONMENT.equals(scopeType) ? "environment " : "cluster ") + (name == null ? scopeId : name);
    }

    /** Refuses a scope that does not exist, on which a grant would reach nothing. */
    void requireScope(String scopeType, UUID scopeId) {
        if (GLOBAL.equals(scopeType)) {
            return;
        }
        if (scopeId == null) {
            throw new IllegalArgumentException("scopeId: needed for this scope");
        }
        if (scopeName(scopeType, scopeId) == null) {
            throw new NotFoundException(ENVIRONMENT.equals(scopeType) ? "environment" : "cluster", scopeId);
        }
    }

    private String scopeName(String scopeType, UUID scopeId) {
        return ENVIRONMENT.equals(scopeType) ? scopes.environmentName(scopeId) : scopes.clusterName(scopeId);
    }

    String member(TeamMemberEntity member) {
        return member.getUserId() != null
                ? user(member.getUserId())
                : group(member.getProviderId(), member.getGroupName());
    }

    String user(UUID userId) {
        return "user " + users.findById(userId).map(AppUserEntity::getUsername).orElse(String.valueOf(userId));
    }

    static String group(String providerId, String groupName) {
        return "group " + groupName + " of " + providerId;
    }
}
