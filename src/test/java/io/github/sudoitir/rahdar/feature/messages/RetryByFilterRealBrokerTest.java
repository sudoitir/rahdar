package io.github.sudoitir.rahdar.feature.messages;

import static io.github.sudoitir.rahdar.support.SignedInSession.authentication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.ArtemisIntegrationTest;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.Registrations;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNode;
import io.github.sudoitir.rahdar.system.artemis.QueueLifecycleOperations;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A retry by filter on a real Artemis sends back the messages that match, and leaves the others where they are. */
@ExtendWith(AdminAuthenticationExtension.class)
class RetryByFilterRealBrokerTest extends PostgresIntegrationTest {

    /** One full page of 200, and a part of the next. */
    private static final int EUROPE = 207;

    private static final UUID ME = UUID.randomUUID();

    private final JsonMapper json = new JsonMapper();
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String queue = "retry." + run;

    @Autowired
    QueueLifecycleOperations queueOps;

    @Autowired
    BrokerConnections connections;

    @Autowired
    ClusterService clusterService;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    AuditEventRepository auditEvents;

    @Autowired
    WebApplicationContext webContext;

    private MockMvc mvc;
    private UUID clusterId;
    private ArtemisNode client;
    private String broker;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).apply(springSecurity()).build();
        var attempt = clusterService.register(Registrations.artemis(
                List.of(ArtemisIntegrationTest.jolokiaUrl()),
                "retry-real-" + run,
                null,
                new RegisterClusterRequest.Credentials(
                        ArtemisIntegrationTest.BROKER_USER, ArtemisIntegrationTest.BROKER_PASSWORD),
                null,
                null,
                null,
                null,
                false));
        if (!(attempt instanceof Attempt.Ok<ClusterDetail> ok)) {
            throw new IllegalStateException("could not register the container broker: " + attempt);
        }
        clusterId = ok.value().id();
        client = ArtemisIntegrationTest.jolokiaClient(ArtemisIntegrationTest.jolokiaUrl());
        broker = client.resolveBrokerObjectName();
        queueOps.createAddress(client, broker, queue, "ANYCAST");
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("name", queue);
        config.put("address", queue);
        config.put("routing-type", "ANYCAST");
        config.put("durable", true);
        queueOps.createQueue(client, broker, config);
    }

    @AfterEach
    void cleanUp() {
        try {
            queueOps.destroyQueue(client, broker, queue, true);
            queueOps.deleteAddress(client, broker, queue);
        } catch (RuntimeException _) {
            // already gone
        }
        auditEvents.deleteAll();
        clusters.deleteById(clusterId);
    }

    private UsernamePasswordAuthenticationToken admin() {
        RahdarPrincipal principal = new RahdarPrincipal(
                ME, "admin", Set.of(new Grant(Grant.ScopeType.GLOBAL, null, Set.of(Permissions.WILDCARD))), false);
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    /** The queue's id goes in as a URI variable, so it is encoded into the path the way a browser does. */
    private static final String MESSAGES = "/api/v1/clusters/{cluster}/resources/artemis.queue/{queue}/messages";

    /** The queue's id without its kind, which the route takes as one segment, to be encoded once more. */
    private String segment() {
        String id = ResourceId.of("artemis.queue", queue).format();
        return id.substring(id.indexOf('/') + 1);
    }

    private JsonNode ok(RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus())
                .as("%s %s %s", response.getErrorMessage(), response.getHeaderNames(), response.getContentAsString())
                .isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode call(int status, RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private RequestBuilder type(String type, String step, Map<String, Object> body) {
        return post("/api/v1/operations/types/{type}/{step}", type, step)
                .with(csrf())
                .with(authentication(admin()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body));
    }

    private int count(String subscription, String filter) throws Exception {
        return ok(type("message.delete", "preview", Map.of("input", matching(subscription, filter))))
                .path("effect")
                .path("count")
                .asInt();
    }

    private Map<String, Object> matching(String subscription, String filter) {
        return Map.of(
                "clusterId",
                clusterId.toString(),
                "kind",
                "artemis.queue",
                "subscription",
                subscription,
                "filter",
                filter);
    }

    /** More than one page of matches: the last page is not full, and every match must still be found. */
    @Test
    void onlyTheMessagesThatMatchGoBackAndNoMoreThanWasAgreed() throws Exception {
        String ours = "run = '" + run + "'";
        String eu = ours + " AND region = 'eu'";
        for (int i = 0; i < EUROPE + 1; i++) {
            ok(post(MESSAGES, clusterId, segment())
                    .with(csrf())
                    .with(authentication(admin()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of(
                            "kind",
                            "TEXT",
                            "durable",
                            true,
                            "body",
                            "order",
                            "properties",
                            Map.of("run", run, "region", i < EUROPE ? "eu" : "us")))));
        }
        await().atMost(Duration.ofSeconds(20)).until(() -> count(queue, ours) == EUROPE + 1);
        Map<String, Object> all = matching(queue, ours);
        String expire = ok(type("message.expire", "preview", Map.of("input", all)))
                .path("etag")
                .asString();
        ok(type("message.expire", "run", Map.of("input", all, "etag", expire)));
        await().atMost(Duration.ofSeconds(20)).until(() -> count("ExpiryQueue", ours) == EUROPE + 1);

        Map<String, Object> europe = matching("ExpiryQueue", eu);
        JsonNode plan = ok(type("message.retry", "preview", Map.of("input", europe)));
        assertThat(plan.path("effect").path("count").asInt()).isEqualTo(EUROPE);
        String etag = plan.path("etag").asString();

        JsonNode refused =
                call(412, type("message.retry", "run", Map.of("input", europe, "etag", etag, "atMost", EUROPE - 1)));
        assertThat(refused.path("type").asString()).endsWith("stale-preview");
        assertThat(count(queue, ours)).isZero();

        JsonNode done = ok(type("message.retry", "run", Map.of("input", europe, "etag", etag, "atMost", EUROPE)));
        assertThat(done.toString()).contains("SUCCEEDED");
        await().atMost(Duration.ofSeconds(20)).until(() -> count(queue, eu) == EUROPE);
        assertThat(count("ExpiryQueue", ours)).isEqualTo(1);
    }
}
