package io.github.sudoitir.rahdar.feature.resources;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of listing, truncating and managing resources (ADR-0260). */
public final class ResourcesProblems {

    public static final ProblemType TRUNCATE_REFUSED = ProblemType.define(
            "truncate-refused",
            "Conflict",
            "The driver cannot make this cut, for example on a compacted topic or an offset out of range. The detail gives the driver's reason; choose another position.",
            CONFLICT);

    private ResourcesProblems() {}
}
