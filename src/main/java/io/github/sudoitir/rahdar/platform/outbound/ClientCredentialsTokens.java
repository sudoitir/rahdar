package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.platform.outbound.OutboundAuth.ClientCredentials;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import io.github.sudoitir.rahdar.platform.outbound.OutboundHttp.Response;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The access token of one client, fetched when it is needed. Those who ask while it is fetched wait for it. It is given out
 * for 70 % of its life, so none ends on the way to the service.
 */
final class ClientCredentialsTokens {

    private static final double REUSED_FOR = 0.7;

    /** RFC 6749 only recommends that the endpoint says how long a token lives. */
    private static final Duration UNSTATED_LIFE = Duration.ofMinutes(5);

    private static final Duration LONGEST_LIFE = Duration.ofDays(1);
    private static final Duration REJECTED_FOR = Duration.ofSeconds(5);
    private static final int MAX_BYTES = 64 * 1024;

    private final ClientCredentials account;
    private final URI endpoint;
    private final BundledClient http;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final ReentrantLock fetching = new ReentrantLock();
    private volatile Held held;
    /** Read and written by the one that fetches. */
    private Failure failure;

    private record Held(String token, Instant reuseUntil) {}

    private record Failure(OutboundException cause, long nanoTime) {

        /** Told to those who waited for it, and for a while after a rejection: asking on could lock the account. */
        boolean answers(long askedAt) {
            long age = System.nanoTime() - nanoTime;
            return nanoTime - askedAt > 0
                    || (cause.reason() == Reason.CREDENTIALS_REJECTED && age < REJECTED_FOR.toNanos());
        }
    }

    ClientCredentialsTokens(ClientCredentials account, BundledClient http, ObjectMapper mapper, Clock clock) {
        this.account = account;
        this.endpoint = Addresses.http("tokenUrl", account.tokenUrl());
        this.http = http;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** @param refused a token the service did not accept, which is not given out again; null for none */
    String token(String refused, Duration timeout) {
        Held now = usable(refused);
        if (now != null) {
            return now.token();
        }
        long started = System.nanoTime();
        try {
            if (!fetching.tryLock(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new OutboundException(Reason.TIMEOUT, where() + " did not answer in time.", null);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OutboundException(Reason.INTERRUPTED, "The call to " + where() + " was interrupted.", e);
        }
        try {
            now = usable(refused);
            if (now == null) {
                if (failure != null && failure.answers(started)) {
                    throw new OutboundException(
                            failure.cause().reason(), failure.cause().getMessage(), failure.cause());
                }
                now = fetchOrRemember(timeout.minusNanos(System.nanoTime() - started));
            }
            return now.token();
        } finally {
            fetching.unlock();
        }
    }

    private Held fetchOrRemember(Duration timeout) {
        try {
            failure = null;
            held = fetch(timeout);
            return held;
        } catch (OutboundException e) {
            if (e.reason() != Reason.INTERRUPTED) { // that one is its caller's own
                failure = new Failure(e, System.nanoTime());
            }
            throw e;
        }
    }

    private Held usable(String refused) {
        Held now = held;
        return now != null
                        && clock.instant().isBefore(now.reuseUntil())
                        && !now.token().equals(refused)
                ? now
                : null;
    }

    private Held fetch(Duration timeout) {
        String form = "grant_type=client_credentials"
                + (account.scope() == null || account.scope().isBlank() ? "" : "&scope=" + encoded(account.scope()));
        String basic = encoded(account.clientId()) + ":" + encoded(account.clientSecret());
        Map<String, String> headers = Map.of(
                "Accept", "application/json",
                "Content-Type", "application/x-www-form-urlencoded",
                "Authorization", ServiceClient.basic(basic));
        Instant asked = clock.instant();
        byte[] sent = form.getBytes(StandardCharsets.UTF_8);
        Duration left = ServiceClient.positive(timeout, where());
        Response answer = http.call(client -> client.exchange("POST", endpoint, headers, sent, left, MAX_BYTES));
        JsonNode body = read(answer.body());
        if (answer.status() != 200) {
            throw refused(answer.status(), body);
        }
        String token = body.path("access_token").asString("");
        if (token.isEmpty() || !ServiceClient.isHeaderValue(token)) {
            throw new OutboundException(
                    Reason.CREDENTIALS_REJECTED, where() + " answered without a usable access token.", null);
        }
        long seconds = body.path("expires_in").asLong(0);
        Duration life = seconds > 0 ? Duration.ofSeconds(Math.min(seconds, LONGEST_LIFE.toSeconds())) : UNSTATED_LIFE;
        return new Held(token, asked.plusMillis(Math.round(life.toMillis() * REUSED_FOR)));
    }

    /** Only the error code of RFC 6749 is repeated: an endpoint may put anything in its description. */
    private OutboundException refused(int status, JsonNode body) {
        String code = body.path("error").asString("");
        boolean account = status == 400 || status == 401 || status == 403;
        return new OutboundException(
                account ? Reason.CREDENTIALS_REJECTED : Reason.UNREACHABLE,
                where() + " answered " + status + (code.matches("[a-z_]{1,40}") ? " with " + code : "") + ".",
                null);
    }

    private JsonNode read(byte[] body) {
        try {
            JsonNode answer = mapper.readTree(body);
            return answer == null ? mapper.createObjectNode() : answer;
        } catch (JacksonException _) {
            return mapper.createObjectNode();
        }
    }

    private String where() {
        return "The token endpoint " + endpoint.getScheme() + "://" + endpoint.getRawAuthority();
    }

    private static String encoded(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
