package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/** Broker settings, elections, replica moves and transactions by their operation's type on a real broker (ADR-0282). */
class KafkaAdministrationOperationsRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");
    private static final String TYPES = "/api/v1/operations/types/";

    private static KafkaContainer kafka;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;
    private UUID cluster;
    private final String topic = "orders-" + UUID.randomUUID().toString().substring(0, 8);

    @BeforeAll
    static void startKafka() {
        kafka = new KafkaContainer(IMAGE).withEnv("KAFKA_HEAP_OPTS", "-Xms128m -Xmx384m");
        kafka.start();
    }

    @AfterAll
    static void stopKafka() {
        kafka.stop();
    }

    @BeforeEach
    void register() {
        mvc = webAppContextSetup(webContext).build();
        signIn(Permissions.WILDCARD);
        // A cluster whose brokers have only just started may not say its id yet, which refuses the registration.
        cluster = await().pollInSameThread()
                .atMost(Duration.ofSeconds(60))
                .ignoreException(ConflictException.class)
                .until(this::registered, Objects::nonNull);
    }

    /** As somebody with an account, whose operations have a record they may read. */
    private void signIn(String... permissions) {
        String name = "admin-ops-" + UUID.randomUUID();
        UUID id = jdbc.queryForObject("INSERT INTO app_user (username) VALUES (?) RETURNING id", UUID.class, name);
        Set<Grant> grants = Set.of(new Grant(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, Set.of(permissions)));
        RahdarPrincipal user = new RahdarPrincipal(id, name, grants, false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
    }

    private UUID registered() {
        return ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        "kafka-ops-" + topic,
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
        SecurityContextHolder.clearContext();
        clusters.deleteById(cluster);
    }

    private String send(String type, String step, Map<String, Object> body, int status) throws Exception {
        var response = mvc.perform(post(TYPES + type + "/" + step)
                        .contentType(APPLICATION_JSON)
                        .content(JsonMapper.shared().writeValueAsString(body)))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return response.getContentAsString();
    }

    private String run(String type, Map<String, Object> input, String plan) throws Exception {
        return send(type, "run", Map.of("input", input, "etag", JsonPath.<String>read(plan, "$.etag")), 200);
    }

    private static Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()));
    }

    private static String overrideOf(String name) throws Exception {
        ConfigResource all = new ConfigResource(ConfigResource.Type.BROKER, "");
        try (Admin admin = admin()) {
            var entry = admin.describeConfigs(List.of(all)).all().get().get(all).get(name);
            return entry == null ? null : entry.value();
        }
    }

    @Test
    void aBrokerSettingIsChangedAsPreviewedAndPutBack() throws Exception {
        Map<String, Object> set = Map.of(
                "clusterId", cluster.toString(), "broker", "default", "set", Map.of("message.max.bytes", "2097152"));
        String plan = send("broker.update-config", "preview", Map.of("input", set), 200);
        assertThat(JsonPath.<List<String>>read(plan, "$.traits")).contains("DESTRUCTIVE", "SETTINGS");
        assertThat(overrideOf("message.max.bytes")).isNull();

        assertThat(run("broker.update-config", set, plan)).contains("SUCCEEDED");
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .until(() -> "2097152".equals(overrideOf("message.max.bytes")));
        assertThat(send(
                        "broker.update-config",
                        "run",
                        Map.of("input", set, "etag", JsonPath.<String>read(plan, "$.etag")),
                        412))
                .contains("stale-preview");

        Map<String, Object> remove =
                Map.of("clusterId", cluster.toString(), "broker", "default", "remove", List.of("message.max.bytes"));
        run("broker.update-config", remove, send("broker.update-config", "preview", Map.of("input", remove), 200));
        await().pollInSameThread().atMost(Duration.ofSeconds(30)).until(() -> overrideOf("message.max.bytes") == null);
    }

    @Test
    void anElectionAndAMoveRunOnTheirPartitionAndAMoveThatIsNotThereCannotBeCancelled() throws Exception {
        try (Admin admin = admin()) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get();
        }
        List<Map<String, Object>> partitions = List.of(Map.of("topic", topic, "partition", 0));
        Map<String, Object> elect = Map.of("clusterId", cluster.toString(), "partitions", partitions);
        String plan = await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .ignoreException(AssertionError.class)
                .until(() -> send("kafka.partition.elect", "preview", Map.of("input", elect), 200), Objects::nonNull);
        assertThat(JsonPath.<Integer>read(plan, "$.effect.count")).isZero();
        assertThat(run("kafka.partition.elect", elect, plan)).contains("SUCCEEDED");

        Map<String, Object> move = Map.of(
                "clusterId",
                cluster.toString(),
                "topic",
                topic,
                "partition",
                0,
                "replicas",
                List.of(1),
                "throttleBytesPerSecond",
                1_000_000);
        assertThat(run(
                        "kafka.partition.reassign",
                        move,
                        send("kafka.partition.reassign", "preview", Map.of("input", move), 200)))
                .contains("SUCCEEDED");

        assertThat(send(
                        "kafka.partition.reassign",
                        "preview",
                        Map.of(
                                "input",
                                Map.of(
                                        "clusterId",
                                        cluster.toString(),
                                        "topic",
                                        topic,
                                        "partition",
                                        0,
                                        "replicas",
                                        List.of(1))),
                        400))
                .contains("throttleBytesPerSecond");
    }

    @Test
    void aTransactionThatIsNotThereIsNotFound() throws Exception {
        Map<String, Object> transaction =
                Map.of("clusterId", cluster.toString(), "transactionalId", "no-such-transaction");
        send("transaction.abort", "preview", Map.of("input", transaction), 404);
    }

    @Test
    void whoMayOnlyReadTheClusterIsRefusedThePreviewToo() throws Exception {
        signIn(Permissions.CLUSTER_READ);
        Map<String, Object> set = Map.of(
                "clusterId", cluster.toString(), "broker", "default", "set", Map.of("message.max.bytes", "2097152"));

        // As on the endpoint of its own, it reads like a cluster that does not exist.
        send("broker.update-config", "preview", Map.of("input", set), 404);
        assertThat(overrideOf("message.max.bytes")).isNull();
    }
}
