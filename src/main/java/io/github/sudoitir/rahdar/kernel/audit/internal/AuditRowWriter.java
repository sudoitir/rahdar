package io.github.sudoitir.rahdar.kernel.audit.internal;

import io.github.sudoitir.rahdar.kernel.audit.AuditOutcomeRecorded;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventEntity;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every audit write commits on its own (ADR-0078). A separate bean so the propagation applies:
 * the pending row must be durable before the broker call it describes, whatever transaction the
 * caller is in, and an outcome must not depend on the caller's transaction committing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditRowWriter {

    private final AuditEventRepository events;
    private final ApplicationEventPublisher publisher;

    /** After an outcome committed: the operation the event is part of may have ended. */
    public void announce(UUID operationId) {
        publisher.publishEvent(new AuditOutcomeRecorded(operationId));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditEventEntity insert(AuditEventEntity row) {
        return events.save(row);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID succeed(Long id, long affectedCount) {
        return end(id, row -> row.markSuccess(affectedCount));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID refuse(Long id, String reason, long count) {
        return end(id, row -> row.markRefused(reason, count));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recount(Long id, long count) {
        events.findById(id).ifPresent(row -> row.markRefused(row.getError(), count));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID fail(Long id, String error) {
        return end(id, row -> row.markFailure(error));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID inDoubt(Long id, long affectedCount, String reason, String detail) {
        return end(id, row -> {
            row.attachOutcomeDetail(detail);
            row.markInDoubt(reason, affectedCount);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID failPartial(Long id, long affectedCount, String error) {
        return end(id, row -> row.markFailure(error, affectedCount));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID finish(Long id, boolean anyFailed, long affectedCount, String error, String detail) {
        return end(id, row -> {
            row.attachOutcomeDetail(detail);
            if (anyFailed && affectedCount > 0) {
                row.markFailure(error, affectedCount);
            } else if (anyFailed) {
                row.markFailure(error);
            } else {
                row.markSuccess(affectedCount);
            }
        });
    }

    /** Fail a row only if nothing recorded its outcome — used when the caller's own transaction rolled back. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID failIfPending(Long id, String error) {
        Optional<AuditEventEntity> row = events.findById(id).filter(r -> "PENDING".equals(r.getOutcome()));
        row.ifPresent(r -> r.markFailure(error));
        return row.map(AuditEventEntity::getOperationId).orElse(null);
    }

    /** Records an outcome; the operation the event is part of, or null when it is part of none or had an outcome. */
    private UUID end(Long id, Consumer<AuditEventEntity> outcome) {
        Optional<AuditEventEntity> row = pending(id);
        row.ifPresent(outcome);
        return row.map(AuditEventEntity::getOperationId).orElse(null);
    }

    /**
     * The row, while it has no outcome yet. An outcome is recorded once: the database refuses rewriting a
     * finished row, so a second outcome is logged and dropped instead of failing the caller.
     */
    private Optional<AuditEventEntity> pending(Long id) {
        Optional<AuditEventEntity> row = events.findById(id);
        if (row.isPresent() && !"PENDING".equals(row.get().getOutcome())) {
            log.warn(
                    "Audit event {} already has outcome {}; a second outcome is ignored",
                    id,
                    row.get().getOutcome());
            return Optional.empty();
        }
        return row;
    }
}
