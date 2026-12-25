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
        return ids.isEmpty() || readsAll(me) ? Map.of() : store.places(ids);
    }

    /** The error as this reader may know it: as it is, unless it may tell of a cluster they may not read. */
    String error(RahdarPrincipal me, Subject operation, List<OperationStore.Place> places, String error) {
        if (error == null || OperationRuns.OWN_WORDS.contains(error)) {
            return error;
        }
        if (places.isEmpty() && operation.also() == null) {
            // Nothing says where it acted.
            return readsAll(me) ? error : CAUSE_WITHHELD;
        }
        boolean elsewhere = Stream.concat(
                        places.stream().map(OperationStore.Place::clusterId),
                        operation.also() == null ? Stream.empty() : operation.also().stream())
                .anyMatch(cluster -> !shows(me, operation, cluster));
        // A step they may read says the same, and none that they may not read does.
        List<OperationStore.Place> telling =
                places.stream().filter(OperationStore.Place::sameError).toList();
        boolean known =
                !telling.isEmpty() && telling.stream().allMatch(place -> shows(me, operation, place.clusterId()));
        return elsewhere && !known ? CAUSE_WITHHELD : error;
    }

    /** How a request ended, in words this reader may read: what went wrong may tell of a cluster they may not. */
    String outcome(RahdarPrincipal me, HeldRow row) {
        return switch (row.state()) {
            case FAILED, REFUSED, OUTCOME_UNKNOWN ->
                error(
                        me,
                        new Subject(
                                row.id(),
                                row.clusterId(),
                                row.alsoClusterIds(),
                                OperationReaders.owns(me, row.requesterId(), row.tokenId()),
                                true),
                        places(me, List.of(row.id())).getOrDefault(row.id(), List.of()),
                        row.outcomeDetail());
            default -> row.outcomeDetail();
        };
    }

    private boolean readsAll(RahdarPrincipal me) {
        return permissions.can(me, null, Permissions.CLUSTER_READ) && permissions.can(me, null, Permissions.USER_ADMIN);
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
