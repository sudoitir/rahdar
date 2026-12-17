package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** A Kafka problem that does not answer 409: its type carries the status, its message the detail. */
public class KafkaProblemException extends RuntimeException {

    private final transient ProblemType type;

    public KafkaProblemException(ProblemType type, String message) {
        super(message);
        this.type = type;
    }

    public KafkaProblemException(ProblemType type, String message, Throwable cause) {
        super(message, cause);
        this.type = type;
    }

    public ProblemType type() {
        return type;
    }
}
