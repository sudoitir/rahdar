package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.sudoitir.rahdar.feature.sql.BrokerQueryExecutor;
import io.github.sudoitir.rahdar.feature.sql.CaptureMode;
import io.github.sudoitir.rahdar.feature.sql.CaptureReconciler;
import io.github.sudoitir.rahdar.feature.sql.IndexQueryExecutor;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService;
import io.github.sudoitir.rahdar.feature.sql.QueryAst;
import io.github.sudoitir.rahdar.feature.sql.QueryPlanner;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.NodeOutcome;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.SqlQueryParser;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageCaptureNodeRepository;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqNode;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.ActiveMqConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.ClusterSearch;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import jakarta.jms.Connection;
import jakarta.jms.MessageConsumer;
import jakarta.jms.Session;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.activemq.ActiveMQConnectionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/**
 * Capture of an ActiveMQ Classic queue against real brokers (ADR-0274): on a broker that mirrors its queues, messages
 * an application consumed at once are found by search; on one that does not, capture is refused with the
 * configuration that turns mirroring on.
 */
@ExtendWith(AdminAuthenticationExtension.class)
@TestPropertySource(properties = {"rahdar.capture.reconcile-interval=1h", "rahdar.capture.flush-interval=200ms"})
class ActiveMqCaptureRealBrokerTest extends PostgresIntegrationTest {

    private static final String CONF = "/opt/apache-activemq/conf/";
    private static final int OPENWIRE = 61616;
    private static final int CONSOLE = 8161;

    private static GenericContainer<?> mirrored;
    private static GenericContainer<?> plain;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ClusterDirectory directory;

    @Autowired
    QueueSnapshotUpsert snapshots;

    @Autowired
    MessageIndexService indexes;

    @Autowired
    CaptureReconciler reconciler;

    @Autowired
    MessageCaptureNodeRepository captureNodes;

    @Autowired
    SqlQueryParser parser;

    @Autowired
    QueryPlanner planner;

    @Autowired
    BrokerQueryExecutor brokers;

    @Autowired
    IndexQueryExecutor indexExecutor;

    private final String run = "amq-cap-" + UUID.randomUUID().toString().substring(0, 8);
    private UUID cluster;
    private UUID subscription;

    @BeforeAll
    static void startBrokers() {
        mirrored = broker("activemq-mirrored.xml");
        plain = broker("activemq.xml");
    }

    @AfterAll
    static void stopBrokers() {
        mirrored.stop();
        plain.stop();
    }

    private static GenericContainer<?> broker(String config) {
        GenericContainer<?> container = new GenericContainer<>(
                        System.getProperty("activemq.image", "apache/activemq:6.4.0"))
                .withExposedPorts(OPENWIRE, CONSOLE)
                .withCopyFileToContainer(readable(config), CONF + "activemq.xml")
                .withCopyFileToContainer(readable("users.properties"), CONF + "users.properties")
                .withCopyFileToContainer(readable("groups.properties"), CONF + "groups.properties")
                .withCopyFileToContainer(readable("jolokia-access.xml"), CONF + "jolokia-access.xml")
                .withCopyFileToContainer(readable("jetty-security.xml"), CONF + "jetty/jetty-security.xml")
                .waitingFor(Wait.forHttp("/api/jolokia/")
                        .forPort(CONSOLE)
                        .forStatusCode(401)
                        .withStartupTimeout(Duration.ofMinutes(2)));
        container.start();
        return container;
    }

    private static MountableFile readable(String name) {
        return MountableFile.forClasspathResource("activemq-it/" + name, 0644);
    }

    @AfterEach
    void cleanUp() {
        if (subscription != null) {
            indexes.delete(cluster, subscription);
            reconciler.reconcileNow(cluster);
        }
        clusters.deleteById(cluster);
    }

