package io.github.sudoitir.rahdar.feature.transfer;

import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunEntity;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunRepository;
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

/**
 * A run still recorded as executing by a replica that is gone was cut off by its stop or crash
 * (transfer design D6, ADR-0152). A run another live replica is executing is left alone; the others
 * are marked interrupted, once at startup and then every 30 seconds on every replica, and offered for resume: a move's held messages are safe in its durable
 * staging queue, and a copy's ledger says what it has copied. The large-message spool is swept by
 * {@code BrokerRelay}; a staging queue whose run is gone shows as orphaned in the transfers list.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class TransferRecovery {

    static final String INTERRUPTED =
            "Rahdar stopped or lost its database while this run was executing. Its messages are intact: resume it to"
                    + " continue.";

    static final String LOST_TRACK =
            "Rahdar could not record how this run went on, for example because its database was away. Its messages are"
                    + " intact: resume it to continue.";

    private final TransferRunRepository runs;
    private final AuditService audit;
    private final ReplicaRegistry replicas;
    private final BackgroundRuns background;

    /** The runs of this replica that it was not executing at the last look: a run that is starting is one for a moment. */
    private volatile Set<UUID> idle = Set.of();

    @EventListener(ApplicationReadyEvent.class)
    void recover() {
        // Read the runs first: a replica that registers after this read is not one of their owners.
        List<TransferRunEntity> executing = runs.findByStateIn(TransferState.ACTIVE);
        Set<UUID> alive = replicas.aliveIds();
        Set<UUID> before = idle;
        // A run whose end the database could not take is still recorded as executing by a replica that lives on.
        idle = executing.stream()
                .filter(run -> replicas.id().equals(run.getReplicaId()) && !background.isActive(run.getId()))
                .map(TransferRunEntity::getId)
                .collect(Collectors.toUnmodifiableSet());
        for (TransferRunEntity run : executing) {
            boolean lostTrack = idle.contains(run.getId()) && before.contains(run.getId());
            if ((alive.contains(run.getReplicaId()) && !lostTrack)
                    || runs.transition(run.getId(), TransferState.ACTIVE, TransferState.INTERRUPTED) == 0) {
                continue;
            }
            String why = lostTrack ? LOST_TRACK : INTERRUPTED;
            run.finish(TransferState.INTERRUPTED, why, null, Instant.now());
            runs.save(run);
            for (Long id : new Long[] {run.getAuditEventId(), run.getTargetAuditEventId()}) {
                if (id != null) {
                    audit.byId(id).ifPresent(event -> audit.fail(event, why));
                }
            }
            log.warn("Transfer {} marked interrupted: {}", run.getId(), why);
        }
    }
}
