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
    private final boolean contentRefused;

    SendException(Reason reason, String message) {
        this(reason, message, false);
    }

    private SendException(Reason reason, String message, boolean contentRefused) {
        super(message);
        this.reason = reason;
        this.contentRefused = contentRefused;
    }

    /** @param message in Rahdar's own words */
    public static SendException refused(String message) {
        return new SendException(Reason.REFUSED, message);
    }

    /** The receiver cannot take what was sent, however often it is sent. */
    public static SendException contentRefused(String message) {
        return new SendException(Reason.REFUSED, message, true);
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

    /**
     * Whether the answer blames what was sent. Wrong credentials, a missing index, too many requests and a receiver that is
     * not well say nothing about it, although they are refusals too.
     */
    public boolean isContentRefused() {
        return contentRefused;
    }

    public Reason reason() {
        return reason;
    }
}
