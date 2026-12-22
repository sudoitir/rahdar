package io.github.sudoitir.rahdar.kernel.security.internal;

import static io.github.sudoitir.rahdar.kernel.security.AccessOperation.etag;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.DefaultRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.DefaultRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamMemberRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamPatternEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamPatternRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamShareEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamShareRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Keys of what an access change acts on, as it is now. The key is in the change's parameters from when it was asked
 * for, is what the gate compares before a held one runs, and is compared again in the transaction that writes.
 */
@Component
@RequiredArgsConstructor
class AccessStates {

    private final AccessWords words;
    private final UserRoleRepository userRoles;
    private final TeamRepository teams;
    private final TeamPatternRepository patterns;
    private final TeamMemberRepository members;
    private final TeamShareRepository shares;
    private final GroupMappingRepository mappings;
    private final DefaultRoleRepository defaultRoles;

    /** Everything a role says; {@code "none"} for {@code null}. */
    String role(UUID roleId) {
        if (roleId == null) {
            return "none";
        }
        RoleEntity role = words.role(roleId);
        return etag(roleId, role.getName(), words.permissions(roleId), role.isRequiresMfa(), role.isTeamAssignable());
    }

    /** Whether they hold the role there, and what it is: what whoever approves a grant has read. */
    String grant(UUID userId, UUID roleId, String scopeType, UUID scopeId) {
        return etag(userId, scopeType, scopeId, held(userId, roleId, scopeType, scopeId), role(roleId));
    }

    /** A global grant counts whatever id it was stored under. */
    boolean held(UUID userId, UUID roleId, String scopeType, UUID scopeId) {
        return userRoles.findByIdUserId(userId).stream()
                .anyMatch(grant -> grant.getRoleId().equals(roleId)
                        && grant.getScopeType().equals(scopeType)
                        && ScopeIds.of(scopeType, grant.getScopeId()).equals(ScopeIds.of(scopeType, scopeId)));
    }

    String teamName(UUID teamId) {
        return etag(teamId, name(teamId));
    }

    /** The team with everything that is deleted with it. */
    String team(UUID teamId) {
        return etag(
                teamId,
                name(teamId),
                members.findByTeamId(teamId).stream()
                        .map(m -> m.getId() + " " + m.getRoleId())
                        .sorted()
                        .toList(),
                patterns.findByTeamId(teamId).stream()
                        .map(TeamPatternEntity::getId)
                        .sorted()
                        .toList(),
                sharesOf(teamId));
    }

    /** The shares deleted with the team: those it made and those made to it. */
    List<UUID> sharesOf(UUID teamId) {
        return Stream.concat(shares.findByOwnerTeamId(teamId).stream(), shares.findByTargetTeamId(teamId).stream())
                .map(TeamShareEntity::getId)
                .sorted()
                .toList();
    }

    /** A member and the role they have; with {@code newRoleId}, also what the role they get is. */
    String member(UUID teamId, UUID memberId, UUID newRoleId) {
        UUID has = members.findByIdAndTeamId(memberId, teamId)
                .orElseThrow(() -> new NotFoundException("team member", memberId))
                .getRoleId();
        return etag(teamId, memberId, role(has), role(newRoleId));
    }

    String mapping(String providerId, UUID mappingId) {
        GroupMappingEntity mapping = mappings.findByIdAndProviderId(mappingId, providerId)
                .orElseThrow(() -> new NotFoundException("group mapping", mappingId));
        return etag(
                providerId,
                mappingId,
                mapping.getGroupName(),
                mapping.getScopeType(),
                mapping.getScopeId(),
                role(mapping.getRoleId()));
    }

    /** The provider's default role now, and the one it gets. */
    String defaultRole(String providerId, UUID roleId) {
        return etag(providerId, role(currentDefault(providerId)), role(roleId));
    }

    UUID currentDefault(String providerId) {
        return defaultRoles
                .findById(providerId)
                .map(DefaultRoleEntity::getRoleId)
                .orElse(null);
    }

    private String name(UUID teamId) {
        return teams.findById(teamId)
                .orElseThrow(() -> new NotFoundException("team", teamId))
                .getName();
    }
}
