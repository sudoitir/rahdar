package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** The {@link OutboundHttp} of one {@link HttpSpec}. */
final class ServiceClient implements OutboundHttp {

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,200}");

    /** They say how the message is framed or where it goes, which is not the caller's to say. */
    private static final Set<String> RESERVED =
            Set.of("host", "content-length", "transfer-encoding", "connection", "upgrade", "te", "trailer", "expect");

    private static final Set<String> NOT_SENT = Set.of("CONNECT", "TRACE");

    private final HttpSpec spec;
    private final String origin;
    private final String basePath;
    private final BundledClient http;
    private final ClientCredentialsTokens tokens;
    private final BundledClient tokenHttp;
    private final Semaphore running;

    /** @param tokens null unless the spec signs in with client credentials; {@code tokenHttp} is what it calls with */
    ServiceClient(HttpSpec spec, BundledClient http, ClientCredentialsTokens tokens, BundledClient tokenHttp) {
        URI base = Addresses.base("baseUrl", spec.baseUrl());
        this.spec = spec;
        this.origin = base.getScheme() + "://" + base.getRawAuthority();
        String path = base.getRawPath();
        this.basePath = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        this.http = http;
        this.tokens = tokens;
        this.tokenHttp = tokenHttp;
        this.running = new Semaphore(spec.concurrency(), true);
        authorization("").forEach(ServiceClient::requireHeader);
    }

    @Override
    public Response send(Request request) {
        String method = request.method().toUpperCase(Locale.ROOT);
        if (!TOKEN.matcher(method).matches() || NOT_SENT.contains(method)) {
            throw new IllegalArgumentException("The method cannot be sent.");
        }
        URI uri = uri(request.target());
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        request.headers().forEach((name, value) -> {
            requireHeader(name, value);
            if (RESERVED.contains(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("The header " + name + " is set by the client.");
            }
            headers.put(name, value);
        });
        Duration timeout = request.timeout() == null ? spec.timeout() : request.timeout();
        long deadline = System.nanoTime() + timeout.toNanos();
        enter(deadline);
        try {
            String token = tokens == null ? null : tokens.token(null, left(deadline));
            Response answer = exchange(method, uri, headers, token, request.body(), deadline);
            if (answer.status() != 401 || tokens == null) {
                return answer;
            }
            // The service no longer takes a token that has not ended. It has done nothing, so asking again is safe.
            String another = tokens.token(token, left(deadline));
            return exchange(method, uri, headers, another, request.body(), deadline);
        } catch (OutboundException e) {
            // What a closed client does to a call under way looks like a server that went away.
            if (http.isClosed() && e.reason() != Reason.CLOSED) {
                throw new OutboundException(Reason.CLOSED, "This client was closed.", e);
            }
            throw e;
        } finally {
            running.release();
        }
    }

    private Response exchange(
            String method, URI uri, Map<String, String> headers, String token, byte[] body, long deadline) {
        Map<String, String> all = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        all.putAll(headers);
        // Last, so that no header of a request takes the credentials' place.
        all.putAll(authorization(token));
        return http.call(client -> client.exchange(method, uri, all, body, left(deadline), spec.maxBytes()));
    }

    private Map<String, String> authorization(String token) {
        return switch (spec.auth()) {
            case OutboundAuth.None _ -> Map.of();
            case OutboundAuth.Basic basic -> Map.of("Authorization", basic(basic.username() + ":" + basic.password()));
            case OutboundAuth.Bearer bearer -> Map.of("Authorization", "Bearer " + bearer.token());
            case OutboundAuth.ApiKey key -> Map.of(key.header(), key.value());
            case OutboundAuth.ClientCredentials _ -> Map.of("Authorization", "Bearer " + token);
        };
    }

    /** Below the base URL's own origin whatever the target says, as that is written in front of a path. */
    private URI uri(String target) {
        // Two slashes are a host to some servers.
        if (!target.startsWith("/") || target.startsWith("//") || target.indexOf('#') >= 0) {
            throw new IllegalArgumentException("A target starts with one slash and has no fragment.");
        }
        try {
            return URI.create(origin + basePath + target);
        } catch (IllegalArgumentException _) {
            // Not repeated: a query may hold a secret.
            throw new IllegalArgumentException("The target is not a path and query that can be sent.");
        }
    }

    private void enter(long deadline) {
        try {
            if (!running.tryAcquire(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                throw new OutboundException(
                        Reason.TIMEOUT, "Too many calls to " + origin + " ran for this one to start in time.", null);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OutboundException(Reason.INTERRUPTED, "The call to " + origin + " was interrupted.", e);
        }
    }

    private Duration left(long deadline) {
        return positive(Duration.ofNanos(deadline - System.nanoTime()), origin);
    }

    static Duration positive(Duration left, String where) {
        if (left.toMillis() < 1) {
            throw new OutboundException(Reason.TIMEOUT, where + " did not answer in time.", null);
        }
        return left;
    }

    static String basic(String account) {
        return "Basic " + Base64.getEncoder().encodeToString(account.getBytes(StandardCharsets.UTF_8));
    }

    /** No message repeats the value, which may be a secret. */
    private static void requireHeader(String name, String value) {
        if (!TOKEN.matcher(name).matches()) {
            throw new IllegalArgumentException("A header's name has a character it cannot have.");
        }
        if (!isHeaderValue(value)) {
            throw new IllegalArgumentException("The value of the header " + name + " has a character it cannot have.");
        }
    }

    /** Nothing that would end the header and begin another. */
    static boolean isHeaderValue(String value) {
        return value.chars().allMatch(c -> c == '\t' || (c >= 0x20 && c < 0x7f) || (c >= 0x80 && c <= 0xff));
    }

    @Override
    public void close() {
        http.close();
        if (tokenHttp != null) {
            tokenHttp.close();
        }
    }
}
