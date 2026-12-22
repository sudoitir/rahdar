package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions;
import io.github.sudoitir.rahdar.kernel.approval.ApprovalProblems;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.ApproverPool;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry.Replica;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.SecondFactors;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What has to be true before policies start to decide, so that they can: every live instance knows them, two people may
 * approve, and a policy that covers its own removal asks for nothing those people cannot do. Asked under the lock that
 * access changes take, the answers stay true until the transaction ends.
 */
@Component
@RequiredArgsConstructor
class PolicySafeguards {

    private final UngatedReplicas ungated;
    private final ApproverHeadcount approvers;

    /** Absent while password sign-in is switched off; then nobody can prove one here. */
    private final Optional<SecondFactors> factors;

    /** An instance of an older release would run what the policies cover. */
    Optional<ConflictException> olderRelease() {
        List<Replica> older = ungated.live();
        return older.isEmpty()
                ? Optional.empty()
                : Optional.of(new ConflictException(
                        ApprovalProblems.APPROVAL_RELEASES_DIFFER,
                        "An older release still runs (" + releases(older) + ") and would run changes without approval."
                                + " Finish the upgrade first."));
    }

    /** Counted by the permission: the pool of the armed provider is empty until there is a policy. */
    Optional<ConflictException> tooFewApprovers() {
        return tooFewApprovers(Set.of());
    }

    /** @param losing roles that are about to lose the permission */
    Optional<ConflictException> tooFewApprovers(Set<UUID> losing) {
        int holding = approvers.holdingWithout(ApprovalPermissions.DECIDE, losing);
        return holding >= ApproverPool.QUORUM
                ? Optional.empty()
                : Optional.of(new ConflictException(
                        ApprovalProblems.APPROVER_QUORUM,
                        "A policy needs at least " + ApproverPool.QUORUM + " people who may approve, and "
                                + (holding == 1 ? "1 person" : holding + " people") + " may. Grant "
                                + ApprovalPermissions.DECIDE + " for the whole installation to more people first."));
    }

    /**
     * A policy that covers changes of policies, or of whatever could weaken the gate, and asks for a second factor could
     * otherwise be neither changed nor deleted. The vote accepts only a factor proved to this installation.
     */
    Optional<PolicyViolation> secondFactorMissing(PolicyDraft policy) {
        if (!policy.mfaRequired() || !coversTheGate(policy)) {
            return Optional.empty();
        }
        long able = approvers.holders(ApprovalPermissions.DECIDE).stream()
                .filter(id -> factors.map(factor -> factor.canProve(id)).orElse(false))
                .count();
        return able >= ApproverPool.QUORUM
                ? Optional.empty()
                : Optional.of(new PolicyViolation(
                        "mfaRequired",
                        "This policy also covers changes that could weaken approvals, such as deleting it, so at least "
                                + ApproverPool.QUORUM + " people who may approve need a second factor here, and " + able
                                + (able == 1 ? " has" : " have")
                                + " one. An account that uses single sign-on cannot have one."));
    }

    private static boolean coversTheGate(PolicyDraft policy) {
        PolicyVersion version = new PolicyVersion(null, 1, false, null, null, null, policy);
        return policy.traits().contains(Trait.GATE_INTEGRITY)
                || ApprovalPolicies.CHANGES.stream()
                        .anyMatch(type -> PolicyMatcher.matches(
                                version,
                                type,
                                ApprovalPolicies.TRAITS,
                                List.of(OperationScope.GLOBAL),
                                new Effect(1, PolicyOperations.UNIT, "", null)));
    }

    private static String releases(List<Replica> replicas) {
        return replicas.stream()
                .map(replica -> replica.version() + " on " + replica.host())
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));
    }
}
