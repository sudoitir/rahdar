package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * An HTTP client for one service. Every connection goes to an address the installation's endpoint policy has just allowed;
 * the credentials go only to the service itself; an answer is limited in time and size. A redirect is not followed but
 * returned, and nothing is sent twice, except after a 401 when a new token could be had.
 */
@PluginApi
public interface OutboundHttp extends AutoCloseable {

    /**
     * Sends a request and waits for the whole answer. Any status is an answer.
     *
     * @throws OutboundException when there is no answer
     */
    Response send(Request request);

    /** Ends the calls that run and refuses new ones. */
    @Override
    void close();

    /**
     * @param target the path below the base URL and the query, starting with a slash and already encoded
     * @param body null for none
     * @param timeout shorter or longer than the client's own, or null for that
     */
    @PluginApi
    record Request(String method, String target, Map<String, String> headers, byte[] body, Duration timeout) {

        public Request {
            Objects.requireNonNull(method, "method");
            Objects.requireNonNull(target, "target");
            headers = headers == null ? Map.of() : Map.copyOf(headers);
        }

        public static Request get(String target) {
            return new Request("GET", target, Map.of(), null, null);
        }

        public static Request of(String method, String target) {
            return new Request(method, target, Map.of(), null, null);
        }

        public Request withHeader(String name, String value) {
            Map<String, String> more = new TreeMap<>(headers);
            more.put(name, value);
            return new Request(method, target, more, body, timeout);
        }

        public Request withBody(String contentType, byte[] value) {
            return new Request(method, target, headers, value, timeout).withHeader("Content-Type", contentType);
        }

        public Request withJson(String json) {
            return withBody("application/json", json.getBytes(StandardCharsets.UTF_8));
        }

        public Request withTimeout(Duration value) {
            return new Request(method, target, headers, body, value);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Request that
                    && method.equals(that.method)
                    && target.equals(that.target)
                    && headers.equals(that.headers)
                    && Arrays.equals(body, that.body)
                    && Objects.equals(timeout, that.timeout);
        }

        @Override
        public int hashCode() {
            return Objects.hash(method, target, headers, Arrays.hashCode(body), timeout);
        }

        /** Without the query, the headers and the body, which may hold a secret. */
        @Override
        public String toString() {
            int query = target.indexOf('?');
            return method + " " + (query < 0 ? target : target.substring(0, query));
        }
    }

    /** @param headers by name, whatever its case */
    @PluginApi
    record Response(int status, Map<String, List<String>> headers, byte[] body) {

        public boolean successful() {
            return status >= 200 && status < 300;
        }

        /**
         * This answer, when it is a successful one.
         *
         * @throws OutboundException with the reason {@code CREDENTIALS_REJECTED} after a 401, else {@code STATUS}
         */
        public Response requireSuccessful() {
            if (status == 401) {
                throw new OutboundException(Reason.CREDENTIALS_REJECTED, "It refused the sign-in (HTTP 401).", null);
            }
            if (!successful()) {
                throw new OutboundException(Reason.STATUS, "It answered with HTTP " + status + ".", null);
            }
            return this;
        }

        public Optional<String> header(String name) {
            List<String> values = headers.get(name);
            return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
        }

        /** The body as UTF-8. */
        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Response that
                    && status == that.status
                    && headers.equals(that.headers)
                    && Arrays.equals(body, that.body);
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, headers, Arrays.hashCode(body));
        }

        @Override
        public String toString() {
            return "Response[status=" + status + ", " + body.length + " bytes]";
        }
    }
}
