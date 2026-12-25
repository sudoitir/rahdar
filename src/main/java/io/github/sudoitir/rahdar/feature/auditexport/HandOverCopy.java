package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.IncomingChain.Compared;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Chain;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.Entry;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper.EntryKind;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.GivenOut;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditKeepers;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeeperUnavailableException;
import io.github.sudoitir.rahdar.kernel.auditfeed.KeptHolds;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Copies the chain of a plugin that hands over (ADR-0308): a batch, and how far it is, in one transaction, so it goes on where
 * it was cut off, on whichever replica. Every number and hash is checked on the way, and then what is here is verified. It rests as long as it worked, because
 * nobody waits for it and the plugin and the database have other things to do. With each run the plugin's holds are kept here
 * as they are now.
 *
 * <p>Nothing here writes an audit record: each one would be another entry to copy.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class HandOverCopy {

    static final int BATCH = 500;

    private static final int COMPARE = 5000;
    private static final Duration RUN = Duration.ofSeconds(20);
    private static final Duration LONGEST_REST = Duration.ofMillis(500);

    private final AuditHandOvers handOvers;
    private final AuditKeepers keepers;
    private final KeptHolds holds;
    private final IncomingChain incoming;
    private final IncomingVerification verification;
    private final AuditFollowers followers;
    private final TransactionTemplate transactions;

    /** The chain is not one: a number is missing or a hash is not what it has to be. Nothing after it can be copied. */
    static final class BrokenChainException extends RuntimeException {
        BrokenChainException(long seq) {
            this(seq, "does not follow from the one before it, so the chain was changed");
        }

        BrokenChainException(long seq, String why) {
            super("Entry " + seq + " of its chain " + why + " and cannot be gone on with. Verify it in the plugin.");
        }
    }

    /** The {@code audit-hand-over} job. */
    void tick() {
        List<HandOver> open = handOvers.all().stream().filter(h -> !h.done()).toList();
        if (open.isEmpty()) {
            clearUnlessWanted();
        }
        for (HandOver handOver : open) {
            if (keepers.isRunning(handOver.pluginId())) {
                run(handOver.pluginId());
            }
        }
    }

    private void clearUnlessWanted() {
        try {
            transactions.executeWithoutResult(_ -> incoming.clearUnlessWanted());
        } catch (RuntimeException e) {
            log.warn(
                    "audit-hand-over what was copied could not be deleted: {}; it is tried again",
                    e.getClass().getSimpleName());
        }
    }

    private void run(String pluginId) {
        try {
            keepHolds(pluginId);
            long until = System.nanoTime() + RUN.toNanos();
            boolean more = true;
            while (more && System.nanoTime() < until && !Thread.currentThread().isInterrupted()) {
                long began = System.nanoTime();
                more = copyBatch(pluginId);
                rest(System.nanoTime() - began);
            }
            compare(pluginId, until);
            more = true;
            while (more && System.nanoTime() < until && !Thread.currentThread().isInterrupted()) {
                long began = System.nanoTime();
                more = verification.step(pluginId);
                rest(System.nanoTime() - began);
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } catch (KeeperUnavailableException | BrokenChainException | ConflictException e) {
            handOvers.problem(pluginId, e.getMessage());
        } catch (RuntimeException e) {
            // The message of a database error can quote a record.
            log.warn(
                    "audit-hand-over plugin={} not continued: {}; it is tried again",
                    pluginId,
                    e.getClass().getSimpleName());
            handOvers.problem(pluginId, "The copy failed (" + e.getClass().getSimpleName() + ") and is tried again.");
        }
    }

    private static void rest(long worked) throws InterruptedException {
        Thread.sleep(Duration.ofNanos(Math.min(worked, LONGEST_REST.toNanos())));
    }

    void keepHolds(String pluginId) {
        List<AuditKeeper.Hold> now = keepers.ask(pluginId, "holds", AuditKeeper::holds);
        transactions.executeWithoutResult(_ -> {
            if (handOvers.find(pluginId).filter(h -> !h.done()).isPresent()) {
                holds.keep(pluginId, now);
            }
        });
    }

    /** Whether it copied a full batch, so that more is probably there. */
    boolean copyBatch(String pluginId) {
        HandOver from = handOvers.find(pluginId).filter(h -> !h.done()).orElse(null);
        if (from == null) {
            return false;
        }
        List<Entry> found = keepers.ask(pluginId, "entries", keeper -> keeper.entries(from.copiedSeq(), BATCH));
        if (found.isEmpty()) {
            return false;
        }
        if (found.getFirst().seq() != from.copiedSeq() + 1) {
            return beginAgain(from);
        }
        List<ChainEntry> entries = checked(from, found);
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!stands(from)) {
                return false;
            }
            try {
                incoming.add(entries);
            } catch (DuplicateKeyException _) {
                throw new BrokenChainException(from.copiedSeq() + 1, "or one soon after it repeats a record");
            }
            handOvers.copied(
                    pluginId, entries.getLast().seq(), entries.getLast().hash());
            return entries.size() == BATCH;
        }));
    }

    /** Another replica, or somebody who gave up, can have been faster. */
    private boolean stands(HandOver seen) {
        return handOvers
                .lock(seen.pluginId())
                .filter(now -> !now.done() && now.copiedSeq() == seen.copiedSeq() && now.firstSeq() == seen.firstSeq())
                .isPresent();
    }

    /** The plugin's retention removed entries before they were copied, so what is here has no connection to the rest. */
    private boolean beginAgain(HandOver from) {
        Chain chain =
                keepers.ask(from.pluginId(), "chain", keeper -> keeper.keeping().chain());
        if (chain.firstSeq() <= from.copiedSeq() + 1) {
            throw new BrokenChainException(from.copiedSeq() + 1);
        }
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!stands(from)) {
                return false;
            }
            incoming.clear();
            handOvers.restart(from.pluginId(), chain.firstSeq(), chain.boundaryHash(), chain.purged());
            log.info("audit-hand-over plugin={} begins again at entry={}", from.pluginId(), chain.firstSeq());
            return true;
        }));
    }

    /**
     * What a verification asks of each entry first is asked here: when this does not hold it says nothing about any entry after
     * it, so such a chain cannot be gone on with. What only the trail tells is for {@link IncomingVerification}. The kind and the position are not hashed, so they can be wrong although every hash is right.
     */
    private List<ChainEntry> checked(HandOver from, List<Entry> found) {
        GivenOut given = followers.givenOut();
        List<ChainEntry> entries = new ArrayList<>(found.size());
        long seq = from.copiedSeq();
        String hash = from.copiedHash();
        for (Entry entry : found) {
            seq++;
            if (entry.seq() != seq || !hash.equals(entry.prevHash())) {
                throw new BrokenChainException(seq);
            }
            boolean event = entry.kind() == EntryKind.EVENT;
            ChainEntry checked = new ChainEntry(
                    seq,
                    AuditChainEntryKind.valueOf(entry.kind().name()),
                    event ? entry.position() : null,
                    event ? entry.eventId() : null,
                    entry.ts(),
                    entry.prevHash(),
                    entry.hash(),
                    entry.body());
            if (!checked.intact()) {
                throw new BrokenChainException(seq, "is not what it says it is, so the chain was changed");
            }
            if (event && !given.includes(entry.position())) {
                throw new BrokenChainException(seq, "is about a record at a place that the audit trail never gave out");
            }
            entries.add(checked);
            hash = entry.hash();
        }
        return entries;
    }

    /**
     * Looks for the records of the product's own chain in the copy and remembers how far all of them are there, so that little is
     * left for the switch.
     */
    void compare(String pluginId, long untilNanos) {
        while (true) {
            HandOver now = handOvers.find(pluginId).filter(h -> !h.done()).orElse(null);
            if (now == null) {
                return;
            }
            Compared compared = incoming.compare(now.comparedSeq(), COMPARE, false);
            if (compared.through() > now.comparedSeq()) {
                handOvers.compared(pluginId, compared.through());
            }
            if (!compared.all() || !compared.more() || System.nanoTime() > untilNanos) {
                return;
            }
        }
    }
}
