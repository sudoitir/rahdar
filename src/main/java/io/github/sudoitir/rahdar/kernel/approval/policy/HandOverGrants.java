package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions;
import io.github.sudoitir.rahdar.kernel.approval.policy.HandOverStore.Granted;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.security.RolePermissionCopies;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Who may approve and manage after the switch: whoever may in the plugin. Roles get the built-in permission when policies
 * are handed over, so that two approvers are there at the switch, and once more at the switch, for what changed since. What
 * they got is remembered until then: a role that lost the plugin's permission loses the built-in one with it, and
 * withdrawing takes all of it back. A role that had the built-in permission before is never touched.
 */
@Component
@RequiredArgsConstructor
class HandOverGrants {

    private static final String BECAUSE = "approval hand-over";

    private final HandOverStore store;
    private final RolePermissionCopies roles;

    record Change(List<RoleGrant> give, List<Granted> takeBack) {

        boolean isEmpty() {
            return give.isEmpty() && takeBack.isEmpty();
        }
    }

    /** What has to change so that the roles correspond. Either permission may be {@code null}: nothing stands for it. */
    Change plan(String approverPermission, String managePermission) {
        List<Granted> stale = store.grants().stream()
                .filter(granted -> !roles.holds(granted.roleId(), granted.heldPermission()))
                .toList();
        return new Change(
                Stream.concat(
                                missing(approverPermission, ApprovalPermissions.DECIDE),
                                missing(managePermission, ApprovalPermissions.MANAGE))
                        .toList(),
                stale);
    }

    /** In the caller's transaction, under the lock of access changes. */
    void apply(Change change) {
        change.takeBack().forEach(this::takeBack);
        for (RoleGrant grant : change.give()) {
            roles.add(grant.roleId(), grant.role(), grant.permission(), BECAUSE);
            store.add(new Granted(grant.roleId(), grant.permission(), grant.heldPermission()));
        }
    }

    void takeBackAll() {
        store.grants().forEach(this::takeBack);
    }

    private void takeBack(Granted granted) {
        roles.remove(granted.roleId(), granted.permission(), BECAUSE);
        store.remove(granted);
    }

    private Stream<RoleGrant> missing(String held, String wanted) {
        return held == null || held.equals(wanted)
                ? Stream.empty()
                : roles.lacking(held, wanted).stream()
                        .map(role -> new RoleGrant(role.roleId(), role.role(), held, wanted, role.users()));
    }
}
