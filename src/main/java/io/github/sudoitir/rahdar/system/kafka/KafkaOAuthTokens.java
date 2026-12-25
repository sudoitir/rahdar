package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.Credentials;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.Secret;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Signs in to an OAuth 2.0 token endpoint with a client id and secret (RFC 6749, section 4.4) and gives the driver the
 * access token. The driver asks at every authentication, and Kafka's client asks again before a token ends, so a
 * connection outlives its tokens. The endpoint policy decides on the token endpoint before each call.
 */
@Component
class KafkaOAuthTokens {

    /** The share of a token's life in which it is given out again. */
    private static final double REUSED_FOR = 0.7;

    /** Kafka's 300 s before a token's end, and the up to 60 s more it may take to be early. */
    private static final Duration RENEWAL_BUFFER = Duration.ofSeconds(360);

    /** RFC 6749 only recommends that the endpoint says how long a token lives. */
    private static final Duration UNSTATED_LIFE = Duration.ofMinutes(5);

    private static final Duration LONGEST_LIFE = Duration.ofDays(1);

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_BYTES = 64 * 1024;

    private final EndpointPolicy endpointPolicy;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final Map<Client, CompletableFuture<Held>> held = new ConcurrentHashMap<>();

    KafkaOAuthTokens(EndpointPolicy endpointPolicy, ObjectMapper mapper, Clock clock) {
        this.endpointPolicy = endpointPolicy;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** Who signs in, and where, and what the brokers are sent beside the token. */
    record Client(String tokenUrl, String clientId, String clientSecret, String scope, Map<String, String> extensions) {

        Client {
            extensions = extensions == null ? Map.of() : Map.copyOf(extensions);
        }

        Client(String tokenUrl, String clientId, String clientSecret, String scope) {
            this(tokenUrl, clientId, clientSecret, scope, null);
        }

        @Override
        public String toString() {
            return "Client[tokenUrl=" + tokenUrl + ", clientId=" + clientId + ", clientSecret=" + SecretRedactor.MASK
                    + ", scope=" + scope + ", extensions=" + extensions + "]";
        }
    }

    private record Held(Credentials.BearerToken token, Instant reuseUntil) {}

    /** Refuses a token endpoint that could not be called. Never echoes what may hold a credential. */
    static void requireUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.strip());
        } catch (IllegalArgumentException _) {
            throw new IllegalArgumentException("credentials.oauth.tokenUrl is not a URL.");
        }
        boolean http = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
        if (!http || uri.getHost() == null) {
            throw new IllegalArgumentException("credentials.oauth.tokenUrl must be an http or https URL.");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException(
                    "credentials.oauth.tokenUrl must not contain an account. Use the client id and secret.");
        }
    }

    /**
     * The client's access token: the one it has while that is young enough, or a new one. Those who ask while one is
     * being fetched wait for it and share its outcome, so an endpoint that hangs holds each of them once.
     */
    Credentials.BearerToken token(Client client) {
        Instant now = clock.instant();
        held.values()
                .removeIf(old -> old.state() == Future.State.SUCCESS
                        && !now.isBefore(old.resultNow().reuseUntil()));
        CompletableFuture<Held> mine = new CompletableFuture<>();
        CompletableFuture<Held> asked = held.putIfAbsent(client, mine);
        if (asked != null) {
            return shared(client, asked).token();
        }
        try {
            Held got = signIn(client);
            mine.complete(got);
            return got.token();
        } catch (RuntimeException | Error e) {
            // A failure is told to those who wait for it and is not kept.
            held.remove(client, mine);
            mine.completeExceptionally(e);
            throw e;
        }
    }

    private static Held shared(Client client, CompletableFuture<Held> asked) {
        try {
            return asked.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof BrokerException refused) {
                throw refused;
            }
            throw unreachable(client, e.getCause());
        } catch (TimeoutException e) {
            throw unreachable(client, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unreachable(client, e);
        }
    }

    /**
     * How long a token is given out again. Kafka's client renews after 80 % of a token's life, or 300 s before its end
     * when that is earlier and the life allows it, and must then get another one.
     */
    private static Duration reused(Duration life) {
        Duration share = Duration.ofMillis(Math.round(life.toMillis() * REUSED_FOR));
        Duration beforeBuffer = life.minus(RENEWAL_BUFFER);
        return beforeBuffer.isPositive() && beforeBuffer.compareTo(share) < 0 ? beforeBuffer : share;
    }

    private Held signIn(Client client) {
        try {
            endpointPolicy.requireAtConnect("credentials.oauth.tokenUrl", client.tokenUrl());
        } catch (EndpointRefusedException e) {
            // The driver asks on its own threads and tries again only after a BrokerException.
            throw failed(
                    Status.UNAVAILABLE,
                    ErrorReasons.UNREACHABLE,
                    "The endpoint policy refuses the token endpoint " + client.tokenUrl() + ".",
                    e);
        }
        Instant asked = clock.instant();
        HttpResponse<byte[]> response = send(client);
        JsonNode answer = read(response.body());
        if (response.statusCode() != 200) {
            throw refused(client, response.statusCode(), answer);
        }
        String token = answer.path("access_token").asString("");
        if (token.isEmpty()) {
            throw failed(
                    Status.UNAUTHENTICATED,
                    ErrorReasons.CREDENTIALS_REJECTED,
                    "The token endpoint " + client.tokenUrl() + " answered without an access token.",
                    null);
        }
        long seconds = answer.path("expires_in").asLong(0);
        Duration life = seconds > 0 ? Duration.ofSeconds(Math.min(seconds, LONGEST_LIFE.toSeconds())) : UNSTATED_LIFE;
        return new Held(
                new Credentials.BearerToken(Secret.of(token), asked.plus(life), client.extensions()),
                asked.plus(reused(life)));
    }

    /** Waits for the whole answer, body included, no longer than {@link #TIMEOUT}. */
    private HttpResponse<byte[]> send(Client client) {
        CompletableFuture<HttpResponse<byte[]>> call = http.sendAsync(
                request(client),
                HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BYTES));
        try {
            return call.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw unreachable(client, e.getCause());
        } catch (TimeoutException e) {
            call.cancel(true);
            throw unreachable(client, e);
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            throw unreachable(client, e);
        }
    }

    private static BrokerException unreachable(Client client, Throwable cause) {
        return failed(
                Status.UNAVAILABLE,
                ErrorReasons.UNREACHABLE,
                "Could not reach the token endpoint " + client.tokenUrl() + ".",
                cause);
    }

    private static HttpRequest request(Client client) {
        StringBuilder form = new StringBuilder("grant_type=client_credentials");
        if (client.scope() != null) {
            form.append("&scope=").append(encoded(client.scope()));
        }
        String account = encoded(client.clientId()) + ":" + encoded(client.clientSecret());
        return HttpRequest.newBuilder(URI.create(client.tokenUrl()))
                .timeout(TIMEOUT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header(
                        "Authorization",
                        "Basic " + Base64.getEncoder().encodeToString(account.getBytes(StandardCharsets.UTF_8)))
                .POST(HttpRequest.BodyPublishers.ofString(form.toString()))
                .build();
    }

    /** Only the error code of RFC 6749 is repeated: an endpoint may put anything in its description. */
    private static BrokerException refused(Client client, int status, JsonNode answer) {
        String code = answer.path("error").asString("");
        String said = code.matches("[a-z_]{1,40}") ? " with " + code : "";
        boolean account = status == 400 || status == 401 || status == 403;
        return failed(
                account ? Status.UNAUTHENTICATED : Status.UNAVAILABLE,
                account ? ErrorReasons.CREDENTIALS_REJECTED : ErrorReasons.UNREACHABLE,
                "The token endpoint " + client.tokenUrl() + " answered " + status + said + ".",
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

    private static String encoded(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static BrokerException failed(Status status, String reason, String message, Throwable cause) {
        return new BrokerException(status, ErrorInfo.of(reason), Dispatch.NOT_SENT, null, message, cause);
    }
}
