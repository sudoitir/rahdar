package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions;
import io.github.sudoitir.rahdar.kernel.approval.policy.HandOverStore.Granted;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.security.RolePermissionCopies;
import io.github.sudoitir.rahdar.kernel.security.RolePermissionsEdited;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Who may approve and manage after the switch: whoever may in the plugin. Roles get the built-in permission when policies
 * are handed over, so that two approvers are there at the switch, and once more at the switch, for what changed since. What
 * they got is remembered until then: a role that lost the plugin's permission loses the built-in one with it, and
 * withdrawing takes all of it back. A role that had the built-in permission before is never touched, and neither is one
 * whose permissions somebody saved since: what it holds now is what they chose.
 */
@Component
@RequiredArgsConstructor
class HandOverGrants {

    private static final String BECAUSE = "approval hand-over";

    private final HandOverStore store;
    private final RolePermissionCopies roles;

    /**
     * @param takeBack what a role got and no longer has a reason to hold
     * @param rename what a role keeps because of another permission of the plugin than the one it got it for
     */
    record Change(List<RoleGrant> give, List<Granted> takeBack, List<Granted> rename) {

        boolean isEmpty() {
            return give.isEmpty() && takeBack.isEmpty() && rename.isEmpty();
        }

        /** Whether any role holds something else afterwards. */
        boolean changesRoles() {
            return !give.isEmpty() || !takeBack.isEmpty();
        }
    }

    /** What has to change so that the roles correspond. Either permission may be {@code null}: nothing stands for it. */
    Change plan(String approverPermission, String managePermission) {
        List<Granted> takeBack = new ArrayList<>();
        List<Granted> rename = new ArrayList<>();
        for (Granted granted : store.grants()) {
            String reason = ApprovalPermissions.DECIDE.equals(granted.permission()) ? approverPermission : managePermission;
            if (reason == null || !roles.holds(granted.roleId(), reason)) {
                takeBack.add(granted);
            } else if (!reason.equals(granted.heldPermission())) {
                rename.add(new Granted(granted.roleId(), granted.permission(), reason));
            }
        }
        return new Change(
                Stream.concat(
                                missing(approverPermission, ApprovalPermissions.DECIDE),
                                missing(managePermission, ApprovalPermissions.MANAGE))
                        .toList(),
                List.copyOf(takeBack),
                List.copyOf(rename));
    }

    /** In the caller's transaction, under the lock of access changes. */
    void apply(Change change) {
        takeBack(change.takeBack());
        give(change);
    }

    void give(Change change) {
        change.rename().forEach(store::add);
        for (RoleGrant grant : change.give()) {
            roles.add(grant.roleId(), grant.role(), grant.permission(), BECAUSE);
            store.add(new Granted(grant.roleId(), grant.permission(), grant.heldPermission()));
        }
    }

    void takeBack(List<Granted> grants) {
        for (Granted granted : grants) {
            roles.remove(granted.roleId(), granted.permission(), BECAUSE);
            store.remove(granted);
        }
    }

    /** With the names of the roles, for people. A role that is gone is left out. */
    List<RoleGrant> described(List<Granted> grants) {
        return grants.stream()
                .flatMap(granted -> roles.role(granted.roleId()).stream()
                        .map(role -> new RoleGrant(
                                role.id(),
                                role.name(),
                                granted.heldPermission(),
                                granted.permission(),
                                role.users())))
                .toList();
    }

    /** Somebody decided what the role holds: what it got is theirs to keep or to take away. */
    @EventListener
    void onRolePermissionsEdited(RolePermissionsEdited edited) {
        store.forgetGrantsOf(edited.roleId());
    }

    private Stream<RoleGrant> missing(String held, String wanted) {
        return held == null || held.equals(wanted)
                ? Stream.empty()
                : roles.lacking(held, wanted).stream()
                        .map(role -> new RoleGrant(role.id(), role.name(), held, wanted, role.users()));
    }
}
