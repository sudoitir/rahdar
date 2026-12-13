package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** A dead-letter mapping that names a topic that is not there or is not a log; the field says which (400). */
public class DeadLetterMappingException extends RuntimeException {

    private final transient ProblemType type;
    private final String field;

    public DeadLetterMappingException(ProblemType type, String field, String message) {
        super(message);
        this.type = type;
        this.field = field;
    }

    public ProblemType type() {
        return type;
    }

    public String field() {
        return field;
    }
}
