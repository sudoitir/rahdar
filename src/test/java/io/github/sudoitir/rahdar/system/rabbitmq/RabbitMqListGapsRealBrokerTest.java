package io.github.sudoitir.rahdar.system.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.feature.resources.mcp.ResourcesMcpReadTools;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService.Cause;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.rabbitmq.mcp.RabbitMqMcpReadTools;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.api.ThrowingConsumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * RabbitMQ leaves out of its lists what is in a virtual host the account has no permission on, though a monitoring
 * account sees the host's name. The lists name those hosts, with the grant, and say nothing of the kind to an account that
 * enters them all (ADR-0304).
 */
@ExtendWith(AdminAuthenticationExtension.class)
class RabbitMqListGapsRealBrokerTest extends PostgresIntegrationTest {

    private static final List<String> CUT = List.of(
            "subscriptions",
            "destinations",
            "rabbitmq/bindings",
            "rabbitmq/policies",
            "rabbitmq/shovels",
            "rabbitmq/federation-links",
            "consumer-health");
    /** Not cut by virtual host for a monitoring account. The consumers are not either, but the shovel here has one. */
    private static final List<String> WHOLE = List.of("connections", "channels");

    private static RabbitMqBrokers rabbit;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterFeatureService features;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    RabbitMqListVisibility visibility;

    @Autowired
    ResourcesMcpReadTools resourceTools;

    @Autowired
    RabbitMqMcpReadTools rabbitTools;

    private MockMvc mvc;
    private UUID cluster;
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String account = "mon-" + run;
    private final String orders = "orders-" + run;
    /** A name a careless command would break on, and one with nothing in it. */
    private final String odd = "it's a " + run;

    @BeforeAll
    static void startRabbit() {
        rabbit = new RabbitMqBrokers().start();
    }

