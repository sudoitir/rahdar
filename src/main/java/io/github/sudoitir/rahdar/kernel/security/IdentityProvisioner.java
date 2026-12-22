package io.github.sudoitir.rahdar.kernel.security;

import io.github.sudoitir.rahdar.kernel.security.internal.AccessChangeLock;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.DefaultRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.DefaultRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamMemberRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserGroupEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserGroupRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns an identity established by an external provider into a Rahdar user (ADR-0073). Users
 * are keyed by provider and subject, so the same subject from two providers is two accounts.
 * The provider's group mappings are re-applied at every sign-in, so a change in group
 * membership takes effect at the next one; a user whose groups match no mapping gets the
 * provider's default role, or is refused when it has none, unless they are a team member, directly or
 * through one of their groups. The groups they were in are kept, so teams that hold a group reach its users.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class IdentityProvisioner {

    private static final String GLOBAL = "GLOBAL";
    private static final String ADMIN = "ADMIN";

    private final AppUserRepository users;
    private final GroupMappingRepository mappings;
    private final DefaultRoleRepository defaultRoles;
    private final UserRoleRepository userRoles;
    private final UserGroupRepository userGroups;
    private final TeamMemberRepository teamMembers;
    private final AccessChanges accessChanges;
    private final RoleRepository roles;
    private final AccessChangeLock oneAtATime;
    private final AdministrationAudit audit;

    /**
     * The signed-in principal, or empty when the user is disabled, or no mapping or default role applies and
     * they are in no team.
     */
    @Transactional
    public Optional<RahdarPrincipal> provision(ExternalIdentity identity) {
        AppUserEntity user = users.findByProviderIdAndExternalSubject(identity.providerId(), identity.subject())
                .orElseGet(() -> users.save(AppUserEntity.external(
                        identity.providerId(), identity.subject(), freeUsername(identity), identity.email())));
        if (user.isDisabled()) {
            return Optional.empty();
        }
        Grants grants = grantsOf(user.getId(), identity);
        boolean losesAny = !grants.lost().isEmpty();
        if (losesAny) {
            // Only a sign-in that takes something away waits for other access changes, and before it writes a row.
            oneAtATime.take();
            grants = grantsOf(user.getId(), identity);
        }
        replaceGroups(user.getId(), identity);
        boolean holdsRole = apply(user, grants);
        if (losesAny) {
            accessChanges.changedFor(user.getId());
        } else {
            accessChanges.gainedFor(user.getId());
        }
        if (!holdsRole && !teamMembers.isMemberOfAny(user.getId())) {
            return Optional.empty();
        }
        return Optional.of(RahdarPrincipal.live(user.getId(), user.getUsername(), false));
    }

    /**
     * Usernames are unique across providers, ignoring case, so a name already taken is qualified with the
     * provider id.
     */
    private String freeUsername(ExternalIdentity identity) {
        return users.existsByUsernameIgnoreCase(identity.username())
                ? identity.username() + "@" + identity.providerId()
                : identity.username();
    }

    /**
     * What a sign-in makes of the user's grants.
     *
     * @param desired what the mappings, or the default role, give them now
     * @param lost grants a mapping gave that none gives any more
     * @param respelled grants that stay, stored under another scope id than the one that is used now
     */
    private record Grants(Set<UserRoleEntity.Key> desired, List<UserRoleEntity> lost, List<UserRoleEntity> respelled) {}

    /**
     * ponytail: a grant counts as mapping-derived when its (role, scope) matches one of the
     * provider's mappings; there is no "derived" flag on {@code user_role}. A hand-made grant
     * identical to a mapping's is removed with it. Add a column if that ever matters.
     */
    private Grants grantsOf(UUID userId, ExternalIdentity identity) {
        Set<UserRoleEntity.Key> mapped = new HashSet<>();
        Set<UserRoleEntity.Key> desired = new HashSet<>();
        for (GroupMappingEntity m : mappings.findByProviderId(identity.providerId())) {
            UserRoleEntity.Key key = key(userId, m.getRoleId(), m.getScopeType(), m.getScopeId());
            mapped.add(key);
            if (identity.groups().contains(m.getGroupName())) {
                desired.add(key);
            }
        }
        if (desired.isEmpty()) {
            defaultRoles
                    .findById(identity.providerId())
                    .map(DefaultRoleEntity::getRoleId)
                    .ifPresent(fallback -> desired.add(key(userId, fallback, GLOBAL, ScopeIds.GLOBAL)));
        }
        List<UserRoleEntity> lost = new ArrayList<>();
        List<UserRoleEntity> respelled = new ArrayList<>();
        for (UserRoleEntity existing : userRoles.findByIdUserId(userId)) {
            UserRoleEntity.Key reached =
                    key(userId, existing.getRoleId(), existing.getScopeType(), existing.getScopeId());
            if (mapped.contains(reached) && !desired.contains(reached)) {
                lost.add(existing);
            } else if (mapped.contains(reached) && !reached.equals(existing.getId())) {
                respelled.add(existing);
            }
        }
        return new Grants(desired, lost, respelled);
    }

    /**
     * Gives and takes the grants. What only this user can do for everyone stays: the last administrator keeps ADMIN,
     * and no sign-in leaves too few people to approve. The sign-in itself is never refused for it.
     *
     * @return false when the user holds no role from this provider
     */
    private boolean apply(AppUserEntity user, Grants grants) {
        List<UserRoleEntity> removed = new ArrayList<>();
        boolean kept = false;
        for (UserRoleEntity grant : grants.lost()) {
            if (isLastAdministrator(user.getId(), grant)) {
                keep(user, grant, "They are the last administrator.");
                kept = true;
            } else {
                userRoles.delete(grant);
                removed.add(grant);
            }
        }
        userRoles.deleteAll(grants.respelled());
        for (UserRoleEntity.Key key : grants.desired()) {
            if (userRoles.findById(key).isEmpty()) {
                userRoles.save(
                        new UserRoleEntity(key.getUserId(), key.getRoleId(), key.getScopeType(), key.getScopeId()));
            }
        }
        List<UserRoleEntity> global = removed.stream()
                .filter(grant -> GLOBAL.equals(grant.getScopeType()))
                .toList();
        if (!global.isEmpty()) {
            userRoles.flush();
            Optional<String> refusal = accessChanges.refusal();
            if (refusal.isPresent()) {
                for (UserRoleEntity grant : global) {
                    userRoles.save(new UserRoleEntity(user.getId(), grant.getRoleId(), GLOBAL, ScopeIds.GLOBAL));
                    keep(user, grant, "Without it too few people could approve requests.");
                }
                kept = true;
            }
        }
        return kept || !grants.desired().isEmpty();
    }

    private boolean isLastAdministrator(UUID userId, UserRoleEntity grant) {
        return GLOBAL.equals(grant.getScopeType())
                && ADMIN.equals(roleName(grant))
                && userRoles.countAdministratorsBeside(userId) == 0;
    }

    private void keep(AppUserEntity user, UserRoleEntity grant, String reason) {
        String role = roleName(grant);
        log.warn(
                "Sign-in kept the role {} of user {}, which their directory groups no longer give: {}",
                role,
                user.getId(),
                reason);
        audit.changed("GRANT_KEPT", "user", user.getUsername(), Map.of("role", role, "reason", reason));
    }

    private String roleName(UserRoleEntity grant) {
        return roles.findById(grant.getRoleId()).map(RoleEntity::getName).orElse("?");
    }

    /** The user's groups become exactly the ones the provider reported now. */
    private void replaceGroups(UUID userId, ExternalIdentity identity) {
        Set<String> reported = identity.groups() == null ? Set.of() : identity.groups();
        Set<String> kept = new HashSet<>();
        for (UserGroupEntity stored : userGroups.findByIdUserId(userId)) {
            if (stored.getProviderId().equals(identity.providerId()) && reported.contains(stored.getGroupName())) {
                kept.add(stored.getGroupName());
            } else {
                userGroups.delete(stored);
            }
        }
        reported.stream()
                .filter(group -> !kept.contains(group))
                .forEach(group -> userGroups.save(new UserGroupEntity(userId, identity.providerId(), group)));
    }

    private static UserRoleEntity.Key key(UUID userId, UUID roleId, String scopeType, UUID scopeId) {
        return new UserRoleEntity(userId, roleId, scopeType, ScopeIds.of(scopeType, scopeId)).getId();
    }
}
