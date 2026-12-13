package io.github.sudoitir.rahdar.platform.governance;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the content policy: masking rules and classification findings (ADR-0260). */
public final class GovernanceProblems {

    public static final ProblemType FINDING_ALREADY_DECIDED = ProblemType.define(
            "finding-already-decided",
            "Conflict",
            "The finding was already accepted or dismissed, so it cannot be decided again. Change the masking rule instead.",
            CONFLICT);

    public static final ProblemType BUILTIN_RULE_IMMUTABLE = ProblemType.define(
            "builtin-rule-immutable",
            "Conflict",
            "A built-in masking rule can only be enabled or disabled. Add a rule of your own to change what is masked.",
            CONFLICT);

    public static final ProblemType BUILTIN_RULE_NOT_DELETABLE = ProblemType.define(
            "builtin-rule-not-deletable",
            "Conflict",
            "A built-in masking rule cannot be deleted. Disable it instead.",
            CONFLICT);

    private GovernanceProblems() {}
}
