package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.PolicyRef;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** The policies behind a request, for its page. */
@Component
@RequiredArgsConstructor
@Slf4j
public class RequestPolicies {

    private final ApprovalPolicyStore policies;

    /**
     * What the policies that held a request ask of it. Empty when a plugin held it, and when the policies cannot be read:
     * the request itself is still shown.
     */
    public Optional<PolicyFacts> of(String providerId, PolicyRef policy) {
        if (!BuiltInApprovalProvider.ID.equals(providerId)) {
            return Optional.empty();
        }
        try {
            return PolicyRefs.resolve(policy, policies::version).map(RequestPolicies::facts);
        } catch (DataAccessException e) {
            log.warn("approval-policies the policies of a request could not be read", e);
            return Optional.empty();
        }
    }

    private static PolicyFacts facts(PolicyRefs.Resolved resolved) {
        EffectiveRule rule = resolved.rule();
        return new PolicyFacts(
                rule.ttlSeconds(),
                rule.tolerancePct(),
                rule.mfaRequired(),
                resolved.parts().stream()
                        .map(part -> new PolicyFacts.HeldBy(part.id(), part.version(), part.name()))
                        .toList());
    }
}
