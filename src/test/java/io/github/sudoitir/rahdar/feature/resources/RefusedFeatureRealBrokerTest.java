package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeStatus;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.ArtemisBrokers;
import io.github.sudoitir.rahdar.support.ArtemisIntegrationTest;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.Registrations;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/**
 * A real broker whose account may change queues and not create a divert (ADR-0294): the refusal changes the diverts'
 * feature and no other, and ends with the grant, by the next success or by a new check.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class RefusedFeatureRealBrokerTest extends PostgresIntegrationTest {

    private static final String DIVERTS = "routing.manage";
    private static final String QUEUES = "subscriptions.manage";
    private static final String PURGE = "messages.purge";

    private static ArtemisBrokers.Broker broker;

    @Autowired
    ClusterService clusterService;

    @Autowired
    QueueLifecycleService queues;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    AuditEventRepository auditEvents;

    @Autowired
    WebApplicationContext webContext;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String address = "REFUSED." + run;
    private MockMvc mvc;
    private UUID clusterId;

    @BeforeAll
    static void startBroker() {
        broker = ArtemisBrokers.withoutDiverts();
    }

    @AfterAll
    static void stopBroker() {
        broker.container().stop();
    }

    @BeforeEach
    void register() {
        ArtemisBrokers.mayCreateDiverts(broker, false);
        mvc = webAppContextSetup(webContext).build();
        var attempt = clusterService.register(Registrations.artemis(
                List.of(broker.jolokiaUrl()),
                "refused-" + run,
                null,
                new RegisterClusterRequest.Credentials(
                        ArtemisIntegrationTest.BROKER_USER, ArtemisIntegrationTest.BROKER_PASSWORD),
                null,
                null,
                null,
                null,
                false));
        clusterId = ((Attempt.Ok<ClusterDetail>) attempt).value().id();
        assertThat(only(queues.createQueue(
                        clusterId,
                        LifecycleFixtures.createQueue(
                                address, address, "anycast", true, null, null, null, null, null, null, null),
                        false)))
                .isEqualTo(NodeStatus.APPLIED);
        awaitState(DIVERTS, "AVAILABLE");
    }

    @AfterEach
    void cleanUp() {
        auditEvents.deleteAll();
        clusters.deleteById(clusterId);
    }

    private static NodeStatus only(Attempt<LifecycleOutcome> attempt) {
        LifecycleOutcome outcome = ((Attempt.Ok<LifecycleOutcome>) attempt).value();
        assertThat(outcome.nodes()).hasSize(1);
        return outcome.nodes().getFirst().status();
    }

    private String createDivert(boolean dryRun) throws Exception {
        String answer = mvc.perform(post("/api/v1/clusters/{id}/artemis/diverts?dryRun=" + dryRun, clusterId)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"d-" + run + "\",\"address\":\"" + address + "\",\"forwardingAddress\":\""
                                + address + ".COPY\"}"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(answer, "$.outcome.nodes[0].status");
    }

    private String features() throws Exception {
        return mvc.perform(get("/api/v1/clusters/{id}/features", clusterId))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private static String stateOf(String features, String id) {
        return stateOf(features, "$", id);
    }

    private static String stateOf(String answer, String features, String id) {
        return JsonPath.<List<String>>read(answer, features + ".entries[?(@.id=='" + id + "')].state")
                .getFirst();
    }

    private void awaitState(String feature, String state) {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(stateOf(features(), feature)).isEqualTo(state));
    }

    @Test
    void aRefusedDivertLeavesTheQueuesAndTheNextSuccessEndsTheRefusal() throws Exception {
        assertThat(createDivert(false)).isEqualTo("FAILED");
        awaitState(DIVERTS, "REFUSED");

        String features = features();
        assertThat(stateOf(features, QUEUES)).isEqualTo("AVAILABLE");
        assertThat(stateOf(features, PURGE)).isEqualTo("AVAILABLE");
        String remedy = JsonPath.<List<String>>read(features, "$.entries[?(@.id=='" + DIVERTS + "')].remedy.snippet")
                .getFirst();
        assertThat(remedy).contains("createDivert").contains("role-access");
        // The preview changes nothing, so it is still there, and the queue can still be deleted.
        assertThat(createDivert(true)).isEqualTo("WOULD_APPLY");
        assertThat(only(queues.deleteQueue(clusterId, address, false, true, true)))
                .isEqualTo(NodeStatus.APPLIED);
        assertThat(stateOf(features(), DIVERTS)).isEqualTo("REFUSED");

        ArtemisBrokers.mayCreateDiverts(broker, true);
        assertThat(createDivert(false)).isEqualTo("APPLIED");

        awaitState(DIVERTS, "AVAILABLE");
    }

    @Test
    void aNewCheckForgetsTheRefusal() throws Exception {
        assertThat(createDivert(false)).isEqualTo("FAILED");
        awaitState(DIVERTS, "REFUSED");

        String checked = mvc.perform(post("/api/v1/clusters/{id}/features/check", clusterId))
                .andReturn()
                .getResponse()
                .getContentAsString();

        // Another write has succeeded, so nothing is known against it until it is tried again.
        assertThat(JsonPath.<Boolean>read(checked, "$.answered")).isTrue();
        assertThat(stateOf(checked, "$.features", DIVERTS)).isEqualTo("AVAILABLE");
        assertThat(createDivert(false)).isEqualTo("FAILED");
        awaitState(DIVERTS, "REFUSED");
    }
}
