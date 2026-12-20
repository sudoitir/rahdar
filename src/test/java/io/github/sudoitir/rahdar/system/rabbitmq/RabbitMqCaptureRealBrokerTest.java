package io.github.sudoitir.rahdar.system.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.feature.sql.BrokerQueryExecutor;
import io.github.sudoitir.rahdar.feature.sql.CaptureMode;
import io.github.sudoitir.rahdar.feature.sql.CaptureReconciler;
import io.github.sudoitir.rahdar.feature.sql.IndexQueryExecutor;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService;
import io.github.sudoitir.rahdar.feature.sql.QueryAst;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan;
import io.github.sudoitir.rahdar.feature.sql.QueryPlanner;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.NodeOutcome;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.SqlQueryParser;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageCaptureNodeRepository;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionRepository;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.ClusterSearch;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.WebApplicationContext;

/**
 * Capture of a RabbitMQ quorum queue against a real broker (ADR-0273): a stream bound the way the queue is receives
 * what is published through its exchanges, the search finds it, and a publish straight to the queue through the default
 * exchange is neither captured nor claimed to be.
 */
@ExtendWith(AdminAuthenticationExtension.class)
@TestPropertySource(properties = {"rahdar.capture.reconcile-interval=1h", "rahdar.capture.flush-interval=200ms"})
class RabbitMqCaptureRealBrokerTest extends PostgresIntegrationTest {

    private static RabbitMqBrokers rabbit;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ClusterDirectory directory;

    @Autowired
    MessageIndexService indexes;

    @Autowired
    CaptureReconciler reconciler;

    @Autowired
    QueueSnapshotUpsert snapshots;

    @Autowired
    SqlQueryParser parser;

    @Autowired
    QueryPlanner planner;

    @Autowired
    BrokerQueryExecutor brokers;

    @Autowired
    IndexQueryExecutor indexExecutor;

    @Autowired
    MessageCaptureNodeRepository captureNodes;

    @Autowired
    MessageIndexSubscriptionRepository subscriptionRepository;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String vhost = "cap-" + run;
    private final String queue = "orders-" + run;
    private final String exchange = "events-" + run;
    private final String path = vhost + "/" + queue;
    private UUID cluster;
    private UUID subscription;

    @BeforeAll
    static void startRabbit() {
        rabbit = new RabbitMqBrokers().start();
    }

    @AfterAll
    static void stopRabbit() {
        rabbit.close();
    }

    @BeforeEach
    void register() throws Exception {
        rabbit.vhost(vhost);
        rabbit.exchange(vhost, exchange, "topic");
        rabbit.queue(vhost, queue, "quorum");
        rabbit.bind(vhost, exchange, queue, "order.#");
        MockHttpServletResponse created = webAppContextSetup(webContext)
                .build()
                .perform(post("/api/v1/clusters")
                        .contentType(APPLICATION_JSON)
                        .content("{\"system\":\"rabbitmq\",\"name\":\"rmq-cap-" + run
                                + "\",\"connection\":{\"system\":\"rabbitmq\",\"managementUrls\":[\""
                                + rabbit.managementUrl() + "\"],\"amqpEndpoints\":[\"" + rabbit.amqpEndpoint()
                                + "\"],\"credentials\":{\"username\":\"" + RabbitMqBrokers.USER
                                + "\",\"password\":\"" + RabbitMqBrokers.PASSWORD + "\"}}}"))
                .andReturn()
                .getResponse();
        assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
        cluster = UUID.fromString(JsonPath.read(created.getContentAsString(), "$.id"));
        // The scrape does not run in tests, and capture resolves its queues from the snapshot.
        snapshots.upsertBatch(List.of(new QueueRow(
                cluster,
                directory.nodes(cluster).getFirst().getId(),
                null,
                path,
                null,
                true,
                0L,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                "rabbitmq.quorum-queue",
                Map.of())));
    }

    @AfterEach
    void unregister() {
        if (subscription != null) {
            indexes.delete(cluster, subscription);
            reconciler.reconcileNow(cluster);
        }
        clusters.deleteById(cluster);
    }

    private void arm() {
        subscription = indexes.create(
                        cluster,
                        new MessageIndexService.Spec(
                                queue, null, 1, null, CaptureMode.CAPTURE, 1000L, null, null, null, null))
                .entity()
                .getId();
        reconciler.reconcileNow(cluster);
    }

    private void armAndExpectActive() {
        arm();
        assertThat(captureNodes.findBySubscriptionId(subscription))
                .as("the capture is armed on the node that captures for the cluster")
                .isNotEmpty()
                .allSatisfy(node -> assertThat(node.getCaptureState().name() + ": " + node.getCaptureDetail())
                        .startsWith("ACTIVE"));
    }

    private List<Row> search() {
        List<Row> rows = new CopyOnWriteArrayList<>();
        QueryPlan plan = new ClusterSearch(parser, planner, brokers, indexExecutor)
                .run(cluster, "SELECT * FROM \"" + path + "\"", new BrokerQueryExecutor.Sink() {
                    @Override
                    public void row(Row row) {
                        rows.add(row);
                    }

                    @Override
                    public void nodeFinished(NodeOutcome outcome) {
                        // The rows are what this test reads.
                    }

                    @Override
                    public boolean isCancelled() {
                        return false;
                    }
                })
                .plan();
        assertThat(plan.resolvedSource()).isEqualTo(QueryAst.Source.INDEX);
        return rows;
    }

    @Test
    void aPublishThroughTheExchangeIsCapturedAndFoundAndADefaultExchangePublishIsNot() throws Exception {
        armAndExpectActive();
        rabbit.publishTo(vhost, exchange, "order.created", 3);
        rabbit.publish(vhost, queue, 2);

        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> {
                    reconciler.reconcileNow(cluster);
                    assertThat(search())
                            .extracting(Row::body)
                            .containsExactlyInAnyOrder("routed-0", "routed-1", "routed-2");
                });
        QueryPlan plan = plan();
        assertThat(plan.notices())
                .anySatisfy(notice -> assertThat(notice.kind().name()).isEqualTo("DEFAULT_EXCHANGE"));
        // One log serves the whole cluster, so the offset is kept on the subscription (the node holds none).
        assertThat(subscriptionRepository.findById(subscription).orElseThrow().getReadOffset())
                .isNotNull();
    }

    @Test
    void aBindingAddedLaterIsFollowedOnTheNextPass() throws Exception {
        armAndExpectActive();
        String other = "audit-" + run;
        rabbit.exchange(vhost, other, "direct");
        rabbit.bind(vhost, other, queue, "invoice");

        reconciler.reconcileNow(cluster);
        rabbit.publishTo(vhost, other, "invoice", 1);

        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> {
                    reconciler.reconcileNow(cluster);
                    assertThat(search()).extracting(Row::body).contains("routed-0");
                });
    }

    @Test
    void aUserWhoseReadPermissionMatchesTheStreamRefusesTheCapture() {
        rabbit.user("peeker-" + run);
        rabbit.permit(vhost, "peeker-" + run, ".*", ".*", ".*");

        arm();

        assertThat(captureNodes.findBySubscriptionId(subscription)).allSatisfy(node -> {
            assertThat(node.getCaptureState().name()).isEqualTo("FAILED");
            assertThat(node.getCaptureDetail()).contains("peeker-" + run);
        });
    }

    private QueryPlan plan() {
        return planner.plan(cluster, parser.parse("SELECT * FROM \"" + path + "\""));
    }
}
