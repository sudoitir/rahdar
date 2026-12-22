package io.github.sudoitir.rahdar.support;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.concurrent.DelegatingSecurityContextCallable;

/**
 * An estate of 100 clusters of two nodes, one of them with 10,000 queues on each, written straight into the database, so
 * that it needs no broker. What is timed on it is bounded far above what a quiet machine takes: a bound fails when a read
 * again costs what the whole estate holds, not when a build machine is busy.
 */
@Slf4j
public final class SyntheticEstate {

    public static final int CLUSTERS = 100;
    public static final int QUEUES = 10_000;
    private static final int READERS = 10;

    private final JdbcTemplate jdbc;
    private final List<UUID> clusters = new ArrayList<>();

    private SyntheticEstate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static SyntheticEstate in(JdbcTemplate jdbc) {
        SyntheticEstate estate = new SyntheticEstate(jdbc);
        for (int c = 0; c < CLUSTERS; c++) {
            estate.cluster(c == 0 ? QUEUES : 50);
        }
        jdbc.execute("ANALYZE subscription_snapshot");
        return estate;
    }

    private void cluster(int queues) {
        UUID cluster = UUID.randomUUID();
        clusters.add(cluster);
        jdbc.update("INSERT INTO cluster (id, name, system) VALUES (?, ?, 'artemis')", cluster, "scale-" + cluster);
        for (int n = 0; n < 2; n++) {
            UUID node = UUID.randomUUID();
            jdbc.update("INSERT INTO broker_node (id, cluster_id, name) VALUES (?, ?, ?)", node, cluster, "node-" + n);
            jdbc.update("""
                    INSERT INTO subscription_snapshot (backlog, consumer_count, in_flight, enqueued, acknowledged,
                                                       destination, subscription, kind, native_attributes,
                                                       cluster_id, node_id)
                    SELECT (g * 7919) % 5000, g % 4, g % 3, g * 10, g * 9, 'orders.region.' || g % 500,
                           'orders.region.' || g % 500 || '.queue.' || g, 'artemis.queue',
                           '{"routingType": "ANYCAST"}'::jsonb, ?, ?
                      FROM generate_series(1, ?) AS g
                    """, cluster, node, queues);
        }
    }

    /** The cluster with {@link #QUEUES} queues on each node. */
    public UUID large() {
        return clusters.getFirst();
    }

    public void remove() {
        clusters.forEach(id -> jdbc.update("DELETE FROM cluster WHERE id = ?", id));
    }

    /** The time 95 of 100 reads stay under, with ten at once, after a warm-up. */
    public static Duration p95(String what, Callable<?> read) throws Exception {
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

    /** One read, timed. */
    public static Duration once(String what, Callable<?> read) throws Exception {
        long start = System.nanoTime();
        read.call();
        Duration took = Duration.ofNanos(System.nanoTime() - start);
        log.info("SCALE {}: {} ms", what, took.toMillis());
        return took;
    }
}
