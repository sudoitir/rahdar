package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.QuietPacking;
import io.github.sudoitir.rahdar.support.TestPartitions;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The search at its most expensive: 10,000 queues that nobody has read for a day, so that for each of them it goes back
 * through two hours of samples and every packed hour before them, and finds nothing.
 */
@Slf4j
class OldestWaitingScaleTest extends PostgresIntegrationTest {

    private static final int QUEUES = 10_000;

    @Autowired
    OldestWaiting oldest;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private UUID clusterId;
    private Instant packedUntil;

    @BeforeEach
    void queuesNobodyReads() {
        QuietPacking.hold(jdbc);
        packedUntil = jdbc.queryForObject("SELECT packed_until FROM metric_packing", Timestamp.class)
                .toInstant();
        Timestamp packed =
                Timestamp.from(Instant.now().truncatedTo(ChronoUnit.HOURS).minus(1, ChronoUnit.HOURS));
        jdbc.update("UPDATE metric_packing SET packed_until = ?", packed);
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        UUID nodeId = UUID.randomUUID();
        jdbc.update("INSERT INTO broker_node (id, cluster_id, name) VALUES (?, ?, 'node')", nodeId, clusterId);
        jdbc.update("""
                INSERT INTO subscription_snapshot (backlog, enqueued, destination, subscription, kind, cluster_id, node_id)
                SELECT 500, 500, 'q' || i, 'q' || i, 'artemis.queue', ?, ? FROM generate_series(1, ?) i
                """, clusterId, nodeId, QUEUES);
        jdbc.update("""
                INSERT INTO metric_series (subject_kind, subject_path, metric, cluster_id, node_id)
                SELECT 'QUEUE', 'q' || i, 'openbroker.enqueued', ?, ? FROM generate_series(1, ?) i
                """, clusterId, nodeId, QUEUES);
        jdbc.update("""
                INSERT INTO metric_recent (ts, value, series_id, slot)
                SELECT t, 500, s.id, (floor(extract(epoch FROM t) / 3600)::bigint % 4)::smallint
                  FROM metric_series s, generate_series(?::timestamptz, now(), interval '1 minute') t
                 WHERE s.cluster_id = ?
                """, packed, clusterId);
        for (int day = 0; day <= 2; day++) {
            TestPartitions.ensure(
                    jdbc,
                    "metric_chunk",
                    LocalDate.ofInstant(Instant.now(), ZoneOffset.UTC).minusDays(day));
        }
        jdbc.update("""
                INSERT INTO metric_chunk (hour, series_id, average, peak, growth, offsets, samples)
                SELECT h, s.id, 500, 500, 0, minute.offsets, minute.samples
                  FROM metric_series s,
                       generate_series(?::timestamptz - interval '24 hours', ?::timestamptz - interval '1 hour', interval '1 hour') h,
                       (SELECT array_agg(m * 60000 ORDER BY m) AS offsets, array_agg(500::double precision) AS samples
                          FROM generate_series(0, 59) m) minute
                 WHERE s.cluster_id = ?
                """, packed, packed, clusterId);
        jdbc.execute("ANALYZE metric_series, metric_recent, metric_chunk, subscription_snapshot");
    }

    @AfterEach
    void tearDown() {
        for (String table : new String[] {"metric_recent", "metric_chunk"}) {
            jdbc.update(
                    "DELETE FROM " + table + " WHERE series_id IN (SELECT id FROM metric_series WHERE cluster_id = ?)",
                    clusterId);
        }
        jdbc.update("DELETE FROM metric_series WHERE cluster_id = ?", clusterId);
        jdbc.update("UPDATE metric_packing SET packed_until = ?", Timestamp.from(packedUntil));
        clusters.deleteById(clusterId);
        QuietPacking.release(jdbc);
    }

    @Test
    void tenThousandOldBacklogsNeverHoldAReadUp() {
        Duration longest = Duration.ZERO;
        Map<String, OldestWaiting.Reading> found = Map.of();
        int reads = 0;
        while (reads < 60 && (reads == 0 || found.values().stream().anyMatch(r -> !r.whole()))) {
            long start = System.nanoTime();
            found = oldest.read(clusterId);
            Duration took = Duration.ofNanos(System.nanoTime() - start);
            longest = took.compareTo(longest) > 0 ? took : longest;
            reads++;
        }
        long start = System.nanoTime();
        oldest.read(clusterId);
        Duration again = Duration.ofNanos(System.nanoTime() - start);
        log.info(
                "SCALE oldest waiting, {} old backlogs: known after {} reads of at most {} ms, then {} ms",
                QUEUES,
                reads,
                longest.toMillis(),
                again.toMillis());

        assertThat(found)
                .hasSize(QUEUES)
                .allSatisfy((name, reading) -> assertThat(reading.whole()).isTrue());
        assertThat(found.get("q1").waiting().atLeast()).isTrue();
        assertThat(found.get("q1").waiting().since()).isBefore(Instant.now().minus(Duration.ofHours(22)));
        assertThat(longest).isLessThan(Duration.ofSeconds(6));
        assertThat(again).isLessThan(Duration.ofSeconds(1));
    }
}
