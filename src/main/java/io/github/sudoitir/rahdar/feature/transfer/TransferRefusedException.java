package io.github.sudoitir.rahdar.feature.transfer;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** A transfer request refused before anything was done, with the problem type it answers as. */
public class TransferRefusedException extends RuntimeException {

    private final transient ProblemType type;

    public TransferRefusedException(ProblemType type, String message) {
        super(message);
        this.type = type;
    }

    public ProblemType type() {
        return type;
    }
}
