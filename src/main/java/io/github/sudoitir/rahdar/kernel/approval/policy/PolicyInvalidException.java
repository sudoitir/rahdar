package io.github.sudoitir.rahdar.kernel.approval.policy;

import java.util.List;
import java.util.stream.Collectors;

/** A policy breaks the rules of {@link PolicyValidator}. The API answers {@code validation}, naming each field. */
public class PolicyInvalidException extends IllegalArgumentException {

    private final transient List<PolicyViolation> violations;

    PolicyInvalidException(List<PolicyViolation> violations) {
        super(violations.stream()
                .map(violation -> violation.field() + ": " + violation.message())
                .collect(Collectors.joining(" ")));
        this.violations = List.copyOf(violations);
    }

    public List<PolicyViolation> violations() {
        return violations;
    }
}
