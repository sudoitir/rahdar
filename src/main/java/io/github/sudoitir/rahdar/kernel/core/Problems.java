package io.github.sudoitir.rahdar.kernel.core;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * RFC 9457 problem details with a stable {@code type} URI, so the frontend switches
 * on the class of failure rather than string-matching a message. Every module's
 * exception advice builds its problems here, so the type namespace has one owner. Detail and title are passed through
 * {@link SecretRedactor}, so no advice can echo a credential.
 */
public final class Problems {

    public static final String TYPE_BASE = "https://rahdar.dev/problems/";

    /** A problem of a type that answers with one status. */
    public static ProblemDetail of(ProblemType type, String detail) {
        if (type.statuses().size() != 1) {
            throw new IllegalArgumentException(type + " answers with several statuses; name one");
        }
        return of(type, type.statuses().getFirst(), detail);
    }

    /** A problem of a type, with the status this occurrence answers with (one the type declares). */
    public static ProblemDetail of(ProblemType type, HttpStatus status, String detail) {
        if (!type.statuses().contains(status)) {
            throw new IllegalArgumentException(type + " does not answer with " + status);
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, SecretRedactor.redact(detail));
        problem.setType(type.uri());
        problem.setTitle(SecretRedactor.redact(type.title()));
        return problem;
    }

    /** Seconds a client is told to wait before retrying a refused heavy request; a running request has no known end. */
    public static final int HEAVY_RETRY_AFTER_SECONDS = 5;

    /**
     * A heavy request refused because a limit is full. The wait is in the body as well as the
     * {@code Retry-After} header, because an event stream reports it as a frame inside a 200.
     */
    public static ProblemDetail heavyLimit(HeavyLimitException e) {
        ProblemDetail problem = of(CoreProblems.TOO_MANY_HEAVY_REQUESTS, e.getMessage());
        problem.setProperty("endpoint", e.endpoint());
        problem.setProperty("cap", e.cap());
        problem.setProperty("installation", e.installation());
        problem.setProperty("retryAfter", HEAVY_RETRY_AFTER_SECONDS);
        return problem;
    }

    /** A heavy read stopped at its time bound; the bound is named in the body, as in a bounded response. */
    public static ProblemDetail heavyTimeout(HeavyTimeoutException e) {
        ProblemDetail problem = of(CoreProblems.HEAVY_REQUEST_TIMED_OUT, e.getMessage());
        problem.setProperty("endpoint", e.endpoint());
        problem.setProperty("bound", HeavyRequests.Bound.TIME);
        problem.setProperty("seconds", e.limit().toSeconds());
        return problem;
    }

    private Problems() {}
}
