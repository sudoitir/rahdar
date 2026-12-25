package io.github.sudoitir.rahdar.feature.sets;

import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of sets (ADR-0260). */
public final class SetsProblems {

    public static final ProblemType SET_INVALID = ProblemType.define(
            "set-invalid",
            "The set cannot be read",
            "The set or its values have mistakes, so nothing was planned. The property problems lists them, each with its"
                    + " document, line, entry, field and what to do. Correct them and send the set again.",
            UNPROCESSABLE_ENTITY);

    private SetsProblems() {}
}
