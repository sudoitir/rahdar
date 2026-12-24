package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.security.AccessLoader;
import io.github.sudoitir.rahdar.kernel.security.PermissionHolders;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.security.TeamIndex;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who holds a permission, decided by the same {@link PermissionResolver} every request goes through, on
 * each enabled user's current access snapshot. It asks every enabled account in turn, so it costs one
 * check per user, and stops at the limit.
 */
@Component
@RequiredArgsConstructor
class EffectivePermissionHolders implements PermissionHolders {

    private final AppUserRepository users;
    private final PermissionResolver perm;
    private final TeamIndex teams;
    private final AccessLoader access;

    @Override
    @Transactional(readOnly = true)
    public List<UUID> holders(UUID clusterId, String permission, int limit) {
        return whoever(user -> perm.can(user, clusterId, permission), limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> holders(UUID clusterId, ResourceRef resource, String permission, int limit) {
        return whoever(user -> perm.can(user, clusterId, resource, permission), limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> ownersHolding(UUID clusterId, ResourceRef resource, String permission, int limit) {
        return teams.ownerOf(clusterId, resource)
                .map(team -> whoever(
                        user -> access.of(user.userId()).holdsInTeam(team, permission)
                                && perm.can(user, clusterId, resource, permission),
                        limit))
                .orElseGet(List::of);
    }

    private List<UUID> whoever(Predicate<RahdarPrincipal> may, int limit) {
        return users.findByDisabledFalseOrderByCreatedAt().stream()
                .filter(u -> may.test(RahdarPrincipal.live(u.getId(), u.getUsername(), false)))
                .map(AppUserRepository.EnabledAccount::getId)
                .limit(limit)
                .toList();
    }
}
