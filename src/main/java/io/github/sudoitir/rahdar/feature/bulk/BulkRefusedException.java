package io.github.sudoitir.rahdar.feature.bulk;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** A bulk request refused before anything was done, with the problem type it answers as. */
public class BulkRefusedException extends RuntimeException {

    private final transient ProblemType type;

    public BulkRefusedException(ProblemType type, String message) {
        super(message);
        this.type = type;
    }

    public ProblemType type() {
        return type;
    }
}
