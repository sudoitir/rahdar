package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/**
 * A decision on a held request was refused by Rahdar's rules or the provider's (ADR-0181). It was audited and
 * recorded on the request's timeline before this was thrown.
 */
public class VoteRefusedException extends RuntimeException {

    private final transient ProblemType type;

    VoteRefusedException(ProblemType type, String message) {
        super(message);
        this.type = type;
    }

    public ProblemType type() {
        return type;
    }
}