    private void register(GenericContainer<?> broker) {
        String host = broker.getHost();
        cluster = ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        "activemq",
                        run,
                        null,
                        null,
                        false,
                        new ActiveMqConnection(
                                "activemq",
                                List.of(new ActiveMqNode(
                                        "primary",
                                        "tcp://" + host + ":" + broker.getMappedPort(OPENWIRE),
                                        "http://" + host + ":" + broker.getMappedPort(CONSOLE) + "/api/jolokia",
                                        null)),
                                new ActiveMqCredentials("admin", "admin"),
                                null,
                                null))))
                .value()
                .id();
    }

    private ActiveMQConnectionFactory factory(GenericContainer<?> broker) {
        return new ActiveMQConnectionFactory("tcp://" + broker.getHost() + ":" + broker.getMappedPort(OPENWIRE));
    }

    /** A queue exists on a broker once something has used it; mirroring creates the topic with it. */
    private void publish(GenericContainer<?> broker, String queue, int count, boolean consume) throws Exception {
        try (Connection connection = factory(broker).createConnection("admin", "admin")) {
            connection.start();
            Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
            MessageConsumer consumer = consume ? session.createConsumer(session.createQueue(queue)) : null;
            var producer = session.createProducer(session.createQueue(queue));
            for (int i = 0; i < count; i++) {
                producer.send(session.createTextMessage("order-" + i));
            }
            for (int i = 0; consumer != null && i < count; i++) {
                assertThat(consumer.receive(10_000))
                        .as("the application consumed it")
                        .isNotNull();
            }
        }
    }

    /** The scrape does not run in tests, and capture resolves its queues from the snapshot. */
    private void scraped(String queue) {
        snapshots.upsertBatch(List.of(new QueueRow(
                cluster,
                directory.nodes(cluster).getFirst().getId(),
                queue,
                queue,
                "ANYCAST",
                true,
                0L,
                0,
                0,
                0,
                0,
                0,
                0,
                false,
                "activemq.queue",
                Map.of())));
    }

    private void arm(String queue) {
        subscription = indexes.create(
                        cluster,
                        new MessageIndexService.Spec(
                                queue, null, 1, null, CaptureMode.CAPTURE, 1000L, null, null, null, null))
                .entity()
                .getId();
        reconciler.reconcileNow(cluster);
    }

    private List<Row> search(String queue) {
        List<Row> rows = new CopyOnWriteArrayList<>();
        var executed = new ClusterSearch(parser, planner, brokers, indexExecutor)
                .run(cluster, "SELECT * FROM \"" + queue + "\"", new BrokerQueryExecutor.Sink() {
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
                });
        assertThat(executed.plan().resolvedSource()).isEqualTo(QueryAst.Source.INDEX);
        return rows;
    }

    @Test
    void messagesTheApplicationConsumedAtOnceAreFoundByTheSearch() throws Exception {
        register(mirrored);
        String queue = run + ".orders";
        publish(mirrored, queue, 1, true);
        scraped(queue);
        arm(queue);
        assertThat(captureNodes.findBySubscriptionId(subscription))
                .isNotEmpty()
                .allSatisfy(node -> assertThat(node.getCaptureState().name() + ": " + node.getCaptureDetail())
                        .startsWith("ACTIVE"));

        publish(mirrored, queue, 4, true);

        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> {
                    reconciler.reconcileNow(cluster);
                    assertThat(search(queue))
                            .extracting(Row::body)
                            .contains("order-0", "order-1", "order-2", "order-3");
                });
    }

    @Test
    void aBrokerThatDoesNotMirrorIsRefusedWithTheConfigurationThatTurnsMirroringOn() throws Exception {
        register(plain);
        String queue = run + ".orders";
        publish(plain, queue, 1, false);
        scraped(queue);

        arm(queue);

        assertThat(captureNodes.findBySubscriptionId(subscription)).isNotEmpty().allSatisfy(node -> {
            assertThat(node.getCaptureState().name()).isEqualTo("FAILED");
            assertThat(node.getCaptureDetail()).contains("does not mirror " + queue);
        });
    }
}
