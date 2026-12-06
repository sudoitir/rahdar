package io.github.sudoitir.rahdar.feature.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.transfer.LogCursors.Cursor;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogProgress;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A log run's cursor moves only when the target acknowledged, and a batch under way is marked in doubt (ADR-0243). */
class LogCursorsTest extends PostgresIntegrationTest {

    @Autowired
    LogCursors cursors;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ClusterRepository clusters;

    private UUID clusterId;
    private UUID run;

    @BeforeEach
    void aRunToKeepCursorsFor() {
        clusterId = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        run = newRun();
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private UUID newRun() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfer_run (id, t0, created_at, expires_at, mode, state,
                    source_subscription, source_destination, source_node_name, source_native_node_id,
                    target_subscription, target_destination, target_node_name, target_native_node_id,
                    plan_hash, username, selection, findings, source_cluster_id, source_node_id,
                    target_cluster_id, target_node_id, same_node)
                VALUES (?, now(), now(), now() + interval '10 minutes', 'COPY', 'PREVIEWED',
                    ?, 'a', 'n', 'x', 'q2', 'a2', 'n', 'x',
                    'h', 'test', '{}'::jsonb, '[]'::jsonb, ?, ?, ?, ?, false)""", id, "q" + id, clusterId, UUID.randomUUID(), clusterId, UUID.randomUUID());
        return id;
    }

    private Cursor only() {
        return cursors.of(run).getFirst();
    }

    @Test
    void aCursorStartsAtTheFirstOffsetOfItsSpanAndCreatingItAgainChangesNothing() {
        cursors.create(run, 2, 10, 50, 7L);
        cursors.advance(run, 2, 20, 10, 0, null);

        cursors.create(run, 2, 10, 50, 99L);

        assertThat(cursors.of(run)).containsExactly(new Cursor(2, 10, 50, 20, 10, 0, null, null));
        assertThat(cursors.progress(run).getFirst().targetEndBefore()).isEqualTo(7L);
    }

    @Test
    void cursorsComeBackInPartitionOrderAndOnlyForTheirRun() {
        cursors.create(run, 3, 0, 5, null);
        cursors.create(run, 1, 0, 5, null);
        cursors.create(newRun(), 0, 0, 5, null);

        assertThat(cursors.of(run)).extracting(Cursor::partition).containsExactly(1, 3);
        assertThat(cursors.of(UUID.randomUUID())).isEmpty();
    }

    @Test
    void aBatchSentButNotAcknowledgedLeavesTheRecordsBehindTheCursorPossiblyDuplicated() {
        cursors.create(run, 0, 0, 1000, null);
        cursors.advance(run, 0, 500, 500, 0, null);

        cursors.inDoubt(run, 0, 1000);

        assertThat(only().possiblyDuplicated()).isEqualTo(500);
        assertThat(only().done()).isFalse();
    }

    @Test
    void anAcknowledgedBatchMovesTheCursorAddsToTheCountsAndClearsTheDoubt() {
        cursors.create(run, 0, 0, 1000, null);
        cursors.inDoubt(run, 0, 500);

        cursors.advance(run, 0, 500, 498, 2, null);
        cursors.inDoubt(run, 0, 1000);
        cursors.advance(run, 0, 1000, 500, 0, null);

        Cursor done = only();
        assertThat(done.next()).isEqualTo(1000);
        assertThat(done.copied()).isEqualTo(998);
        assertThat(done.missing()).isEqualTo(2);
        assertThat(done.inDoubtUntil()).isNull();
        assertThat(done.done()).isTrue();
    }

    @Test
    void theFirstRecordLeftUnresolvedIsTheLowestOneEverReportedAndNullsDoNotErase() {
        cursors.create(run, 0, 0, 100, null);

        cursors.advance(run, 0, 10, 10, 0, null);
        assertThat(only().unresolvedFrom()).isNull();
        cursors.advance(run, 0, 20, 5, 5, 15L);
        assertThat(only().unresolvedFrom()).isEqualTo(15L);
        cursors.advance(run, 0, 30, 10, 0, null);
        assertThat(only().unresolvedFrom()).isEqualTo(15L);
        cursors.advance(run, 0, 40, 5, 5, 33L);
        assertThat(only().unresolvedFrom()).isEqualTo(15L);
        cursors.advance(run, 0, 50, 5, 5, 12L);
        assertThat(only().unresolvedFrom()).isEqualTo(12L);
    }

    @Test
    void aDoubtThatHasBeenCountedIsClearedWithoutMovingTheCursor() {
        cursors.create(run, 0, 0, 100, null);
        cursors.advance(run, 0, 40, 40, 0, null);
        cursors.inDoubt(run, 0, 90);

        cursors.clearDoubt(run, 0);

        assertThat(only().inDoubtUntil()).isNull();
        assertThat(only().possiblyDuplicated()).isZero();
        assertThat(only().next()).isEqualTo(40);
    }

    @Test
    void progressShowsEachPartitionWithTheTargetsEndsBeforeAndAfter() {
        cursors.create(run, 0, 5, 25, 100L);
        cursors.advance(run, 0, 15, 10, 0, null);
        cursors.inDoubt(run, 0, 25);
        cursors.endAfter(run, 0, 120L);

        assertThat(cursors.progress(run)).containsExactly(new LogProgress(0, 15, 25, 10, 0, 25L, 100L, 120L));
    }
}
