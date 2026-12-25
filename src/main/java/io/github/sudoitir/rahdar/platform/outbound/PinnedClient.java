package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.kernel.core.Branding;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import io.github.sudoitir.rahdar.platform.outbound.OutboundHttp.Response;
import java.io.IOException;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;
import org.apache.hc.client5.http.ClientProtocolException;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.client5.http.ssl.HttpsSupport;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.reactor.ssl.SSLBufferMode;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.ssl.SslBundle;

/**
 * One exchange at a time with a server, over connections to addresses the endpoint policy allowed when they were dialled.
 * The client asks {@link EndpointPolicy} for the addresses instead of resolving the name itself, so there is no moment
 * between the check and the connection in which a name could point elsewhere.
 */
final class PinnedClient implements AutoCloseable {

    private static final Duration LONGEST_CONNECT = Duration.ofSeconds(10);

    /** A name that now points elsewhere is followed after this long, also by a client that is never idle. */
    private static final TimeValue CONNECTION_LIFE = TimeValue.ofMinutes(5);

    private final CloseableHttpClient http;

    /**
     * @param field what a refused address is called in the message
     * @param bundle null for the usual authorities
     */
    PinnedClient(EndpointPolicy policy, String field, SslBundle bundle, int connections) {
        PoolingHttpClientConnectionManagerBuilder manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(new Allowed(policy, field))
                .setMaxConnTotal(connections)
                .setMaxConnPerRoute(connections)
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.of(LONGEST_CONNECT))
                        .setValidateAfterInactivity(TimeValue.ofSeconds(1))
                        .setTimeToLive(CONNECTION_LIFE)
                        .build());
        if (bundle != null) {
            manager.setTlsSocketStrategy(new DefaultClientTlsStrategy(
                    bundle.createSslContext(),
                    bundle.getOptions().getEnabledProtocols(),
                    bundle.getOptions().getCiphers(),
                    SSLBufferMode.STATIC,
                    HttpsSupport.getDefaultHostnameVerifier()));
        }
        // No automatic retry: whether a call may be made twice is for the caller to say. No compression: a small answer
        // could unpack into a huge one.
        this.http = HttpClients.custom()
                .setConnectionManager(manager.build())
                .setUserAgent(Branding.PRODUCT_NAME)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableAuthCaching()
                .disableContentCompression()
                // Else a connection made with a client certificate belongs to a user, and is never used again.
                .disableConnectionState()
                .build();
    }

    /** Hands the client the addresses the policy allowed, and only those. */
    private record Allowed(EndpointPolicy policy, String field) implements DnsResolver {

        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            try {
                return policy.addressesToDial(field, host).toArray(InetAddress[]::new);
            } catch (EndpointRefusedException e) {
                throw new RefusedAddress(e);
            }
        }

        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    }

    /** The resolver may only throw this kind. */
    private static final class RefusedAddress extends UnknownHostException {

        RefusedAddress(EndpointRefusedException refusal) {
            super(refusal.getMessage());
            initCause(refusal);
        }
    }

    /**
     * The whole exchange on a thread of its own, as neither a name server nor a server that sends one byte at a time can be
     * limited from within.
     */
    Response exchange(
            String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout, int maxBytes) {
        String where = uri.getScheme() + "://" + uri.getRawAuthority();
        HttpUriRequestBase request = new HttpUriRequestBase(method, uri);
        headers.forEach(request::setHeader);
        if (body != null) {
            String type = headers.entrySet().stream()
                    .filter(h -> "Content-Type".equalsIgnoreCase(h.getKey()))
                    .map(Map.Entry::getValue)
                    .findFirst()
                    .orElse(null);
            request.setEntity(new ByteArrayEntity(body, type == null ? null : ContentType.parseLenient(type)));
        }
        request.setConfig(RequestConfig.custom()
                .setConnectionRequestTimeout(Timeout.of(timeout))
                .setResponseTimeout(Timeout.of(timeout))
                // Else a call without TLS offers to change to it, which some proxies refuse.
                .setProtocolUpgradeEnabled(false)
                .setAuthenticationEnabled(false)
                .build());
        CompletableFuture<Response> answer = new CompletableFuture<>();
        Thread.ofVirtual().name("outbound").start(() -> {
            try {
                answer.complete(http.execute(request, response -> {
                    try {
                        return read(response, maxBytes, where);
                    } catch (OutboundException tooLarge) {
                        // Told first and then cut off: the client would read an answer to its end to close it.
                        answer.completeExceptionally(tooLarge);
                        request.cancel();
                        throw tooLarge;
                    }
                }));
            } catch (Exception | LinkageError e) {
                answer.completeExceptionally(e);
            }
        });
        try {
            return answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            request.cancel();
            throw new OutboundException(
                    Reason.TIMEOUT, where + " did not answer within " + timeout.toMillis() + " ms.", e);
        } catch (InterruptedException e) {
            request.cancel();
            Thread.currentThread().interrupt();
            throw new OutboundException(Reason.INTERRUPTED, "The call to " + where + " was interrupted.", e);
        } catch (ExecutionException e) {
            throw failed(where, e.getCause());
        }
    }

    private static Response read(ClassicHttpResponse response, int maxBytes, String where) throws IOException {
        Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Header header : response.getHeaders()) {
            headers.computeIfAbsent(header.getName(), _ -> new ArrayList<>()).add(header.getValue());
        }
        headers.replaceAll((_, values) -> List.copyOf(values));
        byte[] body = new byte[0];
        HttpEntity entity = response.getEntity();
        if (entity != null) {
            if (entity.getContentLength() > maxBytes) {
                throw tooLarge(maxBytes, where);
            }
            body = entity.getContent().readNBytes(maxBytes);
            if (body.length == maxBytes && entity.getContent().read() >= 0) {
                throw tooLarge(maxBytes, where);
            }
        }
        return new Response(response.getCode(), Collections.unmodifiableMap(headers), body);
    }

    private static OutboundException tooLarge(int maxBytes, String where) {
        return new OutboundException(
                Reason.TOO_LARGE, where + " answered with more than " + maxBytes + " bytes.", null);
    }

    private static OutboundException failed(String where, Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof OutboundException known) {
                return known;
            }
            if (t instanceof EndpointRefusedException refusal) {
                return refused(refusal);
            }
            if (t instanceof SSLException) {
                return new OutboundException(
                        Reason.TLS, "The TLS connection to " + where + " failed: " + t.getMessage(), cause);
            }
        }
        return switch (cause) {
            case UnknownHostException _ ->
                new OutboundException(Reason.UNREACHABLE, "The host of " + where + " does not resolve.", cause);
            case SocketTimeoutException _ ->
                new OutboundException(Reason.TIMEOUT, where + " did not answer in time.", cause);
            case ClientProtocolException _ ->
                new OutboundException(Reason.UNREACHABLE, where + " did not answer in HTTP that can be read.", cause);
            default -> new OutboundException(Reason.UNREACHABLE, "Could not reach " + where + ".", cause);
        };
    }

    private static OutboundException refused(EndpointRefusedException refusal) {
        return new OutboundException(Reason.REFUSED_ADDRESS, refusal.getMessage(), refusal);
    }

    @Override
    public void close() {
        http.close(CloseMode.IMMEDIATE);
    }
}
