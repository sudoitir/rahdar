package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditFeed;
import io.github.sudoitir.rahdar.kernel.audit.AuditGap;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Adds the audit trail to the chain, in commit order (ADR-0304). A batch, the new head and the new place in the trail are
 * written in one transaction under the chain's lock. So whichever replica runs, and wherever it stops, no record is
 * chained twice and no number is missing.
 *
 * <p>Nothing here writes an audit record, or the chain would feed itself. A failure is logged by its kind only: the
 * message of a database error can quote the record.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class ChainWriter {

    static final int BATCH = 500;
    static final int MAX_BATCHES = 20;

    private final ChainStore store;
    private final AuditFollowers followers;
    private final AuditFeed feed;
    private final TransactionTemplate transactions;
    private final LifecycleRegistry stores;
    private final Clock clock;

    /** The {@code audit-chain} job. While the chain is off it reads one row. */
    void tick() {
        if (!store.state().running() || !followers.due(AuditExportModule.ID)) {
            return;
        }
        try {
            for (int i = 0; i < MAX_BATCHES && !Thread.currentThread().isInterrupted() && appendBatch(); i++) {
                // next batch
            }
        } catch (RuntimeException e) {
            String kind = e.getClass().getSimpleName();
            log.warn("audit-chain not continued: {}; it is tried again", kind);
            followers.failed(AuditExportModule.ID, kind);
        }
    }

    /** Whether it added a full batch, so that more is probably waiting. */
    boolean appendBatch() {
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            ChainState state = store.lock();
            if (!state.running()) {
                return false;
            }
            Appender appender = new Appender(state);
            // Nobody waits for the chain when the feature was switched off meanwhile.
            AuditPosition from = followers.lock(AuditExportModule.ID).orElseGet(() -> follow(state, appender));
            followers.takeGap(AuditExportModule.ID).ifPresent(appender::gap);
            List<AuditRecord> records = feed.after(from, BATCH);
            if (!records.isEmpty()) {
                AuditPosition to = records.getLast().position();
                // Empty, unless the chain was filled from elsewhere and is further than its place in the trail.
                Set<AuditPosition> chained = store.chained(from, to);
                records.stream().filter(r -> !chained.contains(r.position())).forEach(appender::event);
                followers.advance(AuditExportModule.ID, to);
            }
            appender.save();
            return records.size() == BATCH;
        }));
    }

    /**
     * When the oldest record was written that a new chain begins with: one that is older would lose its entry to the next
     * purge. Null when the chain has begun already, and when it keeps everything.
     */
    Instant beginning() {
        return store.state().headSeq() > 0
                ? null
                : stores.retention(ChainRetention.ID)
                        .map(kept -> now().minus(kept))
                        .orElse(null);
    }

    /**
     * Runs in the caller's transaction.
     *
     * @param beginning what {@link #beginning} answered
     */
    ChainState start(String by, Instant beginning) {
        ChainState state = store.lock();
        if (state.running()) {
            throw new ConflictException(AuditExportProblems.AUDIT_CHAIN_ON, "The audit chain is on already.");
        }
        if (state.headSeq() == 0 && beginning != null) {
            store.saveBeginning(followers.before(beginning));
            state = store.state();
        }
        Appender appender = new Appender(state);
        if (followers.lock(AuditExportModule.ID).isEmpty()) {
            follow(state, appender);
        }
        appender.save();
        store.saveRunning(true, now(), by);
        return store.state();
    }

    /** Runs in the caller's transaction. What is known to be lost is still written down. */
    ChainState stop(String by) {
        ChainState state = store.lock();
        if (!state.running()) {
            throw new ConflictException(AuditExportProblems.AUDIT_CHAIN_OFF, "The audit chain is off already.");
        }
        Appender appender = new Appender(state);
        if (followers.lock(AuditExportModule.ID).isPresent()) {
            followers.takeGap(AuditExportModule.ID).ifPresent(appender::gap);
        }
        appender.save();
        followers.unfollow(AuditExportModule.ID);
        store.saveRunning(false, now(), by);
        return store.state();
    }

    /**
     * Goes on where the chain ends, or begins where it was told to. While nobody waited for the chain,
     * retention may have removed records it never saw. Then it says so; how many is not known.
     */
    private AuditPosition follow(ChainState state, Appender appender) {
        AuditPosition from = store.newestPosition(state);
        Optional<Instant> removed = followers.follow(AuditExportModule.ID, from);
        if (state.accountedTo() != null) {
            removed.filter(at -> at.isAfter(state.accountedTo()))
                    .ifPresent(at -> appender.lost(null, state.accountedTo(), at));
        }
        return from;
    }

    /** As the database keeps it. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** The entries one transaction adds. */
    private final class Appender {

        private final List<ChainEntry> added = new ArrayList<>();
        private long seq;
        private String hash;
        private Instant accountedTo;

        Appender(ChainState state) {
            seq = state.headSeq();
            hash = state.headHash();
            accountedTo = state.accountedTo();
        }

        void event(AuditRecord r) {
            add(AuditChainEntryKind.EVENT, r.position(), r.id(), r.ts(), Canonical.of(r));
            account(r.ts());
        }

        void gap(AuditGap gap) {
            lost(gap.count(), gap.from(), gap.to());
        }

        /** @param count null when it is not known */
        void lost(Long count, Instant from, Instant to) {
            Map<String, Object> body = new HashMap<>();
            body.put("count", count);
            body.put("from", from.toString());
            body.put("to", to.toString());
            add(AuditChainEntryKind.GAP, null, null, now(), Canonical.json(body));
            account(to);
            log.warn(
                    "audit-chain gap entry={} records={}: retention removed them before they were chained",
                    seq,
                    count == null ? "unknown" : count);
        }

        private void add(AuditChainEntryKind kind, AuditPosition position, Long eventId, Instant ts, String body) {
            String next = ChainEntry.hash(hash, body);
            added.add(new ChainEntry(++seq, kind, position, eventId, ts, hash, next, body));
            hash = next;
        }

        private void account(Instant at) {
            if (accountedTo == null || at.isAfter(accountedTo)) {
                accountedTo = at;
            }
        }

        void save() {
            if (!added.isEmpty()) {
                store.add(added);
                store.saveHead(seq, hash, accountedTo);
            }
        }
    }
}
