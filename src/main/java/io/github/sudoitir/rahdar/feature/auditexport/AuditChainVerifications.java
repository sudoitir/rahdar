package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Stage;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Verification of the audit chain, in the background and one at a time (ADR-0306). Asking for it stores a run; a job goes
 * on with it for some seconds at a time until it has read everything, so it neither fills a request nor the database.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuditChainVerifications {

    public static final int MAX_HEADS = 1000;

    /** How long one tick of the job goes on. */
    static final Duration SLICE = Duration.ofSeconds(20);

    /** After this long nobody is about to give the audit event of a run that ended its outcome. */
    private static final Duration UNRECORDED = Duration.ofMinutes(1);

    /** Whoever began this long after a switch can still have read the chain from before it. */
    private static final Duration SWITCHING = Duration.ofMinutes(1);

    private static final String REPLACED =
            "The chain it began on was replaced by the one that a plugin handed over. Verify the chain again.";

    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final String MAY = AuditChain.MAY;

    private final VerificationStore store;
    private final Verifier verifier;
    private final ChainStore chain;
    private final AuditHandOvers handOvers;
    private final TransactionTemplate transactions;
    private final AuditService audit;
    private final ActorResolver actors;
    private final Clock clock;

    /** @param heads what the chain is compared with besides the audit trail; may be empty */
    @PreAuthorize(MAY)
    public Verification request(List<ChainHead> heads) {
        List<ChainHead> asked = checked(heads);
        VerificationProgress begin = verifier.begin();
        if (begin.headSeq() == 0) {
            throw new ConflictException(AuditExportProblems.AUDIT_CHAIN_EMPTY, "The audit chain has no entries yet.");
        }
        if (store.running().isPresent()) {
            throw running();
        }
        UUID id = Ids.v7();
        String by = actors.resolve().displayName();
        AuditEvent event = audit.begin(
                actors.resolve(),
                "VERIFY_AUDIT_CHAIN",
                AuditChain.TARGET_TYPE,
                AuditChain.TARGET,
                null,
                null,
                Map.of("verification", id.toString(), "headEntry", begin.headSeq(), "givenHeads", asked.size()),
                false);
        try {
            // Under the lock, so that the chain it begins on is not replaced by that of a plugin before it can be seen
            // here.
            transactions.executeWithoutResult(_ -> {
                chain.lock();
                store.add(new Verification(
                        id,
                        AuditVerificationStatus.RUNNING,
                        by,
                        now(),
                        null,
                        asked,
                        verifier.begin(),
                        event.getId(),
                        0));
            });
        } catch (DuplicateKeyException _) {
            ConflictException refusal = running();
            audit.refuse(event, refusal.getMessage());
            throw refusal;
        } catch (RuntimeException e) {
            audit.fail(event, e.getClass().getSimpleName());
            throw e;
        }
        return require(id);
    }

    /** The newest first. {@code before} is the id of the last one of the page before. */
    @PreAuthorize(MAY)
    public CursorPage<Verification> list(UUID before, int size) {
        List<Verification> found = store.list(before, size + 1);
        if (found.size() <= size) {
            return CursorPage.of(found, size, null);
        }
        List<Verification> page = found.subList(0, size);
        return CursorPage.of(page, size, page.getLast().id().toString());
    }

    @PreAuthorize(MAY)
    public Verification get(UUID id) {
        return require(id);
    }

    @PreAuthorize(MAY)
    public Verification cancel(UUID id) {
        require(id);
        if (!store.finish(id, AuditVerificationStatus.CANCELLED, now())) {
            throw new ConflictException(
                    AuditExportProblems.AUDIT_VERIFICATION_ENDED, "This verification has ended already.");
        }
        Verification cancelled = require(id);
        end(cancelled, "Cancelled by " + actors.resolve().displayName() + ".");
        return cancelled;
    }

    /** The {@code audit-chain-verification} job: goes on with the run there is, a page at a time. */
    void tick() {
        for (Verification ended : store.unrecorded(now().minus(UNRECORDED))) {
            end(ended, reason(ended));
        }
        long until = System.nanoTime() + SLICE.toNanos();
        Verification run = store.running().orElse(null);
        while (run != null
                && System.nanoTime() < until
                && !Thread.currentThread().isInterrupted()) {
            run = goOn(run);
        }
    }

    /** One page; null when the run ended, or is no longer this replica's. */
    private Verification goOn(Verification run) {
        try {
            if (beganOnAnotherChain(run)) {
                store.finish(run.id(), AuditVerificationStatus.CANCELLED, now());
                end(require(run.id()), REPLACED);
                return null;
            }
            VerificationProgress next = verifier.step(run.progress(), run.heads());
            if (!store.save(run, next)) {
                return null;
            }
            if (next.stage() != Stage.DONE) {
                return store.get(run.id()).orElse(null);
            }
            end(run.id(), Verification.verdict(next));
        } catch (RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) {
                return null; // Rahdar stops; the run goes on after that
            }
            // By its kind only: the message of an error can quote an audit record.
            log.warn(
                    "audit-chain verification failed id={}: {}",
                    run.id(),
                    e.getClass().getSimpleName());
            end(run.id(), AuditVerificationStatus.FAILED);
        }
        return null;
    }

    /**
     * One that a release asked for which does not take the lock can have begun on the chain that a plugin's then took the place
     * of. That says nothing about the chain there is now.
     */
    private boolean beganOnAnotherChain(Verification run) {
        VerificationProgress p = run.progress();
        return handOvers.all().stream()
                        .anyMatch(h -> h.done() && h.doneAt().plus(SWITCHING).isAfter(p.begunAt()))
                && !p.headHash().equals(chain.hashes(List.of(p.headSeq())).get(p.headSeq()));
    }

    private void end(UUID id, AuditVerificationStatus status) {
        if (!store.finish(id, status, now())) {
            return;
        }
        Verification ended = require(id);
        VerificationProgress p = ended.progress();
        if (status == AuditVerificationStatus.BROKEN) {
            log.warn(
                    "audit-chain broken verification={} findings={} first={} entry={}",
                    id,
                    p.findings(),
                    p.finding().code(),
                    p.finding().seq());
        }
        end(ended, reason(ended));
    }

    /** Why it did not end well; null when all that was checked holds. */
    private static String reason(Verification ended) {
        return switch (ended.status()) {
            case BROKEN -> ended.progress().finding().text();
            case FAILED -> "The verification could not go on.";
            case CANCELLED -> "Cancelled.";
            default -> null;
        };
    }

    /** @param error null when all that was checked holds */
    private void end(Verification run, String error) {
        VerificationProgress p = run.progress();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("status", run.status().name());
        detail.put("entriesFrom", p.firstSeq());
        detail.put("entriesTo", p.checkedTo());
        detail.put("records", p.records());
        detail.put("findings", p.findings());
        audit.byId(run.auditEventId())
                .ifPresent(event -> audit.finish(event, error != null, p.entries(), error, detail));
        store.recorded(run.id());
    }

    private Verification require(UUID id) {
        return store.get(id).orElseThrow(() -> new NotFoundException("Audit chain verification", id));
    }

    private static ConflictException running() {
        return new ConflictException(
                AuditExportProblems.AUDIT_VERIFICATION_RUNNING,
                "A verification of the audit chain is running already.");
    }

    private static List<ChainHead> checked(List<ChainHead> heads) {
        List<ChainHead> asked = heads == null ? List.of() : heads;
        boolean valid = asked.size() <= MAX_HEADS
                && asked.stream()
                        .allMatch(h -> h != null
                                && h.seq() >= 1
                                && h.hash() != null
                                && HASH.matcher(h.hash()).matches());
        if (!valid) {
            throw new IllegalArgumentException("heads must be at most " + MAX_HEADS
                    + ", each with the number of an entry from 1 on and its hash of 64 lower-case hex digits.");
        }
        return asked;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
