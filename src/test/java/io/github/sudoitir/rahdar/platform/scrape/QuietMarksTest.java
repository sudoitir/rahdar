package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqModule;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link QuietMarks} against a real Postgres: one row per cluster and subscription, gone with its cluster only. */
class QuietMarksTest extends PostgresIntegrationTest {

    @Autowired
    QuietMarks marks;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private UUID clusterId;
    private UUID other;

    @BeforeEach
    void twoClusters() {
        clusterId = cluster();
        other = cluster();
    }

    private UUID cluster() {
        return clusters.save(new ClusterEntity(RabbitMqModule.SYSTEM, "m-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteAllById(List.of(clusterId, other));
    }

    private int rows(UUID id) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM subscription_quiet_mark WHERE cluster_id = ?", Integer.class, id);
    }

    @Test
    void markingAgainReplacesTheMarkAndSaysWhoAndWhen() {
        Instant before = Instant.now().minusSeconds(60);
        marks.put(clusterId, "audit", 10, "first", "alice");

        QuietMarks.Mark saved = marks.put(clusterId, "audit", 50_000, null, "bob");

        assertThat(saved.quietUpTo()).isEqualTo(50_000);
        assertThat(saved.note()).isNull();
        assertThat(saved.by()).isEqualTo("bob");
        assertThat(saved.at()).isAfter(before);
        assertThat(marks.of(clusterId)).containsOnlyKeys("audit").containsEntry("audit", saved);
    }

    /** No row to lock yet, so the insert itself is where the second of two first marks has to wait and learn of the other. */
    @Test
    void ofTwoFirstMarksAtOnceTheSecondIsToldAndDoesNotReplaceTheOther() {
        CompletableFuture<Optional<QuietMarks.Mark>> second = transactions.execute(_ -> {
            assertThat(marks.locked(clusterId, "audit")).isEmpty();
            assertThat(marks.putFirst(clusterId, "audit", 50_000, "why", "alice"))
                    .isPresent();
            CompletableFuture<Optional<QuietMarks.Mark>> other =
                    CompletableFuture.supplyAsync(() -> marks.putFirst(clusterId, "audit", 0, null, "bob"));
            await().until(() -> waitingForALock() > 0);
            return other;
        });

        assertThat(second.join()).isEmpty();
        assertThat(marks.of(clusterId).get("audit").by()).isEqualTo("alice");
    }

    private int waitingForALock() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                        + " AND query LIKE 'INSERT INTO subscription_quiet_mark%'",
                Integer.class);
    }

    @Test
    void queuesWithOneNameInTwoVirtualHostsAndTwoClustersAreMarkedApart() {
        marks.put(clusterId, "%2F/audit", 5, null, "alice");
        marks.put(clusterId, "staging/audit", 7, null, "alice");
        marks.put(other, "%2F/audit", 9, null, "alice");

        assertThat(marks.of(clusterId).get("%2F/audit").quietUpTo()).isEqualTo(5);
        assertThat(marks.of(clusterId).get("staging/audit").quietUpTo()).isEqualTo(7);
        assertThat(marks.ofClusters(List.of(clusterId, other)).get(other)).containsOnlyKeys("%2F/audit");

        marks.remove(clusterId, "%2F/audit");
        assertThat(marks.of(clusterId)).containsOnlyKeys("staging/audit");
        assertThat(rows(other)).isEqualTo(1);
    }

    @Test
    void aMarkGoesWithItsCluster() {
        marks.put(clusterId, "audit", 5, null, "alice");

        clusters.deleteById(clusterId);

        assertThat(rows(clusterId)).isZero();
        assertThat(marks.of(clusterId)).isEmpty();
    }

    @Test
    void lessThanNothingCannotWait() {
        assertThatThrownBy(() -> marks.put(clusterId, "audit", -1, null, "alice"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void noClusterAsksForNothing() {
        assertThat(marks.ofClusters(List.of())).isEmpty();
    }
}
