package io.github.sudoitir.rahdar.feature.sets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AccountIntegrationTest;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.Browser;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/** What an API token learns from a plan, over real HTTP. */
@ExtendWith({AdminAuthenticationExtension.class, OutputCaptureExtension.class})
class SetPlanTokenTest extends AccountIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");

    private static KafkaContainer kafka;

    @LocalServerPort
    int serverPort;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private Browser admin;
    private UUID cluster;
    private UUID other;

    @BeforeAll
    static void startKafka() {
        kafka = new KafkaContainer(IMAGE);
        kafka.start();
    }

    @AfterAll
    static void stopKafka() {
        kafka.stop();
    }

    @BeforeEach
    void register() throws Exception {
        newAdministrator("sets-" + run);
        admin = signedIn("sets-" + run);
        cluster = await().pollInSameThread()
                .atMost(Duration.ofSeconds(60))
                .ignoreException(ConflictException.class)
                .until(this::registered, Objects::nonNull);
        other = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "other-" + run, null, null))
                .getId();
        try (Admin kafkaAdmin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            kafkaAdmin
                    .createTopics(List.of(new NewTopic("there-" + run, 3, (short) 1)))
                    .all()
                    .get();
        }
    }

    private UUID registered() {
        return ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        "mine-" + run,
                        null,
                        null,
                        false,
                        new KafkaConnection(
                                KafkaModule.SYSTEM,
                                List.of(kafka.getBootstrapServers()),
                                "PLAINTEXT",
                                null,
                                null,
                                null,
                                null))))
                .value()
                .id();
    }

    @AfterEach
    void unregister() {
        clusters.deleteAllById(List.of(cluster, other));
    }

    /** A token with these permissions on one cluster, or on all of them. */
    private String token(UUID scope, String... actions) throws Exception {
        String grants = Arrays.stream(actions)
                .map(action -> "{\"action\":\"" + action + "\",\"scopeType\":"
                        + (scope == null ? "\"GLOBAL\"}" : "\"CLUSTER\",\"scopeId\":\"" + scope + "\"}"))
                .collect(Collectors.joining(","));
        HttpResponse<String> minted =
                admin.post("/api/v1/tokens", "{\"name\":\"ci\",\"lifetimeDays\":1,\"grants\":[" + grants + "]}");
        assertThat(minted.statusCode()).as(minted.body()).isEqualTo(201);
        return JsonPath.read(minted.body(), "$.value");
    }

    private static String body(String document, String values) {
        return JsonMapper.shared().writeValueAsString(Map.of("document", document, "values", values));
    }

    private HttpResponse<String> plan(String token, String document, String values) throws Exception {
        return browser().send("POST", "/api/v1/sets/plan", body(document, values), "Authorization", "Bearer " + token);
    }

    private String topics() {
        return """
                format: 1
                set: orders
                clusters: [main]
                topics:
                  - { cluster: main, name: new-%1$s, partitions: 1, replicationFactor: 1 }
                  - { cluster: main, name: there-%1$s, partitions: 2 }
                """.formatted(run);
    }

    private static String values(String cluster) {
        return "format: 1\nclusters: { main: { name: " + cluster + " } }\n";
    }

    @Test
    void aReadOnlyTokenSeesThePlanAndWhatItMayNotDo() throws Exception {
        String reader = token(null, "cluster:read", "destination:read");

        HttpResponse<String> answer = plan(reader, topics(), values("mine-" + run));

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(JsonPath.<String>read(answer.body(), "$.items[0].state")).isEqualTo("CREATE");
        assertThat(JsonPath.<Boolean>read(answer.body(), "$.items[0].allowed")).isFalse();
        assertThat(JsonPath.<String>read(answer.body(), "$.items[0].missing")).contains("destination:create");
        assertThat(JsonPath.<String>read(answer.body(), "$.items[1].state")).isEqualTo("BLOCKED");
        assertThat(JsonPath.<String>read(answer.body(), "$.items[1].reason")).contains("cannot be lowered");
        assertThat(JsonPath.<String>read(answer.body(), "$.items[1].missing")).contains("destination:update");
        assertThat(JsonPath.<Boolean>read(answer.body(), "$.allowed")).isFalse();

        HttpResponse<String> all = admin.post("/api/v1/sets/plan", body(topics(), values("mine-" + run)));
        assertThat(JsonPath.<Boolean>read(all.body(), "$.items[0].allowed")).isTrue();
        assertThat(JsonPath.<String>read(all.body(), "$.etag"))
                .isEqualTo(JsonPath.<String>read(answer.body(), "$.etag"));
    }

    @Test
    void aTokenForOneClusterLearnsNothingOfTheOthersNorOfTheInstallation() throws Exception {
        String one = token(cluster, "cluster:read", "destination:read", "alert:read");

        assertThat(plan(one, topics(), values("mine-" + run)).statusCode()).isEqualTo(200);

        HttpResponse<String> hidden = plan(one, topics(), values("other-" + run));
        HttpResponse<String> missing = plan(one, topics(), values("never-" + run));
        assertThat(hidden.statusCode()).isEqualTo(422);
        assertThat(JsonPath.<String>read(hidden.body(), "$.problems[0].message").replace("other-", "never-"))
                .isEqualTo(JsonPath.<String>read(missing.body(), "$.problems[0].message"));

        HttpResponse<String> channels =
                plan(one, "format: 1\nset: orders\nchannels:\n  - { name: pager, kind: SLACK }\n", "format: 1\n");
        assertThat(JsonPath.<String>read(channels.body(), "$.items[0].state")).isEqualTo("UNKNOWN");
        assertThat(JsonPath.<List<Object>>read(channels.body(), "$.items[0].changes"))
                .isEmpty();
        assertThat(JsonPath.<Boolean>read(channels.body(), "$.items[0].allowed"))
                .isFalse();
    }

    @Test
    void aRequestThatDoesNotTellItsLengthIsCutOffAndSaysSo() throws Exception {
        String reader = token(null, "cluster:read");
        byte[] body = body("x".repeat(9 * 1024 * 1024), "").getBytes(StandardCharsets.UTF_8);
        try (HttpClient http = HttpClient.newHttpClient()) {
            // A stream has no length, so it is sent in chunks.
            HttpResponse<String> answer = http.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + serverPort + "/api/v1/sets/plan"))
                            .version(HttpClient.Version.HTTP_1_1)
                            .header("Authorization", "Bearer " + reader)
                            .header("Content-Type", "application/json")
                            .POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
                            .build(),
                    BodyHandlers.ofString());

            assertThat(answer.statusCode()).as(answer.body()).isEqualTo(413);
            assertThat(JsonPath.<String>read(answer.body(), "$.type")).endsWith("/set-too-large");
        }
    }

    @Test
    void noSecretIsInTheAnswerOrTheLog(CapturedOutput output) throws Exception {
        String good = """
                format: 1
                set: orders
                channels:
                  - name: hook
                    kind: WEBHOOK
                    config: { url: "https://93.184.216.34/hooks/path-example" }
                    secret: { ref: vault/reference-example }
                """;
        String wrong = """
                format: 1
                set: orders
                channels:
                  - { name: a, kind: SLACK, secret: { key-example: value-example } }
                  - { name: b, kind: SLACK, secret: text-example }
                  - { name: c, kind: WEBHOOK, config: { url: "https://user:word-example@example.com/" } }
                """;

        HttpResponse<String> planned = admin.post("/api/v1/sets/plan", body(good, "format: 1\n"));
        HttpResponse<String> refused = admin.post("/api/v1/sets/plan", body(wrong, "format: 1\n"));

        assertThat(planned.statusCode()).as(planned.body()).isEqualTo(200);
        assertThat(planned.body()).contains("93.184.216.34", "will be set");
        assertThat(refused.statusCode()).isEqualTo(422);
        assertThat(planned.body() + refused.body() + output).doesNotContain("-example");
    }
}
