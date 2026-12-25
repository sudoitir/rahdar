package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;

/** A call that got no answer, and why. Its message never holds a secret, a header or a body, so it may be shown. */
@PluginApi
public class OutboundException extends RuntimeException {

    /** What went wrong, for code that decides on it. */
    @PluginApi
    public enum Reason {
        /** The installation's endpoint policy does not allow the address. */
        REFUSED_ADDRESS,
        /** The host does not resolve, or nothing answered there. */
        UNREACHABLE,
        /** The certificate or the TLS handshake failed. */
        TLS,
        /** The whole answer was not there in time. */
        TIMEOUT,
        /** The answer is longer than the client accepts. */
        TOO_LARGE,
        /** The service or its token endpoint refused the sign-in. */
        CREDENTIALS_REJECTED,
        /** It answered, and not with success. */
        STATUS,
        /** The calling thread was interrupted. */
        INTERRUPTED,
        /** The client was closed, as when its plugin is turned off. */
        CLOSED
    }

    private final Reason reason;

    public OutboundException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
