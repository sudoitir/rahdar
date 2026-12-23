package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Evidence;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Finding;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Stage;
import io.github.sudoitir.rahdar.kernel.audit.AuditFeed;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.GivenOut;
import io.github.sudoitir.rahdar.kernel.auditfeed.HoldEvidence;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Checks the chain a page at a time (ADR-0306), in this order:
 *
 * <ol>
 *   <li>the chain itself: each entry follows the one before it, its hash matches its body, and the last is the head. What
 *       comes after says nothing when this does not hold, so the run ends there;
 *   <li>the chain against the audit trail: a record that was changed, deleted or put in. A changed one is chained again, so
 *       the entries of one record are compared with each other too;
 *   <li>the heads somebody kept elsewhere, which show that the newest entries were removed or the chain was written anew.
 * </ol>
 *
 * <p>Both the chain and the trail go on while this runs, and retention removes from both. What came after the run began is
 * left out by its number and its place in the trail. What retention removed is counted as not checked.
 */
@Component
@RequiredArgsConstructor
class Verifier {

    static final int PAGE = 500;

    /** How the data lifecycle records a purge, and the name of the trail's store. */
    static final String PURGE = "PURGE_STORE";

    static final String TRAIL_STORE = "audit";
    static final String CUTOFF = "cutoff";

    private final ChainStore store;
    private final AuditFeed feed;
    private final AuditFollowers followers;
    private final HoldEvidence holds;
    private final LifecycleRegistry stores;
    private final Clock clock;

    VerificationProgress begin() {
        ChainState state = store.state();
        return VerificationProgress.begin(state, store.newestPosition(state), clock.instant());
    }

    /** Checks one page more. */
    VerificationProgress step(VerificationProgress p, List<ChainHead> heads) {
        return switch (p.stage()) {
            case ENTRIES -> entries(p);
            case TRAIL -> trail(p);
            case HEADS -> heads(p, heads);
            case DONE -> p;
        };
    }

    // ---- the chain itself ----------------------------------------------------------------------------

    private VerificationProgress entries(VerificationProgress p) {
        List<ChainEntry> page = store.after(p.checkedTo(), p.headSeq(), PAGE);
        long seq = p.checkedTo();
        String hash = p.checkedHash();
        long gaps = p.gaps();
        long uncounted = p.uncountedGaps();
        long lost = p.lost();
        Instant youngest = p.youngest();
        List<ChainEntry> late = new ArrayList<>();
        for (ChainEntry entry : page) {
            if (entry.seq() != seq + 1) {
                return missing(p, seq, hash, AuditChainFindingCode.ENTRY_MISSING);
            }
            if (!entry.prevHash().equals(hash)) {
                return broken(p, seq, hash, AuditChainFindingCode.LINK_BROKEN);
            }
            if (!intact(entry)) {
                return broken(p, seq, hash, AuditChainFindingCode.ENTRY_CHANGED);
            }
            if (entry.kind() == AuditChainEntryKind.GAP) {
                Long count = Canonical.lost(entry.body());
                gaps++;
                uncounted += count == null ? 1 : 0;
                lost += count == null ? 0 : count;
            }
            if (entry.kind() == AuditChainEntryKind.EVENT) {
                if (youngest != null && entry.ts().isBefore(youngest.minus(ChainRetention.LEAST))) {
                    late.add(entry);
                }
                youngest = youngest == null || entry.ts().isAfter(youngest) ? entry.ts() : youngest;
            }
            seq = entry.seq();
            hash = entry.hash();
        }
        VerificationProgress checked = p.toBuilder()
                .checkedTo(seq)
                .checkedHash(hash)
                .gaps(gaps)
                .uncountedGaps(uncounted)
                .lost(lost)
                .youngest(youngest)
                // Retention can have removed the entry of what the record said before, so that it was changed in between
                // would not be seen. One that is pending first is no exception: it can have been made so.
                .notProvable(p.notProvable() + store.countOldestOfTheirRecord(late))
                .build();
        if (page.size() == PAGE) {
            return checked;
        }
        if (seq != p.headSeq()) {
            return missing(checked, seq, hash, AuditChainFindingCode.NEWEST_MISSING);
        }
        if (!hash.equals(p.headHash())) {
            return checked.with(new Finding(AuditChainFindingCode.HEAD_CHANGED, seq, null)).toBuilder()
                    .stage(Stage.DONE)
                    .build();
        }
        return checked.toBuilder().stage(Stage.TRAIL).build();
    }

    private static boolean intact(ChainEntry entry) {
        if (!entry.hash().equals(ChainEntry.hash(entry.prevHash(), entry.body()))) {
            return false;
        }
        return switch (entry.kind()) {
            case EVENT -> Canonical.isAbout(entry.body(), entry.eventId(), entry.position(), entry.ts());
            case ANCHOR -> Canonical.isAnchor(entry);
            case GAP -> Canonical.isGap(entry);
        };
    }

