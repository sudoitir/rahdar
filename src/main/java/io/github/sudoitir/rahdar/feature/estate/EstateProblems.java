package io.github.sudoitir.rahdar.feature.estate;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the estate dashboard and its search (ADR-0260). */
public final class EstateProblems {

    public static final ProblemType RANGE_UNKNOWN = ProblemType.define(
            "range-unknown",
            "The range is not offered",
            "The time range in the request is not one the estate offers. The detail lists the ranges it does; use one of them.",
            BAD_REQUEST);

    public static final ProblemType QUERY_TOO_SHORT = ProblemType.define(
            "query-too-short",
            "The query is too short",
            "The search text is shorter than the minimum, which keeps a search across every cluster from matching nearly everything. Type a longer query.",
            BAD_REQUEST);

    private EstateProblems() {}
}
