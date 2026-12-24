package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.OperationOutcome.Failure;
import io.github.sudoitir.rahdar.kernel.audit.AuditOutcomeRecorded;
import io.github.sudoitir.rahdar.kernel.audit.AuditParamsFilter;
import io.github.sudoitir.rahdar.kernel.core.FailureText;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Requester;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * Records every change that runs through the gate, whether or not approvals are on: one row before it runs and its
 * outcome after (ADR-0281).
 *
 * <p>An operation ends when three things are true: its action returned, nothing still holds its ticket, and every audit
 * event it wrote has an outcome. So a bulk run or a transfer, whose action returns at once, stays running until its
 * work ends, and no feature has to report anything. Writing the row fails the change, as a missing audit row would.
 * Writing the outcome never does: a finished change must not look failed, and {@link #recover} closes what was missed.
 */
@Component
@Slf4j
class OperationRuns {

    static final int MAX_SUMMARY = 500;

    /** After this long, an operation whose ticket was never given back is ended by its audit events alone. */
    static final Duration FORGOTTEN = Duration.ofHours(1);

    /** After this long, an audit event of a returned action that has no outcome will not get one. */
    static final Duration ABANDONED = Duration.ofDays(1);

    static final String REPLICA_GONE =
            "The instance running it stopped before recording the outcome. Check the audit log for what was done.";
    static final String UNCONFIRMED = "It was not confirmed, so it may or may not have taken effect.";
    static final String NEVER_RECORDED = "Its outcome was never recorded. Check the audit log for what was done.";

    /** What this instance knows of an operation it runs. Guarded by itself. */
    private static final class Live {
        private int holds;
        private boolean returned;
        private Failure failure;
    }

    private final OperationStore store;
    private final ReplicaRegistry replicas;
    private final ObjectProvider<AuditParamsFilter> filters;
    private final Map<UUID, Live> live = new ConcurrentHashMap<>();

    OperationRuns(OperationStore store, ReplicaRegistry replicas, ObjectProvider<AuditParamsFilter> filters) {
        this.store = store;
        this.replicas = replicas;
        this.filters = filters;
    }

    // ---- the run -----------------------------------------------------------------------------------

    /**
     * Records that {@code params} is about to run, under a new id.
     *
     * @param effect what it is expected to do, when that was estimated to decide about it; {@code null} otherwise
     */
    <P extends Record> UUID start(
            GatedOperation<P> type,
            P params,
            Effect effect,
            Requester requester,
            String tokenName,
            Map<String, String> approval) {
        UUID id = Ids.v7();
        Optional<OperationScope> scope = described(type, () -> type.scope(params));
        start(
                id,
                type,
                scope.orElse(OperationScope.GLOBAL),
                described(type, () -> type.summary(params)).orElse(null),
                described(type, () -> type.display(params)).orElse(List.of()),
                requester,
                tokenName,
                approval,
                new OperationStore.Kind(
                        described(type, () -> type.traits(params)).orElse(null),
                        effect,
                        // Without its own place, those beside it are not everywhere it acts.
                        scope.flatMap(_ -> described(type, () -> elsewhere(type, params)))
                                .orElse(null)));
        return id;
    }

    /** Records that the approved {@code row} is about to run, under its id and in the words its approver read. */
    void start(HeldRow row, GatedOperation<?> type, Map<String, String> approval) {
        start(
                row.id(),
                type,
                new OperationScope(row.clusterId(), row.environmentId()),
                row.summary(),
                row.display(),
                row.requester(),
                row.tokenName(),
                approval,
                new OperationStore.Kind(row.traits(), row.effect(), row.alsoClusterIds()));
    }

    private void start(
            UUID id,
            GatedOperation<?> type,
            OperationScope scope,
            String described,
            List<DisplayRow> display,
            Requester requester,
            String tokenName,
            Map<String, String> approval,
            OperationStore.Kind kind) {
        String text = readable(described);
        String summary = text == null || text.isBlank() ? type.type() : text;
        store.insert(new OperationStore.NewRun(
                id,
                type.type(),
                type.version(),
                requester == null ? OperationOrigin.SYSTEM : OperationOrigin.of(requester.authKind()),
                requester == null ? null : requester.userId(),
                requester == null ? null : requester.username(),
                requester == null ? null : requester.tokenId(),
                tokenName,
                summary.length() <= MAX_SUMMARY ? summary : summary.substring(0, MAX_SUMMARY - 1) + "…",
                display.stream().map(this::kept).toList(),
                approval,
                scope.clusterId(),
                scope.environmentId(),
                replicas.id(),
                kind));
        live.put(id, new Live());
    }

    private static <P extends Record> List<UUID> elsewhere(GatedOperation<P> type, P params) {
        return type.alsoActsOn(params).stream()
                .map(OperationScope::clusterId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /** Work holds the operation's ticket: it is not over while any does. */
    void hold(UUID id) {
        Live run = id == null ? null : live.get(id);
        if (run != null) {
            synchronized (run) {
                run.holds++;
            }
        }
    }

    void release(UUID id) {
        Live run = id == null ? null : live.get(id);
        if (run != null) {
            synchronized (run) {
                run.holds--;
            }
            settle(id);
        }
    }

    void returned(UUID id) {
        ended(id, null);
    }

    /** Why nobody can say whether the operation took effect, when an audit event of it ended in doubt. */
    Optional<String> doubt(UUID id) {
        return store.events(id).stream()
                .filter(event -> "IN_DOUBT".equals(event.outcome()))
                .map(event -> event.error() == null ? UNCONFIRMED : event.error())
                .findFirst();
    }

    void failed(UUID id, Throwable thrown) {
        ended(
                id,
                new Failure(
                        SecretRedactor.redact(FailureText.of(thrown)),
                        thrown instanceof AccessDeniedException,
                        Thread.currentThread().isInterrupted() || Executions.interrupted(thrown)));
    }

    private void ended(UUID id, Failure failure) {
        Live run = live.get(id);
        if (run != null) {
            synchronized (run) {
                run.returned = true;
                run.failure = failure;
            }
            settle(id);
        }
    }

    @EventListener
    void onOutcome(AuditOutcomeRecorded recorded) {
        settle(recorded.operationId());
    }

    // ---- ending ------------------------------------------------------------------------------------

    /** Ends the operation if it is over. Never throws: the change itself is done, whatever happens here. */
    private void settle(UUID id) {
        // An interrupted thread gets no database connection, and this must still be written.
        boolean interrupted = Thread.interrupted();
        try {
            Live run = live.get(id);
            Failure failure = null;
            if (run != null) {
                synchronized (run) {
                    // Work that was never started keeps its hold for good, so an action that threw ends at once. Should
                    // some of it run on after all, its audit events still correct an unknown outcome.
                    if (!run.returned || (run.holds > 0 && run.failure == null)) {
                        return;
                    }
                    failure = run.failure;
                }
            }
            Optional<OperationOutcome> outcome = OperationOutcome.of(store.events(id), failure);
            if (outcome.isPresent()) {
                store.end(id, outcome.get());
                live.remove(id);
            }
        } catch (RuntimeException e) {
            log.warn("operation id={} ran, and its outcome could not be recorded yet", id, e);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * The {@code operation-recovery} job: ends the operations of instances that are gone, and those of this one whose
     * outcome was missed.
     */
    void recover() {
        Set<UUID> alive = replicas.aliveIds();
        for (OperationStore.Running run : store.running(Duration.ofMinutes(2))) {
            if (run.replicaId().equals(replicas.id())) {
                recoverOwn(run);
            } else if (!alive.contains(run.replicaId())) {
                // What went well may not have been all of it: only a recorded failure says how it ended.
                store.end(
                        run.id(),
                        OperationOutcome.of(store.events(run.id()), null)
                                .filter(outcome -> outcome.state() != OperationState.SUCCEEDED)
                                .orElseGet(() ->
                                        new OperationOutcome(OperationState.OUTCOME_UNKNOWN, null, REPLICA_GONE)));
            }
        }
    }

    private void recoverOwn(OperationStore.Running run) {
        Live here = live.get(run.id());
        Failure failure = null;
        if (here != null) {
            synchronized (here) {
                if (!here.returned || (here.holds > 0 && run.age().compareTo(FORGOTTEN) < 0)) {
                    return;
                }
                failure = here.failure;
            }
        }
        Optional<OperationOutcome> outcome = OperationOutcome.of(store.events(run.id()), failure);
        if (outcome.isEmpty() && run.age().compareTo(ABANDONED) > 0 && (here == null || here.holds <= 0)) {
            outcome = Optional.of(new OperationOutcome(OperationState.OUTCOME_UNKNOWN, null, NEVER_RECORDED));
        }
        outcome.ifPresent(end -> {
            store.end(run.id(), end);
            live.remove(run.id());
        });
    }

    // ---- describing --------------------------------------------------------------------------------

    /** What the operation says about itself; empty when it cannot, which never stops the change. */
    private <T> Optional<T> described(GatedOperation<?> type, Supplier<T> description) {
        try {
            return Optional.ofNullable(description.get());
        } catch (RuntimeException e) {
            log.warn("operation type={} could not be described: {}", type.type(), e.toString());
            return Optional.empty();
        }
    }

    /** The row as it may be kept. A value that changes still reads as a change when both sides are masked. */
    private DisplayRow kept(DisplayRow row) {
        boolean credential = SecretRedactor.isCredentialKey(row.label());
        String from = credential ? masked(row.from()) : readable(row.from());
        String to = credential ? masked(row.to()) : readable(row.to());
        return Objects.equals(row.from(), row.to())
                ? new DisplayRow(row.label(), from, to)
                : ChangedRows.differing(row.label(), from, to);
    }

    private static String masked(String value) {
        return value == null ? null : SecretRedactor.MASK;
    }

    /** The text as it may be kept: under the content policy the audit trail follows, and without credentials. */
    private String readable(String text) {
        if (text == null) {
            return null;
        }
        Map<String, ?> held = Map.of("text", text);
        for (AuditParamsFilter filter : filters.orderedStream().toList()) {
            held = filter.filter(held);
        }
        return SecretRedactor.redact(String.valueOf(held.get("text")));
    }
}
