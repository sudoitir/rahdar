package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;

/**
 * A change that was sent and that the broker did not confirm: it timed out, or the connection was lost, after it may
 * have left. It may or may not have happened, so it is neither a success nor a failure, and nothing repeats it by
 * itself. {@link BrokerFailures#change} alone decides what is one.
 */
public final class ChangeInDoubtException extends BrokerConnectionException {

    static final String ADVICE =
            "The broker did not confirm this change, so it may have happened. Check before trying again.";

    ChangeInDoubtException(BrokerConnectionException failure) {
        super(ADVICE + " Cause: " + SecretRedactor.redact(failure.getMessage()), failure);
    }

    /** The same doubt, said with what the caller knows of the change. */
    public ChangeInDoubtException(String message, ChangeInDoubtException doubt) {
        super(message, doubt);
    }
}
