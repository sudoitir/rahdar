package io.github.sudoitir.rahdar.feature.apitokens;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of API tokens (ADR-0260). */
public final class ApiTokensProblems {

    public static final ProblemType RATE_LIMITED = ProblemType.define(
            "rate-limited",
            "Too many requests",
            "The token made more requests than its rate limit allows. Wait for the Retry-After seconds and retry, or slow the client down.",
            TOO_MANY_REQUESTS);

    public static final ProblemType TOKEN_INACTIVE = ProblemType.define(
            "token-inactive",
            "Conflict",
            "A revoked or expired token cannot be rotated. Create a new token instead.",
            CONFLICT);

    private ApiTokensProblems() {}
}
