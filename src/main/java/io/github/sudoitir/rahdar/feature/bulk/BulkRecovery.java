package io.github.sudoitir.rahdar.feature.bulk;

import io.github.sudoitir.rahdar.feature.bulk.internal.persistence.BulkRunEntity;
import io.github.sudoitir.rahdar.feature.bulk.internal.persistence.BulkRunItemEntity;
import io.github.sudoitir.rahdar.feature.bulk.internal.persistence.BulkRunItemRepository;
import io.github.sudoitir.rahdar.feature.bulk.internal.persistence.BulkRunRepository;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.jobs.BackgroundRuns;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A run still recorded as executing by a replica that is gone was cut off by its stop or crash
 * (ADR-0093 D6, ADR-0152). It is marked, never resumed: its preview is stale and its operator is not
 * watching. A run another live replica is executing is left alone. A replica also marks a run of its own that it no
 * longer executes: when the database is away, the run ends without being able to say so. Runs once at startup and then
 * every 30 seconds, on every replica.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class BulkRecovery {

    static final String IN_FLIGHT =
            "Rahdar stopped or lost its database while this queue was being acted on, so what the broker did is not known;"
                    + " check the broker.";

    static final String CUT_OFF =
            "Rahdar stopped or lost its database while this run was executing. It was not resumed.";

    static final String LOST_TRACK =
            "Rahdar could not record how this run went on, for example because its database was away. It was not resumed.";

    static final String LOST_ITEM =
            "Rahdar could not record what became of this queue, so what the broker did is not known; check the broker.";

    private final BulkRunRepository runs;
    private final BulkRunItemRepository items;
    private final AuditService audit;
    private final ReplicaRegistry replicas;
    private final BackgroundRuns background;
    private final TransactionTemplate tx;

    /** The runs of this replica that it was not executing at the last look: a run that is starting is one for a moment. */
    private volatile Set<UUID> idle = Set.of();

    @EventListener(ApplicationReadyEvent.class)
    synchronized void recover() {
        // Read the runs first: a replica that registers after this read is not one of their owners.
        List<BulkRunEntity> executing = runs.findByStatus(BulkRunStatus.RUNNING);
        Set<UUID> alive = replicas.aliveIds();
        Set<UUID> before = idle;
        idle = executing.stream()
                .filter(run -> replicas.id().equals(run.getReplicaId()) && !background.isActive(run.getId()))
                .map(BulkRunEntity::getId)
                .collect(Collectors.toUnmodifiableSet());
        for (BulkRunEntity run : executing) {
            boolean lostTrack = idle.contains(run.getId()) && before.contains(run.getId());
            if (alive.contains(run.getReplicaId()) && !lostTrack) {
                continue;
            }
            // All or nothing: what a second outage cuts off here is found again at the next look.
            tx.executeWithoutResult(status -> interrupt(run.getId(), run.getReplicaId(), lostTrack));
        }
    }

    /** Only while the run is still executed by {@code owner}: another replica may have marked it since it was read. */
    private void interrupt(UUID id, UUID owner, boolean lostTrack) {
        if (runs.interrupt(id, owner) == 0) {
            return;
        }
        // Read after the update, which holds the row: its last owner may have written since the first read.
        BulkRunEntity run = runs.findById(id).orElseThrow();
        Instant now = Instant.now();
        List<BulkRunItemEntity> rows = items.findByRunIdOrderByOrdinal(id);
        for (BulkRunItemEntity item : rows) {
            if (item.getStatus() == BulkItemStatus.RUNNING) {
                item.finish(BulkItemStatus.UNKNOWN, lostTrack ? LOST_ITEM : IN_FLIGHT, null, null, now);
            } else if (item.getStatus() == BulkItemStatus.PENDING) {
                item.finish(BulkItemStatus.CANCELLED, null, null, null, now);
            }
        }
        items.saveAll(rows);
        run.count(
                (int) rows.stream().filter(i -> i.getStatus().succeeded()).count(),
                (int) rows.stream().filter(i -> i.getStatus().failed()).count(),
                (int) rows.stream().filter(i -> i.getStatus().skipped()).count());
        run.finish(BulkRunStatus.INTERRUPTED, lostTrack ? LOST_TRACK : CUT_OFF, now);
        runs.saveAndFlush(run);
        // In a transaction of its own, and last: were it after the commit, a crash between the two would leave it open.
        if (run.getAuditEventId() != null) {
            audit.byId(run.getAuditEventId()).ifPresent(event -> audit.fail(event, run.getError()));
        }
        log.warn("Bulk run {} marked interrupted: {}", id, run.getError());
    }
}
