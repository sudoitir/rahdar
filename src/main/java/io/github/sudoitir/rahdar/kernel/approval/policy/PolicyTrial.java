package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyCreateParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyDeleteParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyUpdateParams;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/**
 * A change of one policy, tried on a change that was made: whether the policy would have held it, before and after.
 *
 * @param before what the policy says now, or {@code null} for a new one
 * @param after what it would say, or {@code null} for one that is deleted
 */
public record PolicyTrial(PolicyDraft before, PolicyDraft after) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Whether each side covers a change. A side without a policy covers nothing. */
    public record Verdict(boolean before, boolean after) {

        public boolean differs() {
            return before != after;
        }
    }

    /** What a request of {@code type} changes, from its parameters; empty when it changes no single policy. */
    public static Optional<PolicyTrial> of(String type, String params) {
        return switch (type) {
            case ApprovalPolicies.CREATE ->
                Optional.of(new PolicyTrial(
                        null, JSON.readValue(params, PolicyCreateParams.class).policy()));
            case ApprovalPolicies.UPDATE -> {
                PolicyUpdateParams p = JSON.readValue(params, PolicyUpdateParams.class);
                yield Optional.of(new PolicyTrial(p.before(), p.policy()));
            }
            case ApprovalPolicies.DELETE ->
                Optional.of(new PolicyTrial(
                        JSON.readValue(params, PolicyDeleteParams.class).before(), null));
            default -> Optional.empty();
        };
    }

    /**
     * Empty when what was recorded of the change does not say.
     *
     * @param traits {@code null} when they were not recorded
     * @param places where it is known to act
     * @param allPlaces whether that is everywhere it acts
     * @param effect {@code null} when it was not recorded
     */
    public Optional<Verdict> judge(
            String type, Set<Trait> traits, Collection<OperationScope> places, boolean allPlaces, Effect effect) {
        Optional<Boolean> then = side(before, type, traits, places, allPlaces, effect);
        Optional<Boolean> next = side(after, type, traits, places, allPlaces, effect);
        return then.flatMap(b -> next.map(a -> new Verdict(b, a)));
    }

    private static Optional<Boolean> side(
            PolicyDraft policy,
            String type,
            Set<Trait> traits,
            Collection<OperationScope> places,
            boolean allPlaces,
            Effect effect) {
        return policy == null
                ? Optional.of(false)
                : PolicyMatcher.covered(policy, type, traits, places, allPlaces, effect);
    }
}
