package io.github.sudoitir.rahdar.kernel.core;

/** A mutation that is individually well-formed but conflicts with existing state. Mapped to HTTP 409. */
public class ConflictException extends RuntimeException {

    private final transient ProblemType type;

    public ConflictException(ProblemType type, String message) {
        super(message);
        this.type = type;
    }

    /** One the broker answered, keeping its failure so a caller can still read what the broker said. */
    public ConflictException(ProblemType type, String message, Throwable cause) {
        super(message, cause);
        this.type = type;
    }

    public ProblemType type() {
        return type;
    }
}
