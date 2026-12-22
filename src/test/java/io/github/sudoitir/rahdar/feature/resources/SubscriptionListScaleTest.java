package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.concurrent.DelegatingSecurityContextCallable;

/**
 * An estate of 100 clusters, one of them with 10,000 queues on each of two nodes, written straight into the database, so
 * that it needs no broker. Ten people read the lists at once. The bounds are far above what a quiet machine takes: they
 * fail when a list again costs what the whole cluster holds, not when a build machine is busy.
 */
@Slf4j
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(AdminAuthenticationExtension.class)
class SubscriptionListScaleTest extends PostgresIntegrationTest {

    private static final int CLUSTERS = 100;
    private static final int QUEUES = 10_000;
    private static final int READERS = 10;

    @Autowired
    CrossNodeAggregator lists;

    @Autowired
    EstateSubscriptions estate;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ClusterRepository clusters;

    private final List<UUID> estateIds = new ArrayList<>();
    private UUID large;

    @BeforeAll
    void seed() {
        for (int c = 0; c < CLUSTERS; c++) {
            UUID cluster = UUID.randomUUID();
            estateIds.add(cluster);
            jdbc.update("INSERT INTO cluster (id, name, system) VALUES (?, ?, 'artemis')", cluster, "scale-" + cluster);
            for (int n = 0; n < 2; n++) {
                UUID node = UUID.randomUUID();
                jdbc.update(
                        "INSERT INTO broker_node (id, cluster_id, name) VALUES (?, ?, ?)", node, cluster, "node-" + n);
                jdbc.update("""
                        INSERT INTO subscription_snapshot (backlog, consumer_count, in_flight, enqueued, acknowledged,
                                                           destination, subscription, kind, native_attributes,
                                                           cluster_id, node_id)
                        SELECT (g * 7919) % 5000, g % 4, g % 3, g * 10, g * 9, 'orders.region.' || g % 500,
                               'orders.region.' || g % 500 || '.queue.' || g, 'artemis.queue',
                               '{"routingType": "ANYCAST"}'::jsonb, ?, ?
                          FROM generate_series(1, ?) AS g
                        """, cluster, node, c == 0 ? QUEUES : 50);
            }
        }
        large = estateIds.getFirst();
        jdbc.execute("ANALYZE subscription_snapshot");
    }

    @AfterAll
    void remove() {
        estateIds.forEach(clusters::deleteById);
    }

    private static ResourceQuery query(String q, int page, String sort) {
        return ResourceQuery.of(q, page, 50, sort);
    }

    /** The time 95 of 100 reads stay under, with {@link #READERS} at once, after a warm-up. */
    private Duration p95(String what, Callable<?> read) throws Exception {
        for (int i = 0; i < 10; i++) {
            read.call();
        }
        List<Long> took = new ArrayList<>();
        try (ExecutorService readers = Executors.newFixedThreadPool(READERS)) {
            List<Future<Long>> reads = new ArrayList<>();
            for (int i = 0; i < READERS * 10; i++) {
                reads.add(readers.submit(new DelegatingSecurityContextCallable<>(() -> {
                    long start = System.nanoTime();
                    read.call();
                    return System.nanoTime() - start;
                })));
            }
            for (Future<Long> one : reads) {
                took.add(one.get());
            }
        }
        took.sort(null);
        Duration p95 = Duration.ofNanos(took.get(took.size() * 95 / 100 - 1));
        log.info(
                "SCALE {}: p50 {} ms, p95 {} ms",
                what,
                Duration.ofNanos(took.get(took.size() / 2)).toMillis(),
                p95.toMillis());
        return p95;
    }

    @Test
    void aPageOfALargeClusterCostsAPage() throws Exception {
        assertThat(lists.subscriptions(large, query(null, 1, "-backlog")).count())
                .isEqualTo(QUEUES);

        assertThat(p95("deepest first", () -> lists.subscriptions(large, query(null, 1, "-backlog"))))
                .isLessThan(Duration.ofSeconds(2));
        assertThat(p95("search", () -> lists.subscriptions(large, query("queue.77", 1, "name"))))
                .isLessThan(Duration.ofSeconds(2));
        assertThat(p95("page 150", () -> lists.subscriptions(large, query(null, 150, "name"))))
                .isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void aPageOfTheEstateCostsAPage() throws Exception {
        assertThat(p95("estate, deepest first", () -> estate.list(query(null, 1, "-backlog"), null)))
                .isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void theEstateListsItsClustersByName() {
        List<String> names = estate.list(ResourceQuery.of("scale-", 1, 500, null), null).data().stream()
                .map(row -> row.cluster().name())
                .toList();

        assertThat(names).isSorted();
    }
}
