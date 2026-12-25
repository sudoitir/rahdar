package io.github.sudoitir.rahdar.platform.pluginclusters;

import java.util.List;

/** What was entered for a cluster is not what its kind asks for. */
public class InvalidClusterException extends RuntimeException {

    /** No message repeats what was entered. */
    public record Mistake(String field, String message) {}

    private final transient List<Mistake> mistakes;

    public InvalidClusterException(List<Mistake> mistakes) {
        super("Some fields are not right.");
        this.mistakes = List.copyOf(mistakes);
    }

    public List<Mistake> mistakes() {
        return mistakes;
    }
}