    @AfterAll
    static void stopRabbit() {
        rabbit.close();
    }

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).build();
        rabbit.vhost(orders);
        rabbit.vhost(odd);
        rabbit.queue(orders, "created", "classic");
        rabbit.exchange(orders, "events", "topic");
        rabbit.bind(orders, "events", "created", "k");
        rabbit.call(
                "PUT", "/api/policies/" + orders + "/limit", "{\"pattern\":\".*\",\"definition\":{\"max-length\":9}}");
        rabbit.call(
                "PUT",
                "/api/parameters/shovel/" + orders + "/move",
                "{\"value\":{\"src-uri\":\"amqp://\",\"src-queue\":\"created\",\"dest-uri\":\"amqp://\",\"dest-queue\":\"kept\"}}");
        // Shovel definitions take the policymaker tag, whatever the virtual host.
        rabbit.tags(account, "monitoring,policymaker");
    }

    @AfterEach
    void cleanUp() {
        if (cluster != null) {
            clusters.deleteById(cluster);
        }
        for (String host : List.of(orders, odd)) {
            rabbit.call("DELETE", "/api/vhosts/" + RabbitMqBrokers.encode(host), null);
        }
        rabbit.call("DELETE", "/api/users/" + account, null);
    }

    private void register(String user, String password) throws Exception {
        var created = mvc.perform(post("/api/v1/clusters")
                        .contentType(APPLICATION_JSON)
                        .content("{\"system\":\"rabbitmq\",\"name\":\"rmq-gaps-" + run
                                + "\",\"connection\":{\"system\":\"rabbitmq\",\"managementUrls\":[\""
                                + rabbit.managementUrl() + "\"],\"credentials\":{\"username\":\"" + user
                                + "\",\"password\":\"" + password + "\"}}}"))
                .andReturn()
                .getResponse();
        assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
        cluster = UUID.fromString(JsonPath.read(created.getContentAsString(), "$.id"));
    }

    private String read(String path) throws Exception {
        var response = mvc.perform(get("/api/v1/" + path)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return response.getContentAsString();
    }

    private String list(String path) throws Exception {
        return read("clusters/" + cluster + "/" + path);
    }

    private static List<String> reasons(String json) {
        return JsonPath.read(json, "$..gaps[*].reason");
    }

    /** Asks the cluster now, as a check does; one that is under way already may have asked before the last change. */
    private void assessedUntil(String path, ThrowingConsumer<String> expected) {
        await().pollInSameThread().atMost(Duration.ofSeconds(40)).untilAsserted(() -> {
            features.assess(cluster, Cause.EVENT);
            assertThat(list(path)).satisfies(expected);
        });
    }

    /** The queues of a virtual host in the list of virtual hosts; null when they are not known. */
    private static Object queuesOf(String vhosts, String name) {
        return JsonPath.<List<Object>>read(vhosts, "$.data[?(@.name==\"" + name + "\")].queues")
                .getFirst();
    }

    @Test
    void anAccountWithoutPermissionsIsToldWhichVirtualHostsAreHiddenUntilItRunsTheCommands() throws Exception {
        register(account, "x");
        String hidden = "3 virtual hosts are hidden from this account: /, " + odd + ", " + orders;

        assessedUntil("destinations", exchanges -> {
            assertThat(JsonPath.<List<String>>read(exchanges, "$.data[*].name")).isEmpty();
            assertThat(reasons(exchanges)).containsExactly(hidden);
            assertThat(JsonPath.<Boolean>read(exchanges, "$.gaps[0].certain")).isTrue();
        });
        for (String path : CUT) {
            assertThat(JsonPath.<List<Object>>read(list(path), "$.data"))
                    .as(path)
                    .isEmpty();
            assertThat(reasons(list(path))).as(path).containsExactly(hidden);
        }
        assertThat(reasons(read("subscriptions?cluster=" + cluster))).contains("rmq-gaps-" + run + ": " + hidden);
        for (String path : WHOLE) {
            assertThat(list(path)).as(path).doesNotContain("\"gaps\"");
        }

        String vhosts = list("rabbitmq/vhosts");
        assertThat(JsonPath.<List<String>>read(vhosts, "$.data[*].name")).contains("/", orders, odd);
        assertThat(queuesOf(vhosts, orders)).isNull();
        assertThat(queuesOf(vhosts, odd)).isNull();
        assertThat(reasons(vhosts))
                .containsExactly("This account may not see what 3 virtual hosts hold: /, " + odd + ", " + orders);

        // Narrowed to one of them RabbitMQ refuses, as absent or as not allowed, and the list says which it is.
        for (String path : List.of("bindings", "policies", "shovels", "federation-links")) {
            assertThat(reasons(list("rabbitmq/" + path + "?vhost=" + orders)))
                    .as(path)
                    .containsExactly("1 virtual host is hidden from this account: " + orders);
        }
        assertThat(JsonPath.<String>read(list("rabbitmq/bindings?vhost=" + orders), "$.gaps[0].snippet"))
                .isEqualTo("rabbitmqctl set_permissions -p '" + orders + "' <account> '^$' '^$' '^$'");
        var refused = mvc.perform(delete("/api/v1/clusters/" + cluster + "/rabbitmq/vhosts/" + orders + ":preview"))
                .andReturn()
                .getResponse();
        assertThat(refused.getStatus()).isEqualTo(422);
        assertThat(refused.getContentAsString())
                .contains("broker-not-authorized", "may not see what virtual host " + orders + " holds")
                .contains("administrator tag");

        // Made since the last look: its queues are not known either.
        String late = "late-" + run;
        rabbit.vhost(late);
        try {
            rabbit.queue(late, "q", "classic");
            assertThat(queuesOf(list("rabbitmq/vhosts"), late)).isNull();
        } finally {
            rabbit.call("DELETE", "/api/vhosts/" + late, null);
        }
        assertThat(JsonPath.<Boolean>read(list("rabbitmq/shovels?vhost=" + orders), "$.available"))
                .isTrue();

        JsonMapper json = JsonMapper.builder().build();
        for (String kind : List.of("destination", "subscription")) {
            assertThat(json.writeValueAsString(resourceTools
                            .listResources(cluster.toString(), kind, null, null, null)
                            .structuredContent()))
                    .contains(hidden, "set_permissions");
        }
        assertThat(json.writeValueAsString(rabbitTools
                        .rabbitmqListVhosts(cluster.toString(), null, null)
                        .structuredContent()))
                .contains("may not see what 3 virtual hosts hold");
        assertThat(json.writeValueAsString(rabbitTools
                        .rabbitmqListShovels(cluster.toString(), null, null, null, null)
                        .structuredContent()))
                .contains(hidden);

        // Every command as it is given, but for the account's name. It is the whole grant.
        String commands = JsonPath.<String>read(list("destinations"), "$.gaps[0].snippet");
        assertThat(commands.lines()).hasSize(3);
        rabbit.shell(commands.replace("<account>", account));

        assessedUntil("destinations", exchanges -> {
            assertThat(JsonPath.<List<String>>read(exchanges, "$.data[*].name")).contains("events");
            assertThat(exchanges).doesNotContain("\"gaps\"");
        });
        for (String path : CUT) {
            assertThat(list(path)).as(path).doesNotContain("\"gaps\"");
        }
        assertThat(JsonPath.<List<Object>>read(list("rabbitmq/bindings"), "$.data"))
                .hasSize(1);
        assertThat(JsonPath.<List<Object>>read(list("rabbitmq/policies"), "$.data"))
                .hasSize(1);
        assertThat(JsonPath.<List<Object>>read(list("rabbitmq/shovels"), "$.data"))
                .hasSize(1);
        String now = list("rabbitmq/vhosts");
        assertThat(now).doesNotContain("\"gaps\"");
        assertThat(((Number) queuesOf(now, orders)).longValue()).isPositive();
        // An empty one that the account enters has none, which is known.
        assertThat(((Number) queuesOf(now, odd)).longValue()).isZero();
    }

    @Test
    void aReaderWhoMayNotSeeTheClustersSettingsLearnsNoNameAndNoCommand() throws Exception {
        register(account, "x");
        assessedUntil(
                "destinations", exchanges -> assertThat(reasons(exchanges)).isNotEmpty());

        RahdarPrincipal reader = new RahdarPrincipal(
                null,
                "reader",
                Set.of(new Grant(
                        Grant.ScopeType.GLOBAL, null, Set.of("destination:read", "subscription:read", "policy:read"))),
                false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(reader, null, reader.getAuthorities()));

        List<String> paths = new ArrayList<>(CUT);
        paths.add("rabbitmq/bindings?vhost=" + orders);
        for (String path : paths) {
            assertThat(list(path))
                    .as(path)
                    .contains("This list may be incomplete")
                    .doesNotContain(odd)
                    .doesNotContain("virtual host")
                    .doesNotContain("rabbitmqctl");
        }
        assertThat(read("subscriptions?cluster=" + cluster))
                .contains("rmq-gaps-" + run + ": This list may be incomplete")
                .doesNotContain(odd);
    }

    /** The administrator enters every virtual host without a permission on it, also while some are made and deleted. */
    @Test
    void anAdministratorIsNeverTold() throws Exception {
        rabbit.call("DELETE", "/api/permissions/" + orders + "/" + RabbitMqBrokers.USER, null);
        register(RabbitMqBrokers.USER, RabbitMqBrokers.PASSWORD);
        AtomicBoolean done = new AtomicBoolean();
        Thread churn = Thread.ofVirtual().start(() -> {
            for (int i = 0; !done.get(); i++) {
                rabbit.vhost("churn-" + run + "-" + i);
                rabbit.call("DELETE", "/api/vhosts/churn-" + run + "-" + i, null);
            }
        });
        int answered = 0;
        try {
            for (int i = 0; answered < 15 && i < 60; i++) {
                try {
                    assertThat(visibility.find(cluster).hidden())
                            .as("look " + i)
                            .isEmpty();
                    answered++;
                } catch (IllegalArgumentException e) {
                    // RabbitMQ 3.13 lists a virtual host that is being deleted without its name, which the driver does
                    // not read. Such a look says nothing, and the last answer stands.
                    assertThat(e).hasMessage("A path segment cannot be empty");
                }
            }
        } finally {
            done.set(true);
            churn.join();
        }
        assertThat(answered).isEqualTo(15);

        features.assess(cluster, Cause.EVENT);
        for (String path : CUT) {
            assertThat(list(path)).as(path).doesNotContain("\"gaps\"");
        }
        assertThat(list("consumers")).doesNotContain("\"gaps\"");
        String vhosts = list("rabbitmq/vhosts");
        assertThat(vhosts).doesNotContain("\"gaps\"");
        assertThat(((Number) queuesOf(vhosts, odd)).longValue()).isZero();
    }
}
