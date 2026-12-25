package io.github.sudoitir.rahdar.feature.sets;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The mistakes found so far, so that all of them are told at once. */
class SetMistakes {

    /** The most that are listed: a file of the wrong format has one on every line. */
    static final int LISTED = 500;

    private final List<SetProblem> found = new ArrayList<>();
    private int total;

    void add(String document, Integer line, String entry, String field, String message) {
        total++;
        if (found.size() < LISTED) {
            found.add(new SetProblem(document, line, entry, field, message));
        }
    }

    int total() {
        return total;
    }

    void throwIfAny() {
        if (total > 0) {
            throw new SetInvalidException(
                    found.stream()
                            .sorted(Comparator.comparing(SetProblem::document)
                                    .thenComparing(p -> p.line() == null ? 0 : p.line()))
                            .toList(),
                    total);
        }
    }
}
