package io.github.sudoitir.rahdar.platform.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy.Rules;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import io.github.sudoitir.rahdar.platform.outbound.OutboundHttp.Request;
import io.github.sudoitir.rahdar.platform.outbound.OutboundHttp.Response;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import javax.net.ssl.SSLParameters;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.ssl.DefaultSslBundleRegistry;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundleKey;
import org.springframework.boot.ssl.SslStoreBundle;
import tools.jackson.databind.json.JsonMapper;

/** What the kit promises, against real servers on this machine. */
class OutboundHttpTest {

    private static final Duration SOON = Duration.ofSeconds(5);

    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch ended = new CountDownLatch(1);
    private final AtomicReference<Rules> rules = new AtomicReference<>(new Rules(List.of(), List.of(), List.of()));
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
    private final DefaultSslBundleRegistry bundles = new DefaultSslBundleRegistry();
    private final List<HttpServer> servers = new ArrayList<>();

    /** The answers a name gives, one after the other; the last one stays. */
    private final Deque<String> addresses = new ArrayDeque<>(List.of("127.0.0.1"));

    private HttpServer server;
    private OutboundClients clients;

    @TempDir
    Path dir;

    @BeforeEach
    void start() throws IOException {
        server = started(HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0));
        EndpointPolicy policy = new EndpointPolicy(rules::get, _ -> {
            if (nameServerSilent) {
                waited(Duration.ofSeconds(20));
            }
            return List.of(InetAddress.getByName(nextAddress()));
        });
        clients = new OutboundClients(policy, bundles, JsonMapper.builder().build(), clock());
    }

    private Clock clock() {
        InstantSource source = now::get;
        return source.withZone(ZoneOffset.UTC);
    }

    private volatile boolean nameServerSilent;

    private synchronized String nextAddress() {
        return addresses.size() > 1 ? addresses.poll() : addresses.peek();
    }

    private HttpServer started(HttpServer made) {
        made.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        made.start();
        servers.add(made);
        return made;
    }

    @AfterEach
    void stop() {
        ended.countDown();
        servers.forEach(s -> s.stop(0));
    }

    private void on(String path, int status, String body) {
        server.createContext(path, exchange -> answer(exchange, status, body));
    }

    private void answer(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            asked.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private String url() {
        return "http://service.test:" + server.getAddress().getPort();
    }

    private HttpSpec spec() {
        return HttpSpec.to(url()).withTimeout(SOON);
    }

    private static Reason reasonOf(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(OutboundException.class);
        return ((OutboundException) thrown).reason();
    }

    @Test
    void sendsBelowTheBaseUrlAndGivesTheWholeAnswer() {
        on("/", 201, "made");
        try (OutboundHttp http =
                clients.http(HttpSpec.to(url() + "/api/").withAuth(new OutboundAuth.Basic("ann", "s3cret")))) {
            Response answer = http.send(Request.of("post", "/items?q=a%20b").withJson("{}"));
            assertThat(answer.status()).isEqualTo(201);
            assertThat(answer.text()).isEqualTo("made");
            assertThat(answer.header("content-LENGTH")).contains("4");
        }
        assertThat(asked)
                .containsExactly("POST /api/items?q=a%20b Basic "
                        + Base64.getEncoder().encodeToString("ann:s3cret".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aNameThatPointsElsewhereWhenItIsDialledIsRefused() {
        on("/", 200, "");
        addresses.clear();
        addresses.addAll(List.of("127.0.0.1", "169.254.169.254"));
        try (OutboundHttp http = clients.http(spec())) {
            clients.requireAllowed("baseUrl", url()); // as when the address was entered: harmless then
            assertThat(reasonOf(() -> http.send(Request.get("/")))).isEqualTo(Reason.REFUSED_ADDRESS);
        }
        assertThat(asked).isEmpty();
    }

    @Test
    void theConnectionGoesToTheAddressThatWasChecked() {
        on("/", 200, "here");
        // No name server knows service.test, so only the policy's own answer can have led here.
        try (OutboundHttp http = clients.http(spec())) {
            assertThat(http.send(Request.get("/")).text()).isEqualTo("here");
        }
    }

    @Test
    void aRuleAddedLaterEndsAConnectionThatIsOpen() {
        on("/", 200, "");
        try (OutboundHttp http = clients.http(spec())) {
            http.send(Request.get("/"));
            rules.set(new Rules(List.of("127.0.0.0/8"), List.of(), List.of()));
            assertThat(reasonOf(() -> http.send(Request.get("/")))).isEqualTo(Reason.REFUSED_ADDRESS);
        }
        assertThat(asked).hasSize(1);
    }

    @Test
    void aRedirectIsReturnedAndNotFollowed() {
        server.createContext("/from", exchange -> {
            exchange.getResponseHeaders().add("Location", url() + "/to");
            answer(exchange, 302, "");
        });
        on("/to", 200, "");
        try (OutboundHttp http = clients.http(spec().withAuth(new OutboundAuth.Bearer("t")))) {
            Response answer = http.send(Request.get("/from"));
            assertThat(answer.status()).isEqualTo(302);
            assertThat(answer.header("Location")).contains(url() + "/to");
        }
        assertThat(asked).hasSize(1);
    }

    @Test
    void anAnswerIsAcceptedUpToTheLimitAndNoFurther() {
        on("/fits", 200, "x".repeat(100));
        on("/long", 200, "x".repeat(101));
        server.createContext("/endless", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            byte[] block = new byte[1024];
            while (ended.getCount() > 0) {
                exchange.getResponseBody().write(block);
            }
        });
        try (OutboundHttp http = clients.http(spec().withMaxBytes(100))) {
            assertThat(http.send(Request.get("/fits")).body()).hasSize(100);
            assertThat(reasonOf(() -> http.send(Request.get("/long")))).isEqualTo(Reason.TOO_LARGE);
            assertThat(reasonOf(() -> http.send(Request.get("/endless")))).isEqualTo(Reason.TOO_LARGE);
        }
    }

    /** Each byte comes well within a read timeout, so only a limit on the whole answer ends this. */
    @Test
    void aServerThatSendsByteByByteIsGivenUpOn() {
        server.createContext("/drip", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            while (!waited(Duration.ofMillis(50))) {
                exchange.getResponseBody().write('x');
                exchange.getResponseBody().flush();
            }
        });
        try (OutboundHttp http = clients.http(spec())) {
            long started = System.nanoTime();
            assertThat(reasonOf(() -> http.send(Request.get("/drip").withTimeout(Duration.ofMillis(400)))))
                    .isEqualTo(Reason.TIMEOUT);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        }
    }

    @Test
    void aSilentNameServerIsGivenUpOnToo() {
        nameServerSilent = true;
        try (OutboundHttp http = clients.http(spec().withTimeout(Duration.ofMillis(300)))) {
            long started = System.nanoTime();
            assertThat(reasonOf(() -> http.send(Request.get("/")))).isEqualTo(Reason.TIMEOUT);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        }
    }

    @Test
    void aCallWithoutTlsDoesNotOfferToChangeToIt() {
        AtomicReference<String> upgrade = new AtomicReference<>();
        server.createContext("/", exchange -> {
            upgrade.set(exchange.getRequestHeaders().getFirst("Upgrade"));
            answer(exchange, 200, "");
        });
        try (OutboundHttp http = clients.http(spec())) {
            http.send(Request.get("/"));
        }
        assertThat(upgrade.get()).isNull();
    }

    private boolean waited(Duration time) {
        try {
            return ended.await(time.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException _) {
            return true;
        }
    }

    @Test
    void noMoreCallsRunAtOnceThanAllowedAndTheOthersWait() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        server.createContext("/", exchange -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            waited(Duration.ofMillis(100));
            running.decrementAndGet();
            answer(exchange, 200, "");
        });
        try (OutboundHttp http = clients.http(spec().withConcurrency(2));
                var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 8; i++) {
                callers.submit(() -> http.send(Request.get("/")));
            }
            callers.shutdown();
            assertThat(callers.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(asked).hasSize(8);
        assertThat(most.get()).isEqualTo(2);
    }

    @Test
    void closingEndsACallUnderWay() throws Exception {
        CountDownLatch arrived = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            arrived.countDown();
            waited(Duration.ofSeconds(20));
        });
        OutboundHttp http = clients.http(spec().withTimeout(Duration.ofSeconds(20)));
        AtomicReference<Reason> reason = new AtomicReference<>();
        Thread caller = Thread.startVirtualThread(() -> reason.set(reasonOf(() -> http.send(Request.get("/")))));
        assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
        http.close();
        assertThat(caller.join(Duration.ofSeconds(5))).isTrue();
        assertThat(reason.get()).isEqualTo(Reason.CLOSED);
        assertThat(reasonOf(() -> http.send(Request.get("/")))).isEqualTo(Reason.CLOSED);
    }

    // ---- what a caller may ask for -----------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"items", "@evil.test/", "//evil.test/x", "http://evil.test/", "/a b", "/#x", ""})
    void aTargetThatIsNoPathIsNotSent(String target) {
        try (OutboundHttp http = clients.http(spec())) {
            assertThatIllegalArgumentException().isThrownBy(() -> http.send(Request.get(target)));
        }
    }

    @Test
    void aHeaderCannotCarryAnotherOneOrTakeTheCredentialsPlace() {
        on("/", 200, "");
        try (OutboundHttp http = clients.http(spec().withAuth(new OutboundAuth.Bearer("right")))) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> http.send(Request.get("/").withHeader("X-A", "1\r\nX-B: 2")))
                    .withMessageNotContaining("X-B");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> http.send(Request.get("/").withHeader("Host", "evil.test")));
            http.send(Request.get("/").withHeader("authorization", "Bearer wrong"));
        }
        assertThat(asked).containsExactly("GET / Bearer right");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://a.test", "http://u:p4ss@a.test", "http://a.test/?token=p4ss", "p4ss", "http://"})
    void aBaseUrlThatCannotBeCalledIsRefusedWithoutRepeatingIt(String url) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> clients.http(HttpSpec.to(url)))
                .withMessageNotContaining("p4ss");
    }

    @Test
    void nothingPrintedHoldsASecret() {
        HttpSpec spec = spec().withAuth(new OutboundAuth.ClientCredentials("http://t.test", "id", "p4ss", null, null));
        assertThat(spec.toString()).doesNotContain("p4ss");
        assertThat(new OutboundAuth.Basic("u", "p4ss").toString()).doesNotContain("p4ss");
        assertThat(new OutboundAuth.Bearer("p4ss").toString()).doesNotContain("p4ss");
        assertThat(new OutboundAuth.ApiKey("X-Key", "p4ss").toString()).doesNotContain("p4ss");
        assertThat(Request.get("/a?key=p4ss").withHeader("X-Key", "p4ss").toString())
                .isEqualTo("GET /a");
    }

    // ---- client credentials ------------------------------------------------------------------------

    private final AtomicInteger issued = new AtomicInteger();

    private HttpSpec withTokens() {
        server.createContext("/token", exchange -> {
            waited(Duration.ofMillis(50));
            answer(exchange, 200, "{\"access_token\":\"t" + issued.incrementAndGet() + "\",\"expires_in\":1000}");
        });
        return spec().withAuth(new OutboundAuth.ClientCredentials(url() + "/token", "id", "s3cret", "read", null))
                .withConcurrency(8);
    }

    @Test
    void oneTokenIsSharedAndReplacedBeforeItEnds() throws Exception {
        HttpSpec spec = withTokens();
        on("/", 200, "");
        try (OutboundHttp http = clients.http(spec);
                var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = IntStream.range(0, 6)
                    .mapToObj(_ ->
                            callers.submit(() -> http.send(Request.get("/")).status()))
                    .toList();
            for (var call : calls) {
                assertThat(call.get(5, TimeUnit.SECONDS)).isEqualTo(200);
            }
            assertThat(issued.get()).isEqualTo(1);
            now.updateAndGet(t -> t.plusSeconds(699));
            http.send(Request.get("/"));
            assertThat(issued.get()).isEqualTo(1);
            now.updateAndGet(t -> t.plusSeconds(2));
            http.send(Request.get("/"));
            assertThat(issued.get()).isEqualTo(2);
        }
    }

    @Test
    void aTokenTheServiceNoLongerTakesIsReplacedOnce() {
        HttpSpec spec = withTokens();
        server.createContext(
                "/",
                exchange -> answer(
                        exchange,
                        "Bearer t2".equals(exchange.getRequestHeaders().getFirst("Authorization")) ? 200 : 401,
                        ""));
        server.createContext("/never", exchange -> answer(exchange, 401, ""));
        try (OutboundHttp http = clients.http(spec)) {
            assertThat(http.send(Request.get("/")).status()).isEqualTo(200);
            asked.clear();
            assertThat(http.send(Request.get("/never")).status()).isEqualTo(401);
        }
        assertThat(asked).filteredOn(a -> a.contains("/never")).hasSize(2);
    }

    @Test
    void aRejectionIsSharedByThoseWhoWaitedForIt() throws Exception {
        server.createContext("/token", exchange -> {
            waited(Duration.ofMillis(200));
            answer(exchange, 401, "{\"error\":\"invalid_client\"}");
        });
        HttpSpec spec = spec().withAuth(new OutboundAuth.ClientCredentials(url() + "/token", "id", "s", null, null))
                .withConcurrency(8);
        try (OutboundHttp http = clients.http(spec);
                var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = IntStream.range(0, 8)
                    .mapToObj(_ -> callers.submit(() -> reasonOf(() -> http.send(Request.get("/")))))
                    .toList();
            for (var call : calls) {
                assertThat(call.get(5, TimeUnit.SECONDS)).isEqualTo(Reason.CREDENTIALS_REJECTED);
            }
        }
        assertThat(asked).hasSize(1);
    }

    @Test
    void aRejectedClientSaysSoWithoutWhatTheEndpointWrote() {
        on("/token", 401, "{\"error\":\"invalid_client\",\"error_description\":\"s3cret is wrong\"}");
        try (OutboundHttp http = clients.http(
                spec().withAuth(new OutboundAuth.ClientCredentials(url() + "/token", "id", "s3cret", null, null)))) {
            assertThatThrownBy(() -> http.send(Request.get("/")))
                    .isInstanceOf(OutboundException.class)
                    .hasMessageContaining("invalid_client")
                    .hasMessageNotContaining("s3cret");
        }
    }

    // ---- TLS ---------------------------------------------------------------------------------------

    @Test
    void aPrivateAuthorityIsTrustedByNameAndAReplacedCertificateIsUsed() throws Exception {
        KeyStore identity = TestIdentity.create(dir.resolve("a"), "service.test");
        KeyStore other = TestIdentity.create(dir.resolve("b"), "service.test");
        HttpsServer tls = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        tls.setHttpsConfigurator(new HttpsConfigurator(bundle(identity).createSslContext()));
        tls.createContext("/", exchange -> answer(exchange, 200, "safe"));
        started(tls);
        String url = "https://service.test:" + tls.getAddress().getPort();
        bundles.registerBundle("mine", bundle(other));

        try (OutboundHttp usual = clients.http(HttpSpec.to(url));
                OutboundHttp http = clients.http(HttpSpec.to(url).withCertificate("mine"));
                OutboundHttp wrongName = clients.http(
                        HttpSpec.to(url.replace("service.test", "another.test")).withCertificate("mine"));
                OutboundHttp none = clients.http(HttpSpec.to(url).withCertificate("absent"))) {
            assertThat(reasonOf(() -> usual.send(Request.get("/")))).isEqualTo(Reason.TLS);
            assertThat(reasonOf(() -> http.send(Request.get("/")))).isEqualTo(Reason.TLS);
            assertThat(reasonOf(() -> none.send(Request.get("/")))).isEqualTo(Reason.TLS);

            bundles.updateBundle("mine", bundle(identity));

            assertThat(http.send(Request.get("/")).text()).isEqualTo("safe");
            assertThat(reasonOf(() -> wrongName.send(Request.get("/")))).isEqualTo(Reason.TLS);
        }
    }

    @Test
    void aCallUnderWayOutlivesTheCertificateItBeganWith() throws Exception {
        KeyStore identity = TestIdentity.create(dir.resolve("a"), "service.test");
        CountDownLatch arrived = new CountDownLatch(1);
        CountDownLatch replaced = new CountDownLatch(1);
        List<Integer> ports = Collections.synchronizedList(new ArrayList<>());
        HttpsServer tls = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        tls.setHttpsConfigurator(new HttpsConfigurator(bundle(identity).createSslContext()) {
            @Override
            public void configure(HttpsParameters parameters) {
                SSLParameters asks = getSSLContext().getDefaultSSLParameters();
                asks.setNeedClientAuth(true);
                parameters.setSSLParameters(asks);
            }
        });
        tls.createContext("/slow", exchange -> {
            arrived.countDown();
            try {
                replaced.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
            answer(exchange, 200, "done");
        });
        tls.createContext("/", exchange -> {
            ports.add(exchange.getRemoteAddress().getPort());
            answer(exchange, 200, "quick");
        });
        started(tls);
        bundles.registerBundle("mine", bundle(identity));
        HttpSpec spec = HttpSpec.to("https://service.test:" + tls.getAddress().getPort())
                .withCertificate("mine")
                .withTimeout(SOON);
        try (OutboundHttp http = clients.http(spec);
                var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            http.send(Request.get("/"));
            http.send(Request.get("/"));
            assertThat(ports)
                    .as("a connection with a client certificate is used again")
                    .hasSize(2);
            assertThat(ports.get(0)).isEqualTo(ports.get(1));

            var slow = callers.submit(() -> http.send(Request.get("/slow")).text());
            assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
            bundles.updateBundle("mine", bundle(identity));
            assertThat(http.send(Request.get("/")).text()).isEqualTo("quick");
            replaced.countDown();
            assertThat(slow.get(5, TimeUnit.SECONDS)).isEqualTo("done");
        }
    }

    private static SslBundle bundle(KeyStore identity) {
        return SslBundle.of(
                SslStoreBundle.of(identity, new String(TestIdentity.PASSWORD), identity),
                SslBundleKey.of(new String(TestIdentity.PASSWORD)));
    }

    // ---- a plugin's own ----------------------------------------------------------------------------

    @Test
    void whatAPluginMadeEndsWithIt() {
        on("/", 200, "");
        PluginOutbound outbound = new PluginOutbound(clients);
        OutboundHttp http = outbound.http(spec());
        assertThat(http.send(Request.get("/")).successful()).isTrue();
        outbound.destroy();
        assertThat(reasonOf(() -> http.send(Request.get("/")))).isEqualTo(Reason.CLOSED);
        assertThat(reasonOf(() -> outbound.http(spec()).send(Request.get("/")))).isEqualTo(Reason.CLOSED);
        rules.set(new Rules(List.of("127.0.0.0/8"), List.of(), List.of()));
        assertThat(reasonOf(() -> outbound.requireAllowed("server", "service.test:6379")))
                .isEqualTo(Reason.REFUSED_ADDRESS);
    }

    @Test
    void requestsAndAnswersAreComparedByWhatIsInTheirBody() {
        assertThat(Request.of("POST", "/a").withJson("{}"))
                .isEqualTo(Request.of("POST", "/a").withJson("{}"));
        assertThat(Request.of("POST", "/a").withJson("{}"))
                .isNotEqualTo(Request.of("POST", "/a").withJson("[]"));
        Response answer = new Response(200, Map.of(), new byte[] {1});
        assertThat(answer)
                .isEqualTo(new Response(200, Map.of(), new byte[] {1}))
                .hasSameHashCodeAs(new Response(200, Map.of(), new byte[] {1}))
                .isNotEqualTo(new Response(200, Map.of(), new byte[] {2}));
    }
}
