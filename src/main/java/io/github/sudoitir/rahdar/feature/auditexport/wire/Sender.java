package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.util.List;

/**
 * Sends entries to one destination, for the length of one run. A batch that {@link #send} throws for counts as not
 * delivered and is sent again as a whole, so a receiver can get an entry twice. No secret is in a message, a cause or a
 * {@code toString}.
 */
public interface Sender extends AutoCloseable {

    void send(List<WireEvent> batch) throws SendException;

    /** Closes the connection at once, whatever another thread is doing with it. */
    void abort();

    /** Ends the connection properly. */
    @Override
    void close();
}
