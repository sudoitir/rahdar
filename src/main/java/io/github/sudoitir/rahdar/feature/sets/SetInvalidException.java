package io.github.sudoitir.rahdar.feature.sets;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A set that cannot be planned, with every mistake found in it. */
public class SetInvalidException extends RuntimeException {

    private final transient List<SetProblem> problems;
    private final int total;

    SetInvalidException(List<SetProblem> problems, int total) {
        super(
                total == 1
                        ? "The set has 1 mistake. Nothing was planned."
                        : "The set has " + total + " mistakes. Nothing was planned.");
        this.problems = new ArrayList<>(problems);
        this.total = total;
    }

    public List<SetProblem> problems() {
        return Collections.unmodifiableList(problems);
    }

    /** How many there are, which can be more than are listed. */
    public int total() {
        return total;
    }
}
