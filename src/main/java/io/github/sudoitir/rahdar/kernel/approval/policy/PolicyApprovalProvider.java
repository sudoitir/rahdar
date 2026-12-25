package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions;
import io.github.sudoitir.rahdar.kernel.gate.Approver;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GateDecision;
import io.github.sudoitir.rahdar.kernel.gate.GateRequest;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.RunCheck;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.gate.Vote;
import io.github.sudoitir.rahdar.kernel.gate.VoteCheck;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Rahdar's own approval policies, as the provider that decides when no plugin does (ADR-0298). A change is held by the
 * strictest of the policies that cover it, and one that could weaken the gate is held also when none does. It answers
 * from the policy table alone, so a preview and a submission agree, and a vote or a run is checked against the versions
 * that held the request, whatever the policies say by then.
 */
@Component
@RequiredArgsConstructor
class PolicyApprovalProvider implements BuiltInApprovalProvider {

    static final String NEEDS_SECOND_FACTOR = "The policy asks whoever approves to sign in with a second factor.";
    static final String UNREADABLE = "The policy that held this request cannot be found.";

    private static final String APPROVERS = "Someone else who holds " + ApprovalPermissions.DECIDE;

    private final ApprovalPolicyStore policies;

    @Override
    public boolean enforcing() {
        return policies.any();
    }

    @Override
    public String approverPermission() {
        return ApprovalPermissions.DECIDE;
    }

    @Override
    public GateDecision decide(GateRequest request) {
        return decide(request, List.of(request.scope()));
    }

    @Override
    public GateDecision decide(GateRequest request, Collection<OperationScope> places) {
        List<PolicyVersion> current = policies.current();
        List<PolicyVersion> matched = current.stream()
                .filter(policy ->
                        PolicyMatcher.matches(policy, request.type(), request.traits(), places, request.effect()))
                .toList();
        boolean integrity = !current.isEmpty() && request.traits().contains(Trait.GATE_INTEGRITY);
        if (matched.isEmpty() && !integrity) {
            return new GateDecision.Allow(PolicyRefs.NONE);
        }
        List<EffectiveRule> rules =
                new ArrayList<>(matched.stream().map(EffectiveRule::of).toList());
        if (integrity) {
            rules.add(EffectiveRule.INTEGRITY);
        }
        return new GateDecision.Hold(
                PolicyRefs.encode(matched, integrity),
                Duration.ofSeconds(EffectiveRule.strictest(rules).ttlSeconds()),
                APPROVERS);
    }

    @Override
    public VoteCheck checkVote(HeldOperationView held, Approver approver, Vote vote) {
        if (vote == Vote.REJECT) {
            return VoteCheck.allow();
        }
        Optional<PolicyRefs.Resolved> resolved = PolicyRefs.resolve(held.policy(), policies::version);
        if (resolved.isEmpty()) {
            return VoteCheck.refuse(UNREADABLE);
        }
        return resolved.get().rule().mfaRequired() && approver.mfaVerifiedAt() == null
                ? VoteCheck.refuse(NEEDS_SECOND_FACTOR)
                : VoteCheck.allow();
    }

    @Override
    public RunCheck checkRun(HeldOperationView held, Effect now) {
        Optional<PolicyRefs.Resolved> resolved = PolicyRefs.resolve(held.policy(), policies::version);
        if (resolved.isEmpty()) {
            return RunCheck.refuse(UNREADABLE);
        }
        // A count of 0 that an earlier release stored may have been an unknown one, so it does not count as known.
        if (now.countUnknown() && !held.effect().countUnknown() && held.effect().count() > 0) {
            return RunCheck.refuse("How many " + now.unit() + " it would affect cannot be read now, and "
                    + held.effect().count() + " were approved. Ask for it again.");
        }
        long limit = resolved.get().rule().limit(held.effect().count());
        return now.count() > limit
                ? RunCheck.refuse("It would now affect " + now.count() + " " + now.unit() + ", more than the " + limit
                        + " that was approved. Ask for it again.")
                : RunCheck.allow();
    }
}
