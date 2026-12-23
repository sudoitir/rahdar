package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpRetryException;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;

/**
 * The HTTPS request that three kinds of destination share. A redirect is refused and not followed: it would take the records
 * and the credentials to an address nobody approved.
 *
 * <p>It uses {@link HttpsURLConnection}, because the newer client connects by itself and never shows which address it took.
 */
final class HttpPost {

    /** The most of an answer that is read. The answer to 200 entries is far below it. */
    static final int MAX_ANSWER = 1024 * 1024;

    private final URI address;
    private final GuardedConnections connections;
    private final Duration timeout;

    HttpPost(URI address, GuardedConnections connections, Duration timeout) {
        this.address = address;
        this.connections = connections;
        this.timeout = timeout;
    }

    /**
     * Posts the body and returns the answer.
     *
     * @throws SendException also when the answer is not 2xx
     */
    String post(String contentType, Map<String, String> headers, String body) throws SendException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) address.toURL().openConnection(Proxy.NO_PROXY);
            connection.setSSLSocketFactory(connections.factory());
            connection.setConnectTimeout((int) timeout.toMillis());
            connection.setReadTimeout((int) timeout.toMillis());
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            // A body of known length is never sent a second time by the client itself.
            connection.setFixedLengthStreamingMode(bytes.length);
            connection.setRequestProperty("Content-Type", contentType);
            connection.setRequestProperty("Accept", "application/json");
            headers.forEach(connection::setRequestProperty);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(bytes);
            }
            requireAccepted(status(connection));
            return answer(connection);
        } catch (IOException e) {
            throw SendException.of(e);
        } catch (IllegalArgumentException _) {
            // Its message quotes the header, which is a credential.
            throw SendException.refused("The credentials cannot be sent in a header.");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    void abort() {
        connections.abort();
    }

    String host() {
        return address.getHost();
    }

    private static int status(HttpsURLConnection connection) throws IOException {
        try {
            return connection.getResponseCode();
        } catch (HttpRetryException e) {
            // How it says 401 to a body it cannot repeat.
            return e.responseCode();
        }
    }

    private static void requireAccepted(int status) throws SendException {
        if (status / 100 == 3) {
            throw SendException.refused("The receiver answered " + status + ", a redirect, which is not followed.");
        }
        if (status / 100 != 2) {
            throw SendException.refused("The receiver answered " + (status > 0 ? status : "with no status") + ".");
        }
    }

    private static String answer(HttpsURLConnection connection) throws IOException, SendException {
        try (InputStream in = connection.getInputStream()) {
            byte[] read = in.readNBytes(MAX_ANSWER + 1);
            if (read.length > MAX_ANSWER) {
                throw SendException.refused("The receiver's answer is longer than 1 MiB.");
            }
            return new String(read, StandardCharsets.UTF_8);
        }
    }
}
