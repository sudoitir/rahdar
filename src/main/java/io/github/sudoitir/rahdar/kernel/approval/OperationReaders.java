package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.kernel.security.TokenPrincipal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Who may read an operation, wherever one is shown: its own page, or as an example on another. */
@Component
@RequiredArgsConstructor
class OperationReaders {

    private final PermissionResolver permissions;
    private final ScopeHierarchy scopes;

    /** Whether it is theirs. An API token may be narrower than its owner, so it owns only what was done with it. */
    static boolean owns(RahdarPrincipal me, UUID userId, UUID tokenId) {
        UUID token = tokenOf(me);
        return me.userId().equals(userId) && (token == null || token.equals(tokenId));
    }

    /** Whether they may read what others did there: on a cluster, or in the installation when it names none that exists. */
    boolean mayRead(RahdarPrincipal me, UUID clusterId) {
        return clusterId == null || scopes.clusterName(clusterId) == null
                ? permissions.can(me, null, Permissions.USER_ADMIN)
                : permissions.can(me, clusterId, Permissions.CLUSTER_READ);
    }

    /** The API token the caller came in with, or null for a session. */
    static UUID tokenOf(RahdarPrincipal me) {
        return me instanceof TokenPrincipal token ? token.tokenId() : null;
    }
}
