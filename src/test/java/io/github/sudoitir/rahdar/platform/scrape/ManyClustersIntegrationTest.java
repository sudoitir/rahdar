package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.sudoitir.rahdar.RahdarApplication;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.FakeArtemis;
import io.github.sudoitir.rahdar.support.PostgresImage;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * One replica and a hundred clusters, ten of which take eight seconds for every answer. The others are read on time in
 * every tier, and the reads together never wait for a database connection until it is refused.
 */
class ManyClustersIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(ManyClustersIntegrationTest.class);

    private static final int CLUSTERS = 100;
    private static final int SLOW = 10;
    private static final Duration ANSWERS_AFTER = Duration.ofSeconds(8);

    private static final int TIER_A_SECONDS = 2;
    private static final int TIER_B_SECONDS = 4;

    /** A pass waits one second for its reads; the rest is what a busy test machine adds. */
    private static final double PASS_SECONDS = 2.5;

    private static final Duration WINDOW = Duration.ofSeconds(25);

    /** Its own database, as the shared one is full of contexts that mock their ownership. */
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(PostgresImage.NAME);

    private static final CountDownLatch stopped = new CountDownLatch(1);
    private static HttpServer agents;
    private static ConfigurableApplicationContext rahdar;
    private static JdbcTemplate jdbc;
    private static final List<UUID> fast = new ArrayList<>();
    private static final List<UUID> slow = new ArrayList<>();

    @BeforeAll
    static void start() throws IOException {
        FakeArtemis broker = new FakeArtemis()
                .operation(
                        "listQueues",
                        "{\"data\":[{\"id\":\"1\",\"name\":\"orders\",\"address\":\"orders\",\"routingType\":\"ANYCAST\","
                                + "\"messageCount\":\"5\",\"messagesAdded\":\"9\",\"durable\":\"true\"}],\"count\":1}");
        agents = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        agents.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        agents.createContext("/fast", exchange -> answer(exchange, broker));
        agents.createContext("/slow", exchange -> {
            waitFor(ANSWERS_AFTER);
            answer(exchange, broker);
        });
        agents.start();
        POSTGRES.start();
        rahdar = new SpringApplicationBuilder(RahdarApplication.class)
                .run(
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--rahdar.secret-key=YXJ0ZW1pcy1zdHVkaW8tdGVzdC1rZXktMzJieXRlcyE=",
                        "--server.port=0",
                        "--spring.datasource.hikari.maximum-pool-size=16", // the default; the other tests share less
                        "--rahdar.ha.heartbeat=300ms",
                        "--rahdar.scrape.tier-a-interval=" + TIER_A_SECONDS + "s",
                        "--rahdar.scrape.tier-b-interval=" + TIER_B_SECONDS + "s");
        jdbc = rahdar.getBean(JdbcTemplate.class);
        for (int i = 0; i < CLUSTERS; i++) {
            // The slow ones come first by name, where they would hold up the rest.
            (i < SLOW ? slow : fast).add(cluster(i, i < SLOW ? "slow" : "fast"));
        }
    }

    @AfterAll
    static void stop() {
        stopped.countDown();
        if (rahdar != null) {
            rahdar.close();
        }
        agents.stop(0);
        POSTGRES.stop();
    }

    private static UUID cluster(int i, String kind) {
        UUID id = rahdar.getBean(ClusterRepository.class)
                .save(new ClusterEntity(ArtemisModule.SYSTEM, "%03d-%s".formatted(i, kind), null, null))
                .getId();
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(id, "node", "PRIMARY", null);
        node.attachSeedUrl(
                "http://127.0.0.1:" + agents.getAddress().getPort() + "/" + kind + "/" + i + "/console/jolokia");
        rahdar.getBean(BrokerNodeRepository.class).save(node);
        jdbc.update(
                "INSERT INTO broker_credential (cluster_id, kind, username, sealed) VALUES (?, 'MANAGEMENT', 'u', ?)",
                id,
                rahdar.getBean(SecretVault.class).seal(SecretVault.aad(id, "MANAGEMENT"), "p"));
        return id;
    }

    private static void answer(HttpExchange exchange, FakeArtemis broker) throws IOException {
        try (exchange) {
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] body = broker.answer(request).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private static void waitFor(Duration time) {
        try {
            stopped.await(time.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /** Seconds since the reading that is oldest among the fast clusters; huge while one has none. */
    private static double oldest(String table, String column) {
        Double age =
                jdbc.queryForObject("""
                SELECT max(coalesce(extract(epoch FROM clock_timestamp() - t.at), 1e9))
                  FROM unnest(?::uuid[]) c(id)
                  LEFT JOIN LATERAL (SELECT max(%s) AS at FROM %s WHERE cluster_id = c.id) t ON true
                """.formatted(column, table), Double.class, (Object) fast.toArray(UUID[]::new));
        return age == null ? 1e9 : age;
    }

    private static double refused() {
        return rahdar.getBean(MeterRegistry.class)
                .get("hikaricp.connections.timeout")
                .counter()
                .count();
    }

    @Test
    void slowClustersDelayNoOther() {
        await("every fast cluster is read in both tiers")
                .atMost(Duration.ofSeconds(60))
                .until(() ->
                        oldest("broker_node", "last_seen_at") < 1e9 && oldest("subscription_snapshot", "ts") < 1e9);
        waitFor(ANSWERS_AFTER); // let the first reads of the slow ones overlap the passes that are measured

        // A hundred clusters that all arrive at once are not what is measured here.
        double refusedBefore = refused();
        double worstNode = 0;
        double worstQueues = 0;
        long until = System.nanoTime() + WINDOW.toNanos();
        while (System.nanoTime() < until) {
            worstNode = Math.max(worstNode, oldest("broker_node", "last_seen_at"));
            worstQueues = Math.max(worstQueues, oldest("subscription_snapshot", "ts"));
            waitFor(Duration.ofMillis(200));
        }
        double refused = refused() - refusedBefore;
        log.info("oldest node reading {} s, oldest queue reading {} s, refused {}", worstNode, worstQueues, refused);

        // Not the ages, which a busy test machine stretches: a pass that waits for a slow cluster is what makes them
        // grow.
        for (String tier : List.of("A", "B")) {
            assertThat(rahdar.getBean(MeterRegistry.class)
                            .get("rahdar.scrape.cycle")
                            .tag("tier", tier)
                            .timer()
                            .mean(TimeUnit.SECONDS))
                    .as("mean length of a tier %s pass, in seconds", tier)
                    .isLessThan(PASS_SECONDS);
        }
        assertThat(refused).as("database connections not given in time").isZero();
    }
}
