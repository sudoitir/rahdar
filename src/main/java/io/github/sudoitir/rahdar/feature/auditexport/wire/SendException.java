package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.security.cert.CertificateException;
import javax.net.ssl.SSLPeerUnverifiedException;

/**
 * A batch that was not delivered. The message is one of a few fixed ones: it holds no secret, no record and nothing the
 * receiver answered. The cause is left out for the same reason.
 */
public final class SendException extends Exception {

    public enum Reason {
        /** The address the name stands for is one Rahdar does not connect to. */
        ADDRESS,
        /** The certificate is not trusted, or is for another host. */
        CERTIFICATE,
        /** No connection, or it broke. */
        CONNECTION,
        /** The receiver answered, and did not accept the batch. */
        REFUSED,
        /** Not finished in time. */
        TIMEOUT
    }

    private final Reason reason;

    SendException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    /** @param message in Rahdar's own words */
    public static SendException refused(String message) {
        return new SendException(Reason.REFUSED, message);
    }

    public static SendException timeout() {
        return new SendException(Reason.TIMEOUT, "The receiver did not answer in time.");
    }

    static SendException of(IOException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof AddressRefusedException) {
                return new SendException(Reason.ADDRESS, AddressRefusedException.MESSAGE);
            }
            if (t instanceof CertificateException || t instanceof SSLPeerUnverifiedException) {
                return new SendException(
                        Reason.CERTIFICATE, "The receiver's certificate is not trusted, or is for another host.");
            }
            if (t instanceof SocketTimeoutException) {
                return timeout();
            }
        }
        return new SendException(Reason.CONNECTION, "The receiver could not be reached, or the connection broke.");
    }

    public Reason reason() {
        return reason;
    }
}
