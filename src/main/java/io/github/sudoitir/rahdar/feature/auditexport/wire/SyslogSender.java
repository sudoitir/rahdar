package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import javax.net.ssl.SSLSocket;

/**
 * Sends each entry as one RFC 5424 message over TLS, framed by its length in bytes (RFC 5425):
 *
 * <pre>
 * &lt;PRI&gt;1 TIMESTAMP HOSTNAME rahdar - KIND [SD-ID seq="…" hash="…" prev="…"] BOM JSON
 * </pre>
 *
 * <p>A time has at most six decimals there. The severity is notice, and warning for a GAP. Syslog has no acknowledgement, so delivered means written to the
 * connection. That is why a connection is used for one run only and ended properly: on one that was kept, the first
 * messages after the receiver went away would be lost without an error.
 */
public final class SyslogSender implements Sender {

    public static final int DEFAULT_FACILITY = 13;
    public static final String DEFAULT_STRUCTURED_DATA_ID = "audit@32473";

    private static final int NOTICE = 5;
    private static final int WARNING = 4;
    private static final int MAX_HOSTNAME = 255;
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    /** How long the end of a connection waits for the receiver to have read everything. */
    private static final Duration ENDING = Duration.ofSeconds(2);

    private final String host;
    private final int port;
    private final int facility;
    private final String structuredDataId;
    private final String hostname;
    private final GuardedConnections connections;
    private final Duration timeout;
    private SSLSocket socket;

    /** @param hostname what this installation calls itself; null or blank is sent as {@code -} */
    SyslogSender(
            String host,
            int port,
            int facility,
            String structuredDataId,
            String hostname,
            GuardedConnections connections,
            Duration timeout) {
        this.host = host;
        this.port = port;
        this.facility = facility;
        this.structuredDataId = structuredDataId;
        this.hostname = headerField(hostname);
        this.connections = connections;
        this.timeout = timeout;
    }

    @Override
    public void send(List<WireEvent> batch) throws SendException {
        try {
            if (socket == null) {
                socket = connections.open(host, port, timeout);
            }
            OutputStream out = socket.getOutputStream();
            for (WireEvent event : batch) {
                byte[] message = message(event);
                out.write((message.length + " ").getBytes(StandardCharsets.US_ASCII));
                out.write(message);
            }
            out.flush();
        } catch (IOException e) {
            connections.abort();
            throw SendException.of(e);
        }
    }

    private byte[] message(WireEvent event) throws IOException {
        int severity = event.kind() == WireEvent.Kind.GAP ? WARNING : NOTICE;
        String header = "<" + (facility * 8 + severity) + ">1 "
                + DateTimeFormatter.ISO_INSTANT.format(event.ts().truncatedTo(ChronoUnit.MICROS)) + " "
                + hostname + " rahdar - " + event.kind() + " "
                + "[" + structuredDataId + " seq=\"" + event.seq() + "\" hash=\"" + escaped(event.hash()) + "\" prev=\""
                + escaped(event.prevHash()) + "\"] ";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(header.getBytes(StandardCharsets.UTF_8));
        out.write(BOM);
        out.write(event.body().getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    /** RFC 5424, 6.3.3. */
    private static String escaped(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("]", "\\]");
    }

    /** Printable ASCII without a space. */
    private static String headerField(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        String clean = value.replaceAll("[^\\x21-\\x7E]", "_");
        return clean.length() > MAX_HOSTNAME ? clean.substring(0, MAX_HOSTNAME) : clean;
    }

    @Override
    public void abort() {
        connections.abort();
    }

    /**
     * Says that nothing follows, and waits a moment until the receiver ends its side. Closing with something unread, such as
     * a TLS session ticket, would reset the connection and could throw away what the receiver has not read yet.
     */
    @Override
    public void close() {
        if (socket == null) {
            return;
        }
        try (SSLSocket ending = socket) {
            ending.setSoTimeout((int) ENDING.toMillis());
            ending.shutdownOutput();
            InputStream in = ending.getInputStream();
            long until = System.nanoTime() + ENDING.toNanos();
            while (in.read() >= 0 && System.nanoTime() < until) {
                // A receiver has nothing to say.
            }
        } catch (IOException _) {
            // The receiver is gone or does not end its side. There is nothing more to be known.
        }
    }

    @Override
    public String toString() {
        return "SyslogSender[" + host + ":" + port + "]";
    }
}
