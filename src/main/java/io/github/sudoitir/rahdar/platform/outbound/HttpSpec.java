package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.time.Duration;
import java.util.Objects;

/**
 * What an {@link OutboundHttp} is made for. Start with {@link #to} and change what differs.
 *
 * @param baseUrl the http or https address every request goes to, without an account, a query or a fragment
 * @param certificate the name of a certificate of the installation, for a private authority or a client certificate, or
 *     null for the usual authorities
 * @param timeout how long a call may take from its first step to the last byte of the answer
 * @param maxBytes the longest answer accepted
 * @param concurrency how many calls run at once; the others wait, within their own timeout
 */
@PluginApi
public record HttpSpec(
        String baseUrl, OutboundAuth auth, String certificate, Duration timeout, int maxBytes, int concurrency) {

    public HttpSpec {
        Objects.requireNonNull(baseUrl, "baseUrl");
        Objects.requireNonNull(auth, "auth");
        Objects.requireNonNull(timeout, "timeout");
        if (!timeout.isPositive() || maxBytes < 1 || concurrency < 1) {
            throw new IllegalArgumentException("timeout, maxBytes and concurrency must be more than zero.");
        }
    }

    /** No sign-in, 30 seconds, 8 MiB and four calls at once. */
    public static HttpSpec to(String baseUrl) {
        return new HttpSpec(baseUrl, new OutboundAuth.None(), null, Duration.ofSeconds(30), 8 * 1024 * 1024, 4);
    }

    public HttpSpec withAuth(OutboundAuth value) {
        return new HttpSpec(baseUrl, value, certificate, timeout, maxBytes, concurrency);
    }

    public HttpSpec withCertificate(String name) {
        return new HttpSpec(baseUrl, auth, name, timeout, maxBytes, concurrency);
    }

    public HttpSpec withTimeout(Duration value) {
        return new HttpSpec(baseUrl, auth, certificate, value, maxBytes, concurrency);
    }

    public HttpSpec withMaxBytes(int value) {
        return new HttpSpec(baseUrl, auth, certificate, timeout, value, concurrency);
    }

    public HttpSpec withConcurrency(int value) {
        return new HttpSpec(baseUrl, auth, certificate, timeout, maxBytes, value);
    }
}
