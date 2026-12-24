package io.github.sudoitir.rahdar.feature.requests;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of requests for topics and queues. */
public final class RequestsProblems {

    public static final ProblemType REQUEST_CLOSED = ProblemType.define(
            "request-closed",
            "Request already closed",
            "Someone answered or withdrew the request first. Read it again to see the answer.",
            CONFLICT);

    public static final ProblemType REQUEST_REPEATED = ProblemType.define(
            "request-repeated",
            "Request already open",
            "You already asked for this name on this cluster, or have too many open requests. Withdraw one, or wait for its answer.",
            CONFLICT);

    public static final ProblemType REQUEST_UNANSWERABLE = ProblemType.define(
            "request-unanswerable",
            "Nobody can answer the request",
            "No other user may create the name on this cluster, so nobody would hear of the request. Ask an administrator for access.",
            CONFLICT);

    public static final ProblemType REQUEST_NEEDS_TEAM = ProblemType.define(
            "request-needs-team",
            "Access is given to a team",
            "You belong to no team, or not to the one named, so there is nobody to give the access to. Ask an administrator to add you to a team.",
            CONFLICT);

    private RequestsProblems() {}
}
