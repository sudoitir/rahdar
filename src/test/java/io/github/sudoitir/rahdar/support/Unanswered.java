package io.github.sudoitir.rahdar.support;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;

/** A change that timed out: once it may have reached the broker, and before it left. */
public final class Unanswered {

    public static final String WORDS = "Nothing answered in time";
    public static final String ADVICE = "may have happened. Check before trying again.";

    private Unanswered() {}

    /** The driver's own failure. */
    public static BrokerException timeout(Dispatch dispatch) {
        return new BrokerException(Status.UNAVAILABLE, ErrorInfo.of(ErrorReasons.UNREACHABLE), dispatch, null, WORDS);
    }

    /** What a service sees of a change that was sent and not confirmed. */
    public static RuntimeException change() {
        return seen(Dispatch.IN_DOUBT);
    }

    /** What a service sees of a change that never left. */
    public static RuntimeException notSent() {
        return seen(Dispatch.NOT_SENT);
    }

    private static RuntimeException seen(Dispatch dispatch) {
        try {
            return BrokerFailures.change(() -> {
                throw timeout(dispatch);
            });
        } catch (RuntimeException e) {
            return e;
        }
    }
}
