package io.github.sudoitir.rahdar.platform.pluginclusters;

import java.time.Duration;

/** The connection was checked too often lately, or the service refused the sign-in too often. */
public class TooManyChecksException extends RuntimeException {

    private final Duration retryAfter;

    public TooManyChecksException(Duration retryAfter) {
        super("There were too many checks, or too many refused sign-ins. Wait " + retryAfter.toMinutes()
                + " minutes and try again.");
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
