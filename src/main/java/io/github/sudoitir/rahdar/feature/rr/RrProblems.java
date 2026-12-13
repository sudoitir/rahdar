package io.github.sudoitir.rahdar.feature.rr;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of request-reply tracing (ADR-0260). */
public final class RrProblems {

    public static final ProblemType DUPLICATE_RR_EXPECTATION = ProblemType.define(
            "duplicate-rr-expectation",
            "Conflict",
            "The request destination is already traced on this cluster. Edit the existing expectation instead.",
            CONFLICT);

    private RrProblems() {}
}
