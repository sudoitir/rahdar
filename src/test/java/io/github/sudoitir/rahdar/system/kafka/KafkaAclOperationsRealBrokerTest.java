package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.kernel.approval.OperationTypes;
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
import org.apache.kafka.common.acl.AccessControlEntry;
import org.apache.kafka.common.acl.AclBinding;
import org.apache.kafka.common.acl.AclBindingFilter;
import org.apache.kafka.common.acl.AclOperation;
import org.apache.kafka.common.acl.AclPermissionType;
import org.apache.kafka.common.resource.PatternType;
import org.apache.kafka.common.resource.ResourcePattern;
import org.apache.kafka.common.resource.ResourceType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/** An ACL is created and deleted by the operation's type on a real cluster, and only as it was previewed (ADR-0282). */
class KafkaAclOperationsRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");
    private static final String PREVIEW = "/api/v1/operations/types/access-rule.change/preview";
    private static final String RUN = "/api/v1/operations/types/access-rule.change/run";

    private static KafkaContainer kafka;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    OperationTypes types;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;
    private UUID cluster;
    private final String topic = "orders-" + UUID.randomUUID().toString().substring(0, 8);
    private final Map<String, String> read = rule("read");
    private final Map<String, String> write = rule("write");

    @BeforeAll
    static void startKafka() {
        kafka = new KafkaContainer(IMAGE)
                .withEnv("KAFKA_AUTHORIZER_CLASS_NAME", "org.apache.kafka.metadata.authorizer.StandardAuthorizer")
                .withEnv("KAFKA_SUPER_USERS", "User:ANONYMOUS")
                .withEnv("KAFKA_HEAP_OPTS", "-Xms128m -Xmx384m");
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
        String name = "acl-" + UUID.randomUUID();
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
                        "kafka-acl-" + topic,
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

    private Map<String, String> rule(String operation) {
        return Map.of(
                "principal", "User:app",
                "host", "*",
                "operation", operation,
                "permission", "allow",
                "resourceType", "topic",
                "pattern", "literal",
                "name", topic);
    }

    private Map<String, Object> input(List<Map<String, String>> add, List<Map<String, String>> remove) {
        return Map.of("clusterId", cluster.toString(), "add", add, "remove", remove);
    }

    private String send(String path, Map<String, Object> body, int status) throws Exception {
        var response = mvc.perform(post(path)
                        .contentType(APPLICATION_JSON)
                        .content(JsonMapper.shared().writeValueAsString(body)))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return response.getContentAsString();
    }

    /** The preview once the broker that answers knows of {@code count} rules to change; a change takes a moment. */
    private String preview(Map<String, Object> input, int count) {
        return await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .until(
                        () -> send(PREVIEW, Map.of("input", input), 200),
                        plan -> JsonPath.<Integer>read(plan, "$.effect.count") == count);
    }

    private static String etag(String plan) {
        return JsonPath.read(plan, "$.etag");
    }

    private void heldOnTheCluster(AclOperation... operations) {
        await().pollInSameThread().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            try (Admin admin = admin()) {
                assertThat(admin.describeAcls(AclBindingFilter.ANY).values().get())
                        .filteredOn(acl -> acl.pattern().name().equals(topic))
                        .extracting(acl -> acl.entry().operation())
                        .containsExactlyInAnyOrder(operations);
            }
        });
    }

    private static Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()));
    }

    private String plan(int status, String operations) throws Exception {
        String document = """
                format: 1
                set: orders
                clusters: [main]
                accessRules:
                  - { cluster: main, principal: "User:app", resourceType: topic, name: %s, operations: [%s] }
                """.formatted(topic, operations);
        String values = "format: 1\nclusters: { main: { name: kafka-acl-" + topic + " } }\n";
        return send("/api/v1/sets/plan", Map.of("document", document, "values", values), status);
    }

    @Test
    void aSetSaysWhichAclsAreMissingAndNothingOnceTheyAreThere() throws Exception {
        String first = plan(200, "read, write");
        assertThat(JsonPath.<String>read(first, "$.items[0].state")).isEqualTo("CREATE");
        assertThat(JsonPath.<String>read(first, "$.items[0].changes[0].after")).isEqualTo("read, write");
        heldOnTheCluster();

        Map<String, Object> create = input(List.of(read, write), List.of());
        send(RUN, Map.of("input", create, "etag", etag(preview(create, 2))), 200);
        heldOnTheCluster(AclOperation.READ, AclOperation.WRITE);

        String second = plan(200, "read, write");
        assertThat(JsonPath.<String>read(second, "$.items[0].state")).isEqualTo("UNCHANGED");
        assertThat(JsonPath.<List<Object>>read(second, "$.items[0].changes")).isEmpty();
        assertThat(JsonPath.<String>read(plan(200, "read"), "$.items[0].notes[0]"))
                .contains("also has write");
        plan(422, "read, fly");

        Map<String, Object> delete = input(List.of(), List.of(read, write));
        send(RUN, Map.of("input", delete, "etag", etag(preview(delete, 2))), 200);
    }

    @Test
    void anAclIsCreatedAndDeletedAsPreviewedAndAudited() throws Exception {
        Map<String, Object> create = input(List.of(read), List.of());
        String plan = preview(create, 1);
        assertThat(JsonPath.<List<String>>read(plan, "$.traits"))
                .containsExactlyInAnyOrder("DESTRUCTIVE", "ACCESS_CONTROL");
        heldOnTheCluster();

        String done = send(RUN, Map.of("input", create, "etag", etag(plan)), 200);
        assertThat(done).contains("SUCCEEDED");
        heldOnTheCluster(AclOperation.READ);

        assertThat(JsonPath.<String>read(preview(create, 0), "$.effect.detail")).contains("Nothing changes");

        Map<String, Object> delete = input(List.of(), List.of(read));
        String loss = preview(delete, 1);
        assertThat(JsonPath.<String>read(loss, "$.effect.detail"))
                .contains("User:app loses READ on topic " + topic + ".");
        send(RUN, Map.of("input", delete, "etag", etag(loss)), 200);
        heldOnTheCluster();

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action = 'CHANGE_ACLS' AND cluster_id = ?",
                        Integer.class,
                        cluster))
                .isEqualTo(2);
    }

    @Test
    void whoMayReadAclsButNotChangeThemIsRefusedTheEffectToo() throws Exception {
        signIn(Permissions.CLUSTER_READ, ResourcePermissions.ACCESS_RULE_READ);

        Map<String, Object> create = input(List.of(read), List.of());
        assertThatThrownBy(() -> types.preview("access-rule.change", create)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> types.run("access-rule.change", create, "guess"))
                .isInstanceOf(AccessDeniedException.class);
        heldOnTheCluster();
    }

    @Test
    void whatExistsAlreadyOrIsNotThereDoesNotStopTheRest() throws Exception {
        String first = preview(input(List.of(read), List.of()), 1);
        send(RUN, Map.of("input", input(List.of(read), List.of()), "etag", etag(first)), 200);

        // The read rule exists, the write rule does not, and the one to delete was never there.
        Map<String, Object> mixed = input(List.of(read, write), List.of(rule("alter")));
        heldOnTheCluster(AclOperation.READ);
        String plan = preview(mixed, 1);
        assertThat(JsonPath.<String>read(plan, "$.effect.detail"))
                .contains("ACLs to add that exist already: 1 of 2.", "ACLs to remove that do not exist: 1 of 1.");

        assertThat(send(RUN, Map.of("input", mixed, "etag", etag(plan)), 200)).contains("SUCCEEDED");
        heldOnTheCluster(AclOperation.READ, AclOperation.WRITE);
    }

    @Test
    void aRunAfterSomebodyElseChangedTheRulesOfThatPrincipalIsRefusedAsStale() throws Exception {
        Map<String, Object> create = input(List.of(read), List.of());
        String before = etag(preview(create, 1));
        try (Admin admin = admin()) {
            admin.createAcls(List.of(new AclBinding(
                            new ResourcePattern(ResourceType.TOPIC, topic, PatternType.LITERAL),
                            new AccessControlEntry("User:app", "*", AclOperation.READ, AclPermissionType.DENY))))
                    .all()
                    .get();
        }
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .until(() -> !etag(preview(create, 1)).equals(before));

        assertThat(send(RUN, Map.of("input", create, "etag", before), 412)).contains("stale-preview");
        heldOnTheCluster(AclOperation.READ);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action = 'CHANGE_ACLS' AND cluster_id = ?",
                        Integer.class,
                        cluster))
                .isZero();
    }
}
