package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Posts a batch as a JSON array of entries. A 2xx answer means it was delivered.
 *
 * <p>{@code X-Audit-Delivery} is {@code <first seq>-<last seq>}. {@code X-Audit-Signature} is {@code t=<unix
 * seconds>,v1=<hex>}, where {@code v1} is the HMAC-SHA256 of {@code t + "." + body} with the destination's signing key.
 * A receiver computes it over the body as it arrived, compares in constant time, and refuses a {@code t} that is too old.
 */
public final class WebhookSender implements Sender {

    static final String SIGNATURE_HEADER = "X-Audit-Signature";
    static final String DELIVERY_HEADER = "X-Audit-Delivery";
    private static final String HMAC = "HmacSHA256";

    private final String signingKey;
    private final HttpPost http;
    private final Clock clock;

    WebhookSender(URI url, String signingKey, GuardedConnections connections, Duration timeout, Clock clock) {
        this.signingKey = signingKey;
        this.http = new HttpPost(url, connections, timeout);
        this.clock = clock;
    }

    @Override
    public void send(List<WireEvent> batch) throws SendException {
        String body = batch.stream().map(WireEvent::json).collect(Collectors.joining(",", "[", "]"));
        long at = clock.instant().getEpochSecond();
        http.post(
                "application/json",
                Map.of(
                        SIGNATURE_HEADER, "t=" + at + ",v1=" + hmac(at + "." + body),
                        DELIVERY_HEADER,
                                batch.getFirst().seq() + "-" + batch.getLast().seq()),
                body,
                (status, _) -> HttpPost.isOnContent(status));
    }

    private String hmac(String text) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(signingKey.getBytes(StandardCharsets.UTF_8), HMAC));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is missing from this JVM", e);
        }
    }

    @Override
    public void abort() {
        http.abort();
    }

    @Override
    public void close() {
        // Each request ends its own connection.
    }

    @Override
    public String toString() {
        return "WebhookSender[" + http.host() + "]";
    }
}
