package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaOAuth;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ConnectionCheck;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * A Kafka 4.4 cluster that takes OAUTHBEARER tokens is registered with an OAuth client. The token endpoint is on this
 * machine and issues the unsigned tokens Kafka's own test validator accepts.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class KafkaOAuthRegisterRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");
    private static final String SECRET = UUID.randomUUID().toString();
    private static final AtomicInteger ISSUED = new AtomicInteger();

    private static KafkaContainer kafka;
    private static HttpServer login;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    private final String run = "kafka-oauth-" + UUID.randomUUID().toString().substring(0, 8);

    @BeforeAll
    static void start() throws IOException {
        kafka = new KafkaContainer(IMAGE)
                .withEnv(
                        "KAFKA_LISTENER_SECURITY_PROTOCOL_MAP",
                        "BROKER:PLAINTEXT,PLAINTEXT:SASL_PLAINTEXT,CONTROLLER:PLAINTEXT")
                .withEnv("KAFKA_SASL_ENABLED_MECHANISMS", "OAUTHBEARER")
                .withEnv(
                        "KAFKA_LISTENER_NAME_PLAINTEXT_OAUTHBEARER_SASL_JAAS_CONFIG",
                        "org.apache.kafka.common.security.oauthbearer.OAuthBearerLoginModule required"
                                + " unsecuredLoginStringClaim_sub=\"broker\";")
                .withEnv("KAFKA_HEAP_OPTS", "-Xms128m -Xmx384m");
        kafka.start();
        login = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        login.createContext("/token", exchange -> {
            String expected = "Basic " + encoded("rahdar:" + SECRET, Base64.getEncoder());
            boolean known = expected.equals(exchange.getRequestHeaders().getFirst("Authorization"));
            String body = known ? issued() : "{\"error\":\"invalid_client\"}";
            exchange.sendResponseHeaders(known ? 200 : 401, body.length());
            exchange.getResponseBody().write(body.getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
        login.start();
    }

    private static String issued() {
        ISSUED.incrementAndGet();
        long now = Instant.now().getEpochSecond();
        Base64.Encoder url = Base64.getUrlEncoder().withoutPadding();
        String token = encoded("{\"alg\":\"none\"}", url) + "."
                + encoded("{\"sub\":\"rahdar\",\"iat\":" + now + ",\"exp\":" + (now + 3600) + "}", url) + ".";
        return "{\"access_token\":\"" + token + "\",\"expires_in\":3600}";
    }

    private static String encoded(String text, Base64.Encoder encoder) {
        return encoder.encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @AfterAll
    static void stop() {
        login.stop(0);
        kafka.stop();
    }

    @AfterEach
    void removeTheClusters() {
        clusters.findAll().stream()
                .filter(c -> c.getName().startsWith(run))
                .forEach(c -> clusters.deleteById(c.getId()));
    }

    private RegisterClusterRequest request(String secret) {
        String url = "http://127.0.0.1:" + login.getAddress().getPort() + "/token";
        return new RegisterClusterRequest(
                KafkaModule.SYSTEM,
                run,
                null,
                null,
                false,
                new KafkaConnection(
                        KafkaModule.SYSTEM,
                        List.of(kafka.getBootstrapServers()),
                        "SASL_PLAINTEXT",
                        "OAUTHBEARER",
                        new KafkaCredentials(null, null, null, new KafkaOAuth(url, "rahdar", secret, null)),
                        null,
                        null));
    }

    @Test
    void theClientSignsInAndItsSecretIsNeverReturned() {
        ConnectionCheck check = service.checkConnection(request(SECRET));
        assertThat(check.failure()).isNull();

        ClusterDetail detail = ((Attempt.Ok<ClusterDetail>) service.register(request(SECRET))).value();

        assertThat(detail.connection().kafka().username()).isEqualTo("rahdar");
        assertThat(detail.connection().kafka().oauthTokenUrl()).endsWith("/token");
        assertThat(detail.connection().kafka().secretStored()).isTrue();
        assertThat(JsonMapper.builder().build().writeValueAsString(service.get(detail.id())))
                .doesNotContain(SECRET);
        assertThat(ISSUED).hasPositiveValue();
    }

    @Test
    void aWrongSecretIsReportedAsTheEndpointsRefusal() {
        ConnectionCheck check = service.checkConnection(request("wrong"));

        assertThat(check.failure().cause()).isEqualTo("AUTHENTICATION");
        assertThat(check.failure().message()).contains("invalid_client");
    }
}
