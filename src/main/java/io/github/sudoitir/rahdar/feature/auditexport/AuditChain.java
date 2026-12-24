package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.Standing;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.LockTimeouts;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * The hash chain over the audit trail (ADR-0306): turning it on and off, and how it stands. Turning it on only adds
 * evidence, so nobody has to approve that. Turning it off goes through the gate.
 *
 * <p>An entry is listed without its content, which is a whole audit record of any cluster.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuditChain {

    static final String STOP = "audit-chain.stop";
    static final String START = "START_AUDIT_CHAIN";
    static final String RECORDS_FROM = "recordsFrom";
    static final String TARGET_TYPE = "AUDIT_CHAIN";
    static final String TARGET = "audit-chain";
    static final String MAY =
            "@perm.can(T(io.github.sudoitir.rahdar.feature.auditexport.AuditExportPermissions).CHAIN)";

    private final ChainStore store;
    private final ChainWriter writer;
    private final DestinationStore destinations;
    private final AuditFollowers followers;
    private final OperationGate gate;
    private final AuditService audit;
    private final AuditedChange changes;
    private final ActorResolver actors;

    /** @param standing how it follows the trail; empty while it is off */
    public record Overview(ChainState state, Optional<Standing> standing) {}

    /** @param startedAt since when the chain that is turned off has been on */
    public record AuditChainStopParams(String startedAt) {}

    @PreAuthorize(MAY)
    public Overview overview() {
        return new Overview(store.state(), followers.standing(AuditExportModule.ID));
    }

    /** Entries, newest first. {@code before} is the number of the last entry of the page before; null for the newest. */
    @PreAuthorize(MAY)
    public CursorPage<ChainEntry> entries(Long before, int size) {
        List<ChainEntry> found = store.before(before == null ? Long.MAX_VALUE : before, size + 1);
        if (found.size() <= size) {
            return CursorPage.of(found, size, null);
        }
        List<ChainEntry> page = found.subList(0, size);
        return CursorPage.of(page, size, Long.toString(page.getLast().seq()));
    }

    @PreAuthorize(MAY)
    public Overview start() {
        turnOn();
        return overview();
    }

    /** A destination receives the entries of the chain, so adding one turns it on. Nothing happens when it is on. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.feature.auditexport.AuditExportPermissions).FORWARD)")
    public void turnOnForDestination() {
        if (store.state().running()) {
            return;
        }
        try {
            turnOn();
        } catch (ConflictException e) {
            if (e.type() != AuditExportProblems.AUDIT_CHAIN_ON) {
                throw e;
            }
        }
    }

    private void turnOn() {
        String by = actors.resolve().displayName();
        Instant beginning = writer.beginning();
        // A verification takes this as the reason why older records have no entry.
        AuditEvent event = begin(START, beginning == null ? Map.of() : Map.of(RECORDS_FROM, beginning.toString()));
        ChainState state;
        try {
            state = changes.run(event, () -> writer.start(by, beginning));
        } catch (DataAccessException e) {
            if (LockTimeouts.is(e)) {
                throw new ConflictException(
                        AuditExportProblems.AUDIT_CHAIN_BUSY,
                        "Old audit records are being deleted at this moment, so nothing was changed. Try again in a"
                                + " minute.",
                        e);
            }
            throw e;
        }
        log.info("audit-chain on entry={}", state.headSeq());
    }

    @PreAuthorize(MAY)
    public Overview stop() {
        gatedStop(planStop());
        return overview();
    }

    private AuditChainStopParams planStop() {
        ChainState state = store.state();
        if (!state.running()) {
            throw new ConflictException(AuditExportProblems.AUDIT_CHAIN_OFF, "The audit chain is off already.");
        }
        requireNoDestination();
        return seen(state);
    }

    /** A paused one counts: it would never get what is recorded while the chain is off. */
    private void requireNoDestination() {
        if (destinations.count() > 0) {
            throw new ConflictException(
                    AuditExportProblems.AUDIT_CHAIN_NEEDED,
                    "Audit destinations receive the entries of the chain. Delete them before you turn it off.");
        }
    }

    /** What turning it off is pinned to: a chain that was turned off and on since is another decision. */
    @PreAuthorize(MAY)
    public String stateNow() {
        requireNoDestination();
        return SeenState.key(seen(store.state()));
    }

    private static AuditChainStopParams seen(ChainState state) {
        return new AuditChainStopParams(state.running() ? state.switchedAt().toString() : null);
    }

    /** Runs an approved request as its requester. */
    @PreAuthorize(MAY)
    public void replay(AuditChainStopParams p) {
        gatedStop(p);
    }

    @Gated(STOP)
    private ChainState gatedStop(AuditChainStopParams p) {
        return gate.run(Operation.of(p), () -> {
            String by = actors.resolve().displayName();
            AuditEvent event = begin("STOP_AUDIT_CHAIN", Map.of());
            ChainState state = changes.run(event, () -> {
                SeenState.requireSame(p, seen(store.lock()));
                requireNoDestination();
                return writer.stop(by);
            });
            log.info("audit-chain off entry={}", state.headSeq());
            return state;
        });
    }

    private AuditEvent begin(String action, Map<String, ?> params) {
        return audit.begin(actors.resolve(), action, TARGET_TYPE, TARGET, null, null, params, false);
    }
}
