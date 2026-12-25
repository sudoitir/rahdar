package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What of an operation its reader may know, once they may read it. It can act on more clusters than its own, and
 * reading one gives no right to know what happened on another: not its name, its resources, or what it answered.
 */
@Component
@RequiredArgsConstructor
class OperationSight {

    static final String CAUSE_WITHHELD =
            "The cause is not shown, because part of this happens where you have no access.";

    private final OperationStore store;
    private final OperationReaders readers;
    private final PermissionResolver permissions;
    private final ScopeHierarchy scopes;

    /**
     * An operation as one reader comes to it.
     *
     * @param home the cluster it is filed under, or null
     * @param also the other clusters it says it acts on; null when that was not recorded
     * @param mine whether it is the reader's own
     * @param held whether it was a request, which its approvers read wherever they decide
     */
    record Subject(UUID id, UUID home, Collection<UUID> also, boolean mine, boolean held) {}

    /** Where each of these operations wrote audit events; nothing for a reader from whom none are kept. */
    Map<UUID, List<OperationStore.Place>> places(RahdarPrincipal me, Collection<UUID> ids) {
        boolean readsAll = permissions.can(me, null, Permissions.CLUSTER_READ)
                && permissions.can(me, null, Permissions.USER_ADMIN);
        return readsAll || ids.isEmpty() ? Map.of() : store.places(ids);
    }

    /** The error as this reader may know it: as it is, unless it may tell of a cluster they may not read. */
    String error(RahdarPrincipal me, Subject operation, List<OperationStore.Place> places, String error) {
        if (error == null) {
            return null;
        }
        boolean elsewhere = Stream.concat(
                        places.stream().map(OperationStore.Place::clusterId),
                        operation.also() == null ? Stream.empty() : operation.also().stream())
                .anyMatch(cluster -> !shows(me, operation, cluster));
        // A step they may read says the same.
        boolean known = places.stream().anyMatch(place -> place.sameError() && shows(me, operation, place.clusterId()));
        return elsewhere && !known ? CAUSE_WITHHELD : error;
    }

    /** Whether what the operation did there may be shown; null is what it did on no cluster. */
    boolean shows(RahdarPrincipal me, Subject operation, UUID clusterId) {
        if (clusterId == null ? operation.home() == null : clusterId.equals(operation.home())) {
            return true;
        }
        if (operation.mine()
                && (clusterId == null
                        || scopes.clusterName(clusterId) == null
                        || permissions.canSeeCluster(me, clusterId))) {
            return true;
        }
        return readers.mayRead(me, clusterId)
                || (operation.held()
                        && OperationReaders.tokenOf(me) == null
                        && permissions.can(me, clusterId, ApprovalPermissions.DECIDE));
    }
}
