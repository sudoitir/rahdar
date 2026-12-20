package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.sudoitir.rahdar.feature.sql.BrokerQueryExecutor;
import io.github.sudoitir.rahdar.feature.sql.IndexQueryExecutor;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan;
import io.github.sudoitir.rahdar.feature.sql.QueryPlanner;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.SqlQueryParser;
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
import jakarta.jms.MessageProducer;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/**
 * The search on an ActiveMQ Classic cluster against a real broker: a selector is pushed to the broker, and a queue
 * deeper than one browse returns is read through its first window with a notice that says so and what to do.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class ActiveMqSqlRealBrokerTest extends PostgresIntegrationTest {

    private static final String CONF = "/opt/apache-activemq/conf/";
    private static final int OPENWIRE = 61616;
    private static final int CONSOLE = 8161;

    private static GenericContainer<?> broker;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ClusterDirectory directory;

    @Autowired
    QueueSnapshotUpsert snapshots;

    @Autowired
    SqlQueryParser parser;

    @Autowired
    QueryPlanner planner;

    @Autowired
    BrokerQueryExecutor brokers;

    @Autowired
    IndexQueryExecutor indexes;

    private final String run = "amq-sql-" + UUID.randomUUID().toString().substring(0, 8);
    private UUID cluster;

    @BeforeAll
    static void startBroker() {
        broker = new GenericContainer<>(System.getProperty("activemq.image", "apache/activemq:6.4.0"))
                .withExposedPorts(OPENWIRE, CONSOLE)
                .withCopyFileToContainer(readable("activemq.xml"), CONF + "activemq.xml")
                .withCopyFileToContainer(readable("users.properties"), CONF + "users.properties")
                .withCopyFileToContainer(readable("groups.properties"), CONF + "groups.properties")
                .withCopyFileToContainer(readable("jolokia-access.xml"), CONF + "jolokia-access.xml")
                .withCopyFileToContainer(readable("jetty-security.xml"), CONF + "jetty/jetty-security.xml")
                .waitingFor(Wait.forHttp("/api/jolokia/")
                        .forPort(CONSOLE)
                        .forStatusCode(401)
                        .withStartupTimeout(Duration.ofMinutes(2)));
        broker.start();
    }

    @AfterAll
    static void stopBroker() {
        broker.stop();
    }

    @AfterEach
    void removeTheCluster() {
        clusters.deleteById(cluster);
    }

    private static MountableFile readable(String name) {
        return MountableFile.forClasspathResource("activemq-it/" + name, 0644);
    }

    private void register() {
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

    private void publish(String queue, int count) throws Exception {
        var factory = new ActiveMQConnectionFactory("tcp://" + broker.getHost() + ":" + broker.getMappedPort(OPENWIRE));
        try (Connection connection = factory.createConnection("admin", "admin")) {
            connection.start();
            Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
            MessageProducer producer = session.createProducer(session.createQueue(queue));
            for (int i = 0; i < count; i++) {
                var message = session.createTextMessage("order-" + i);
                message.setStringProperty("kind", i % 2 == 0 ? "even" : "odd");
                producer.send(message);
            }
        }
    }

    /** The scrape does not run in tests, and a search resolves its queues from the snapshot. */
    private void scraped(String queue, long depth) {
        snapshots.upsertBatch(List.of(new QueueRow(
                cluster,
                directory.nodes(cluster).getFirst().getId(),
                queue,
                queue,
                "ANYCAST",
                true,
                depth,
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

    private ClusterSearch.Executed run(String sql, List<Row> rows) {
        return search().run(cluster, sql, new BrokerQueryExecutor.Sink() {
            @Override
            public void row(Row row) {
                rows.add(row);
            }

            @Override
            public void nodeFinished(io.github.sudoitir.rahdar.feature.sql.QueryResult.NodeOutcome outcome) {
                // The rows and the plan are what this test reads.
            }

            @Override
            public boolean isCancelled() {
                return false;
            }
        });
    }

    @Test
    void aSelectorIsPushedToTheBrokerSoOnlyMatchingMessagesAreReturned() throws Exception {
        register();
        String queue = run + ".small";
        publish(queue, 10);
        scraped(queue, 10);

        List<Row> rows = new CopyOnWriteArrayList<>();
        ClusterSearch.Executed executed = await().pollInSameThread()
                .atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(500))
                .ignoreExceptions()
                .until(
                        () -> {
                            rows.clear();
                            return run("SELECT * FROM \"" + queue + "\" WHERE props.kind = 'even'", rows);
                        },
                        done -> rows.size() > 0);

        assertThat(executed.plan().selector()).contains("kind");
        assertThat(executed.plan().pushedDown()).isNotEmpty();
        assertThat(rows)
                .hasSize(5)
                .allSatisfy(row -> assertThat(row.properties()).containsEntry("kind", "even"));
    }

    @Test
    void aQueueDeeperThanOneBrowseReportsTheWindowAndSaysCaptureReadsAllOfIt() throws Exception {
        register();
        String queue = run + ".deep";
        publish(queue, 600);
        scraped(queue, 600);

        List<Row> rows = new CopyOnWriteArrayList<>();
        ClusterSearch.Executed executed = await().pollInSameThread()
                .atMost(Duration.ofSeconds(90))
                .pollInterval(Duration.ofSeconds(1))
                .ignoreExceptions()
                .until(
                        () -> {
                            rows.clear();
                            return run("SELECT * FROM \"" + queue + "\"", rows);
                        },
                        done -> rows.size() > 0);

        // The 0.21.0 driver pages past the broker's window, so the exact row count waits for the driver's own bound.
        assertThat(rows).hasSizeGreaterThanOrEqualTo(400);
        assertThat(executed.plan().notices())
                .filteredOn(n -> n.kind() == QueryPlan.Notice.Kind.BROWSE_WINDOW)
                .singleElement()
                .satisfies(n -> assertThat(n.detail())
                        .contains(queue + " holds more than the broker returns to a browse")
                        .contains("maxBrowsePageSize")
                        .contains("400")
                        .contains("Turn on capture"));
    }

    private ClusterSearch search() {
        return new ClusterSearch(parser, planner, brokers, indexes);
    }
}
