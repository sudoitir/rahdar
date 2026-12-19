package io.github.sudoitir.rahdar.feature.diagnostics;

import static org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the console error report endpoint (ADR-0271). */
public final class DiagnosticsProblems {

    public static final ProblemType CONSOLE_ERROR_RATE_LIMITED = ProblemType.define(
            "console-error-rate-limited",
            "Too many console error reports",
            "The session or the replica sent more console error reports than the limit allows in this minute, so the report was not logged. The Retry-After header gives the seconds until the next window; the console does not retry.",
            TOO_MANY_REQUESTS);

    public static final ProblemType CONSOLE_ERROR_TOO_LARGE = ProblemType.define(
            "console-error-too-large",
            "Console error report too large",
            "The report body is over 32768 bytes, so it was not read or logged. The console cuts its fields well below this, so only another client can send one.",
            PAYLOAD_TOO_LARGE);

    private DiagnosticsProblems() {}
}
