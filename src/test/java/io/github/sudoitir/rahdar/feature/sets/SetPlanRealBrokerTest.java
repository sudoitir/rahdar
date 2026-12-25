package io.github.sudoitir.rahdar.feature.sets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.quota.ClientQuotaFilter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.ObjectMapper;

/** A set planned over HTTP against a real cluster, which is as it was afterwards. */
@ExtendWith(AdminAuthenticationExtension.class)
class SetPlanRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");

    private static KafkaContainer kafka;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ObjectMapper json;

    private MockMvc mvc;
    private UUID cluster;
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String name = "sets-" + run;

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
    void register() {
        mvc = webAppContextSetup(webContext).build();
        cluster = ((Attempt.Ok<ClusterDetail>) onceStarted(() -> service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        name,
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
                                null)))))
                .value()
                .id();
    }

    /** A broker that has just started may not know the id of its cluster yet. */
    private static <T> T onceStarted(Callable<T> register) {
        return await().pollInSameThread()
                .atMost(Duration.ofSeconds(60))
                .ignoreException(ConflictException.class)
                .until(register, Objects::nonNull);
    }

    @AfterEach
    void unregister() {
        clusters.deleteById(cluster);
    }

    private ResultActions plan(String document, String values) throws Exception {
        return mvc.perform(post("/api/v1/sets/plan")
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("document", document, "values", values))));
    }

    @Test
    void aPlanSaysWhatWouldChangeAndChangesNothing() throws Exception {
        String there = "there-" + run;
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(there, 1, (short) 1).configs(Map.of("retention.ms", "1000"))))
                    .all()
                    .get();

            plan("""
                    format: 1
                    set: orders
                    clusters: [main]
                    topics:
                      - { cluster: main, name: new-%1$s, partitions: "${partitions}", replicationFactor: 1 }
                      - cluster: main
                        name: %2$s
                        partitions: ${partitions}
                        settings: { retention.ms: null, cleanup.policy: compact }
                      - { cluster: main, name: large-%1$s, partitions: 1, replicationFactor: 3 }
                      - { cluster: main, name: bad-%1$s, settings: { retention.ms: soon } }
                    quotas:
                      - { cluster: main, entity: { user: app-%1$s }, limits: { producer_byte_rate: 1024 } }
                    """.formatted(run, there), """
                    format: 1
                    clusters: { main: { name: %s } }
                    values: { partitions: 3 }
                    """.formatted(name))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.set").value("orders"))
                    .andExpect(jsonPath("$.ready").value(false))
                    .andExpect(jsonPath("$.clusters[0].clusterId").value(cluster.toString()))
                    .andExpect(jsonPath("$.items[0].state").value("CREATE"))
                    .andExpect(jsonPath("$.items[1].state").value("CHANGE"))
                    .andExpect(jsonPath("$.items[1].changes.length()").value(3))
                    .andExpect(jsonPath("$.items[1].changes[0].before").value("1"))
                    .andExpect(jsonPath("$.items[1].changes[0].after").value("3"))
                    .andExpect(jsonPath("$.items[2].state").value("BLOCKED"))
                    .andExpect(jsonPath("$.items[3].state").value("BLOCKED"))
                    .andExpect(jsonPath("$.items[4].state").value("CREATE"))
                    .andExpect(jsonPath("$.items[4].section").value("quotas"))
                    .andExpect(jsonPath("$.counts.blocked").value(2));

            assertThat(admin.listTopics().names().get())
                    .contains(there)
                    .doesNotContain("new-" + run, "large-" + run, "bad-" + run);
            assertThat(admin.describeTopics(List.of(there))
                            .allTopicNames()
                            .get()
                            .get(there)
                            .partitions())
                    .hasSize(1);
            assertThat(admin.describeClientQuotas(ClientQuotaFilter.all())
                            .entities()
                            .get())
                    .isEmpty();
        }
    }

    @Test
    void mistakesComeBackAsOneProblem() throws Exception {
        plan("format: 1\nset: orders\ntopics:\n  - { name: a }\nother: 1\n", "format: 1\n")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.problems[0].line").value(4))
                .andExpect(jsonPath("$.problems[0].entry").value("topic a"))
                .andExpect(jsonPath("$.problems[0].field").value("cluster"))
                .andExpect(jsonPath("$.problems[1].line").value(5));
    }
}
