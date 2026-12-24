package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.security.AccessLoader;
import io.github.sudoitir.rahdar.kernel.security.PatternKind;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.security.TeamSharing;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamRepository;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.ShareRequest;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** {@link TeamSharing} by the rules of {@link TeamService}. */
@Component
@RequiredArgsConstructor
class OwnedNameSharing implements TeamSharing {

    private final TeamService service;
    private final TeamIndex index;
    private final TeamRepository teams;
    private final AppUserRepository users;
    private final AccessLoader access;

    @Override
    public List<TeamRef> teamsOf(UUID userId) {
        return teams.findAllById(access.of(userId).teamPermissions().keySet()).stream()
                .map(t -> new TeamRef(t.getId(), t.getName()))
                .sorted(Comparator.comparing(TeamRef::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Override
    public boolean mayShare(UUID clusterId, ResourceRef resource) {
        return service.mayShareFor(index.ownerOf(clusterId, resource).orElse(null));
    }

    @Override
    public void requireMayShare(UUID clusterId, ResourceRef resource) {
        if (!mayShare(clusterId, resource)) {
            throw new AccessDeniedException(
                    "Only an admin of the owning team or a user administrator can answer this.");
        }
    }

    @Override
    public List<UUID> ownersWhoMayShare(UUID clusterId, ResourceRef resource, int limit) {
        return index.ownerOf(clusterId, resource)
                .map(team -> users.findByDisabledFalseOrderByCreatedAt().stream()
                        .map(AppUserRepository.EnabledAccount::getId)
                        .filter(id -> access.of(id).holdsInTeam(team, Permissions.TEAM_ADMIN))
                        .limit(limit)
                        .toList())
                .orElseGet(List::of);
    }

    @Override
    public void share(UUID clusterId, UUID ownerTeamId, ResourceRef resource, UUID targetTeamId, UUID roleId) {
        PatternKind kind = PatternKind.valueOf(resource.type().name());
        service.addShare(ownerTeamId, new ShareRequest(targetTeamId, clusterId, kind, resource.name(), roleId));
    }
}