    /**
     * The entry after {@code seq} is not there. When retention removed it since this run began, the run starts again at
     * the oldest entry left, so that what it says it checked has no hole.
     */
    private VerificationProgress missing(VerificationProgress p, long seq, String hash, AuditChainFindingCode code) {
        ChainState now = store.state();
        if (now.firstSeq() <= seq + 1) {
            return broken(p, seq, hash, code);
        }
        boolean allRemoved = now.firstSeq() > p.headSeq();
        return p.toBuilder()
                .firstSeq(now.firstSeq())
                .checkedTo(now.firstSeq() - 1)
                .checkedHash(now.boundaryHash())
                .gaps(0)
                .uncountedGaps(0)
                .lost(0)
                .youngest(null)
                .notProvable(0)
                .stage(allRemoved ? Stage.TRAIL : Stage.ENTRIES)
                .build();
    }

    private static VerificationProgress broken(
            VerificationProgress p, long seq, String hash, AuditChainFindingCode code) {
        return p.with(new Finding(code, seq + 1, null)).toBuilder()
                .checkedTo(seq)
                .checkedHash(hash)
                .stage(Stage.DONE)
                .build();
    }

    // ---- the chain against the trail -----------------------------------------------------------------

    /** Both are read by the id of the record, up to the id that both pages reach. */
    private VerificationProgress trail(VerificationProgress p) {
        List<AuditRecord> records = feed.byId(p.afterEventId(), PAGE);
        List<Long> ids = store.eventIds(p.afterEventId(), p.headSeq(), PAGE);
        long through = Math.min(
                records.size() == PAGE ? records.getLast().id() : Long.MAX_VALUE,
                ids.size() == PAGE ? ids.getLast() : Long.MAX_VALUE);
        Map<Long, AuditRecord> unseen = records.stream()
                .filter(r -> r.id() <= through)
                .collect(Collectors.toMap(AuditRecord::id, Function.identity(), (x, _) -> x, LinkedHashMap::new));
        List<ChainEntry> versions = store.versions(p.afterEventId(), through, p.headSeq());
        // Read after the pages: retention changes them in the transaction in which it removes something.
        Reach reach = new Reach(p, store.state(), followers.removedThrough().orElse(null), followers.givenOut());
        List<ChainEntry> purged = new ArrayList<>();
        VerificationProgress next = p;
        for (int i = 0; i < versions.size(); ) {
            ChainEntry newest = versions.get(i);
            String content = Canonical.contentOf(newest.body());
            for (i++; i < versions.size() && versions.get(i).eventId().equals(newest.eventId()); i++) {
                String before = content;
                newest = versions.get(i);
                content = Canonical.contentOf(newest.body());
                if (!Canonical.canBecome(before, content)) {
                    next = next.with(
                            new Finding(AuditChainFindingCode.RECORD_REWRITTEN, newest.seq(), newest.eventId()));
                }
            }
            AuditRecord record = unseen.remove(newest.eventId());
            if (record != null) {
                next = compared(next, record, newest, content, reach);
            } else if (reach.purgedFromTrail(newest.ts())) {
                purged.add(newest);
            } else {
                next = deleted(next, newest);
            }
        }
        next = unlessHeld(next, purged);
        for (AuditRecord record : unseen.values()) {
            next = withoutEntry(next, record, reach);
        }
        next = next.toBuilder().evidence(reach.evidence).build();
        return through == Long.MAX_VALUE
                ? next.toBuilder().stage(Stage.HEADS).build()
                : next.toBuilder().afterEventId(through).build();
    }

    private static VerificationProgress compared(
            VerificationProgress p, AuditRecord record, ChainEntry entry, String entryContent, Reach reach) {
        if (!reach.given.includes(record.position())) {
            return p.with(new Finding(AuditChainFindingCode.RECORD_OUT_OF_REACH, entry.seq(), record.id()));
        }
        String content = Canonical.contentOf(record);
        if (record.position().compareTo(p.newest()) > 0) {
            // Its newest state is not chained yet, but not every state can follow the one that is.
            return Canonical.canBecome(entryContent, content)
                    ? p.toBuilder().later(p.later() + 1).build()
                    : p.with(new Finding(AuditChainFindingCode.RECORD_CHANGED, entry.seq(), record.id()));
        }
        if (!entryContent.equals(content)) {
            return p.with(new Finding(AuditChainFindingCode.RECORD_CHANGED, entry.seq(), record.id()));
        }
        Instant at = record.ts();
        return p.toBuilder()
                .records(p.records() + 1)
                .recordsFrom(p.recordsFrom() == null || at.isBefore(p.recordsFrom()) ? at : p.recordsFrom())
                .recordsTo(p.recordsTo() == null || at.isAfter(p.recordsTo()) ? at : p.recordsTo())
                .build();
    }

    /** Entries whose records a purge can have removed: unless a legal hold was there before it. */
    private VerificationProgress unlessHeld(VerificationProgress p, List<ChainEntry> purged) {
        Set<Long> held = holds.keptFromTheStart(
                purged.stream().map(Canonical::gone).toList(),
                stores.require(TRAIL_STORE).def().minRetention());
        VerificationProgress next = p;
        for (ChainEntry entry : purged) {
            next = held.contains(entry.eventId())
                    ? deleted(next, entry)
                    : next.toBuilder().removed(next.removed() + 1).build();
        }
        return next;
    }

