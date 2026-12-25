package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sun.net.httpserver.HttpServer;
import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.system.kafka.KafkaOAuthTokens.Client;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** The OAuth client against a token endpoint on this machine. */
class KafkaOAuthTokensTest {

    private static final Instant START = Instant.parse("2026-12-23T12:00:00Z");

    private final String secret = UUID.randomUUID() + "+/ %";
    private final List<String> forms = new CopyOnWriteArrayList<>();
    private final List<String> accounts = new CopyOnWriteArrayList<>();
    private final Ticking clock = new Ticking();
    private HttpServer server;
    private int status = 200;
    private String answer;
    private CountDownLatch hold = new CountDownLatch(0);

    @BeforeEach
    void startTheEndpoint() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", exchange -> {
            forms.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            accounts.add(exchange.getRequestHeaders().getFirst("Authorization"));
            try {
                hold.await();
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
            byte[] body = (answer != null ? answer : issued(forms.size(), 100)).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopTheEndpoint() {
        server.stop(0);
    }

    private static String issued(int number, long seconds) {
        return "{\"access_token\":\"issued-" + number + "\",\"token_type\":\"Bearer\",\"expires_in\":" + seconds + "}";
    }

    private KafkaOAuthTokens tokens(List<String> deniedHosts) {
        EndpointPolicy policy = new EndpointPolicy(
                () -> new EndpointPolicy.Rules(List.of(), List.of(), deniedHosts),
                host -> List.of(InetAddress.getByName(host)));
        return new KafkaOAuthTokens(policy, JsonMapper.builder().build(), clock);
    }

    private Client client() {
        return new Client("http://127.0.0.1:" + server.getAddress().getPort() + "/token", "rah dar", secret, "a b");
    }

    private BrokerException refusal(KafkaOAuthTokens tokens) {
        return catchThrowableOfType(BrokerException.class, () -> tokens.token(client()));
    }

    @Test
    void theClientSignsInWithBasicAuthenticationAndItsScope() {
        var token = tokens(List.of()).token(client());

        assertThat(token.token().reveal()).isEqualTo("issued-1");
        assertThat(token.expiresAt()).isEqualTo(START.plusSeconds(100));
        assertThat(forms).containsExactly("grant_type=client_credentials&scope=a+b");
        String account = new String(
                Base64.getDecoder().decode(accounts.getFirst().substring("Basic ".length())), StandardCharsets.UTF_8);
        assertThat(account).startsWith("rah+dar:").endsWith("%2B%2F+%25");
    }

    @Test
    void whatTheClientNamesGoesBesideItsToken() {
        Client plain = client();
        Client hosted = new Client(
                plain.tokenUrl(), plain.clientId(), secret, plain.scope(), Map.of("logicalCluster", "lkc-1"));
        KafkaOAuthTokens tokens = tokens(List.of());

        assertThat(tokens.token(hosted).extensions()).containsExactly(Map.entry("logicalCluster", "lkc-1"));
        assertThat(tokens.token(plain).extensions()).isEmpty();
    }

    @Test
    void aTokenIsUsedAgainUntilKafkaWouldRenewItAndThenReplaced() {
        KafkaOAuthTokens tokens = tokens(List.of());
        tokens.token(client());

        clock.now = START.plusSeconds(69);
        assertThat(tokens.token(client()).token().reveal()).isEqualTo("issued-1");
        clock.now = START.plusSeconds(71);
        assertThat(tokens.token(client()).token().reveal()).isEqualTo("issued-2");
        assertThat(forms).hasSize(2);
    }

    /** Kafka renews 300 s before the end when that comes before 80 % of the life, and needs a new token then. */
    @ParameterizedTest
    @CsvSource({"600, 240", "900, 540", "3600, 2520", "300, 210"})
    void aTokenIsNoLongerGivenOutWhenKafkaComesForTheNext(long life, long reused) {
        answer = issued(1, life);
        KafkaOAuthTokens tokens = tokens(List.of());
        tokens.token(client());

        clock.now = START.plusSeconds(reused - 1);
        tokens.token(client());
        assertThat(forms).hasSize(1);
        clock.now = START.plusSeconds(reused + 1);
        tokens.token(client());
        assertThat(forms).hasSize(2);
    }

    @Test
    void thoseWhoWaitForAFailedSignInShareIt() throws Exception {
        status = 503;
        hold = new CountDownLatch(1);
        KafkaOAuthTokens tokens = tokens(List.of());
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<BrokerException>> all = IntStream.range(0, 10)
                    .mapToObj(_ -> threads.submit(() -> refusal(tokens)))
                    .toList();
            Thread.sleep(300);
            hold.countDown();
            for (Future<BrokerException> one : all) {
                assertThat(one.get().getMessage()).contains("answered 503");
            }
        }
        assertThat(forms).hasSize(1);
    }

    @Test
    void connectionsThatOpenTogetherSignInOnce() throws Exception {
        KafkaOAuthTokens tokens = tokens(List.of());
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> all = IntStream.range(0, 20)
                    .mapToObj(_ ->
                            threads.submit(() -> tokens.token(client()).token().reveal()))
                    .toList();
            for (Future<String> one : all) {
                assertThat(one.get()).isEqualTo("issued-1");
            }
        }
        assertThat(forms).hasSize(1);
    }

    @Test
    void aRefusalNamesTheCodeAndNothingElseTheEndpointSaid() {
        status = 401;
        answer = "{\"error\":\"invalid_client\",\"error_description\":\"echo of a password\"}";
        KafkaOAuthTokens tokens = tokens(List.of());

        BrokerException refused = refusal(tokens);

        assertThat(refused.reason()).isEqualTo(ErrorReasons.CREDENTIALS_REJECTED);
        assertThat(refused.getMessage())
                .contains("401 with invalid_client")
                .doesNotContain("echo of a password")
                .doesNotContain(secret);
        // A refusal is not kept: the next connection asks again.
        status = 200;
        answer = null;
        assertThat(tokens.token(client()).token().reveal()).isEqualTo("issued-2");
    }

    @Test
    void aRedirectIsNotFollowedAndAnAnswerWithoutATokenIsRefused() {
        status = 302;
        assertThat(refusal(tokens(List.of())).getMessage()).contains("answered 302");
        status = 200;
        answer = "<html>sign in</html>";
        assertThat(refusal(tokens(List.of())).getMessage()).contains("without an access token");
        answer = "x".repeat(100_000);
        assertThat(refusal(tokens(List.of())).reason()).isEqualTo(ErrorReasons.UNREACHABLE);
    }

    @Test
    void aLifetimeTheEndpointDoesNotStateOrOverstatesIsBounded() {
        answer = "{\"access_token\":\"t\"}";
        assertThat(tokens(List.of()).token(client()).expiresAt()).isEqualTo(START.plus(Duration.ofMinutes(5)));
        answer = issued(1, Long.MAX_VALUE);
        assertThat(tokens(List.of()).token(client()).expiresAt()).isEqualTo(START.plus(Duration.ofDays(1)));
    }

    @Test
    void anEndpointThePolicyRefusesIsNeverCalled() {
        BrokerException refused = refusal(tokens(List.of("127.0.0.1")));

        assertThat(refused.getMessage()).contains("The endpoint policy refuses");
        assertThat(forms).isEmpty();
    }

    @Test
    void anEndpointThatDoesNotAnswerIsUnreachable() {
        server.stop(0);

        assertThat(refusal(tokens(List.of())).reason()).isEqualTo(ErrorReasons.UNREACHABLE);
        assertThat(client().toString()).doesNotContain(secret);
    }

    private static final class Ticking extends Clock {
        private volatile Instant now = START;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