    private static VerificationProgress deleted(VerificationProgress p, ChainEntry entry) {
        return p.with(new Finding(AuditChainFindingCode.RECORD_DELETED, entry.seq(), entry.eventId()));
    }

    /** A record of the trail that has no entry among those the run looks at. */
    private VerificationProgress withoutEntry(VerificationProgress p, AuditRecord record, Reach reach) {
        if (!reach.given.includes(record.position())) {
            return p.with(new Finding(
                    AuditChainFindingCode.RECORD_OUT_OF_REACH, store.seqAfter(record.position()), record.id()));
        }
        if (record.position().compareTo(p.newest()) > 0) {
            boolean recent = record.ts().isAfter(p.begunAt().minus(VerificationProgress.GRACE))
                    && record.ts().isBefore(reach.given.at().plus(VerificationProgress.GRACE));
            return recent
                    ? p.toBuilder().later(p.later() + 1).build()
                    : p.toBuilder().overdue(p.overdue() + 1).build();
        }
        if (record.position().compareTo(reach.state.purgedPosition()) > 0) {
            return p.with(new Finding(
                    AuditChainFindingCode.RECORD_NOT_CHAINED, store.seqAfter(record.position()), record.id()));
        }
        return reach.outOfChain(record.ts())
                ? p.toBuilder().withoutEntry(p.withoutEntry() + 1).build()
                : p.with(new Finding(AuditChainFindingCode.ENTRY_REMOVED, reach.state.firstSeq(), record.id()));
    }

    /**
     * What retention can have removed. The marks it leaves in its own tables can be changed by whoever deletes a record, so
     * they are not enough: a purge also has an audit record that names its cutoff, and so has turning the chain on. Those
     * are read when something is missing that is not explained by what is known, and only once until a mark moves.
     */
    private final class Reach {

        private final ChainState state;
        private final Instant removedThrough;
        private final GivenOut given;
        private Evidence evidence;

        /** @param removedThrough null when nothing was removed */
        Reach(VerificationProgress p, ChainState state, Instant removedThrough, GivenOut given) {
            this.state = state;
            this.removedThrough = removedThrough;
            this.given = given;
            this.evidence = p.evidence();
        }

        boolean purgedFromTrail(Instant at) {
            return reaches(removedThrough, at) && explained(e -> reaches(e.trailPurgedTo(), at));
        }

        /** The audit record of an old purge may itself be gone, but only with everything that is older. */
        boolean outOfChain(Instant at) {
            return explained(e -> reaches(e.chainPurgedTo(), at) || reaches(e.trailPurgedTo(), at));
        }

        private boolean explained(Predicate<Evidence> by) {
            if (evidence != null && by.test(evidence)) {
                return true;
            }
            if (evidence != null
                    && evidence.firstSeq() == state.firstSeq()
                    && Objects.equals(evidence.trailMark(), removedThrough)) {
                return false;
            }
            evidence = new Evidence(
                    followers
                            .latest(
                                    PURGE,
                                    TRAIL_STORE,
                                    CUTOFF,
                                    stores.require(TRAIL_STORE).def().minRetention())
                            .orElse(null),
                    Stream.of(
                                    followers.latest(PURGE, ChainRetention.ID, CUTOFF, ChainRetention.LEAST),
                                    followers.latest(
                                            AuditChain.START,
                                            AuditChain.TARGET,
                                            AuditChain.RECORDS_FROM,
                                            ChainRetention.LEAST))
                            .flatMap(Optional::stream)
                            .max(Comparator.naturalOrder())
                            .orElse(null),
                    removedThrough,
                    state.firstSeq());
            return by.test(evidence);
        }

        private static boolean reaches(Instant to, Instant at) {
            return to != null && !at.isAfter(to);
        }
    }

    // ---- the heads kept elsewhere --------------------------------------------------------------------

    private VerificationProgress heads(VerificationProgress p, List<ChainHead> heads) {
        Map<Long, String> hashes = heads.isEmpty()
                ? Map.of()
                : store.hashes(heads.stream().map(ChainHead::seq).toList());
        ChainState now = store.state();
        VerificationProgress next = p;
        for (ChainHead head : heads) {
            long oldest = now.firstSeq() - 1;
            String here = head.seq() == oldest ? now.boundaryHash() : hashes.get(head.seq());
            if (head.seq() > p.headSeq()) {
                next = next.with(new Finding(AuditChainFindingCode.HEAD_BEYOND, head.seq(), null));
            } else if (head.hash().equals(here)) {
                next = next.toBuilder().headsMatched(next.headsMatched() + 1).build();
            } else if (head.seq() < oldest) {
                next = next.toBuilder().headsTooOld(next.headsTooOld() + 1).build();
            } else {
                next = next.with(new Finding(AuditChainFindingCode.HEAD_DIFFERS, head.seq(), null));
            }
        }
        return next.toBuilder().stage(Stage.DONE).build();
    }
}
