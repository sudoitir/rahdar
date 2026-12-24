package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Finding;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Removals;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Stage;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Waiting;
import io.github.sudoitir.rahdar.kernel.audit.AuditFeed;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.GivenOut;
import io.github.sudoitir.rahdar.kernel.auditfeed.HoldEvidence;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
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

    private final ReadableChain store;
    private final AuditFeed feed;
    private final AuditFollowers followers;
    private final HoldEvidence holds;
    private final LifecycleRegistry stores;
    private final Clock clock;

    /** The same checks of another chain against the same audit trail. */
    Verifier of(ReadableChain chain) {
        return new Verifier(chain, feed, followers, holds, stores, clock);
    }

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
        Removals removals = p.removals();
        List<ChainEntry> late = new ArrayList<>();
        for (ChainEntry entry : page) {
            if (entry.seq() != seq + 1) {
                return missing(p, seq, hash, AuditChainFindingCode.ENTRY_MISSING);
            }
            if (!entry.prevHash().equals(hash)) {
                return broken(p, seq, hash, AuditChainFindingCode.LINK_BROKEN);
            }
            if (!entry.intact()) {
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
                removals = removals.and(trailPurged(entry), chainPurged(entry));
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
                .removals(removals)
                // Retention can have removed the entry of what the record said before, so a change in between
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

    /** Up to when this entry says that a purge removed audit records; null when it says nothing of it. */
    private Instant trailPurged(ChainEntry entry) {
        return named(entry, PURGE, TRAIL_STORE, CUTOFF, leastOfTheTrail());
    }

    /** The same for entries. Turning the chain on says from when on there are any. */
    private Instant chainPurged(ChainEntry entry) {
        Instant purged = named(entry, PURGE, ChainRetention.ID, CUTOFF, ChainRetention.LEAST);
        return purged != null
                ? purged
                : named(entry, AuditChain.START, AuditChain.TARGET, AuditChain.RECORDS_FROM, ChainRetention.LEAST);
    }

    private Instant named(ChainEntry entry, String action, String target, String param, Duration least) {
        Instant named = Canonical.named(entry.body(), action, target, param);
        return named != null
                        && AuditFollowers.canName(
                                named, least, entry.ts(), followers.givenOut().at())
                ? named
                : null;
    }

    private Duration leastOfTheTrail() {
        return stores.require(TRAIL_STORE).def().minRetention();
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
        List<AuditRecord> records = feed.byId(p.fromEventId(), PAGE);
        List<Long> ids = store.eventIds(p.fromEventId(), p.headSeq(), PAGE);
        long through = Math.min(
                records.size() >= PAGE ? records.getLast().id() : Long.MAX_VALUE,
                ids.size() == PAGE ? ids.getLast() : Long.MAX_VALUE);
        // Nothing keeps two records from having the same id.
        Map<Long, List<AuditRecord>> unseen = records.stream()
                .filter(r -> r.id() <= through)
                .collect(Collectors.groupingBy(AuditRecord::id, LinkedHashMap::new, Collectors.toList()));
        List<ChainEntry> versions = store.versions(p.fromEventId(), through, p.headSeq());
        // Read after the pages: retention changes them in the transaction in which it removes something.
        Reach reach = new Reach(p, store.state(), followers.removedThrough().orElse(null), followers.givenOut());
        Map<Explained, List<ChainEntry>> gone = new EnumMap<>(Explained.class);
        VerificationProgress next = p;
        for (int i = 0; i < versions.size(); ) {
            ChainEntry newest = versions.get(i);
            String content = Canonical.contentOf(newest.body());
            for (i++; i < versions.size() && versions.get(i).eventId().equals(newest.eventId()); i++) {
                String before = content;
                newest = versions.get(i);
                content = Canonical.contentOf(newest.body());
                // Both entries are of the chain, so the run before has seen it when it has seen the later one.
                if (newest.seq() > p.knownTo() && !Canonical.canBecome(before, content)) {
                    next = next.with(
                            new Finding(AuditChainFindingCode.RECORD_REWRITTEN, newest.seq(), newest.eventId()));
                }
            }
            List<AuditRecord> same = unseen.remove(newest.eventId());
            if (same != null) {
                next = compared(next, writtenAt(newest.ts(), same), newest, content, reach);
                next = repeated(next, same, newest.seq());
            } else {
                gone.computeIfAbsent(reach.purgedFromTrail(newest.ts()), _ -> new ArrayList<>())
                        .add(newest);
            }
        }
        for (ChainEntry entry : gone.getOrDefault(Explained.NOT, List.of())) {
            next = deleted(next, entry);
        }
        next = unlessHeld(next, gone.getOrDefault(Explained.BY_THE_CHAIN, List.of()), true);
        next = unlessHeld(next, gone.getOrDefault(Explained.NOT_CHAINED_YET, List.of()), false);
        for (List<AuditRecord> same : unseen.values()) {
            AuditRecord record = same.getFirst();
            next = withoutEntry(next, record, reach);
            next = same.size() == 1 ? next : repeated(next, same, store.seqAfter(record.position()));
        }
        next = next.toBuilder().waiting(reach.waiting).build();
        return through == Long.MAX_VALUE
                ? next.toBuilder().stage(Stage.HEADS).build()
                : next.toBuilder().fromEventId(through + 1).build();
    }

    /** The one of these records with the same id that the entry is about, or any when it is about none of them. */
    private static AuditRecord writtenAt(Instant ts, List<AuditRecord> same) {
        return same.stream().filter(r -> r.ts().equals(ts)).findFirst().orElse(same.getFirst());
    }

    private static VerificationProgress repeated(VerificationProgress p, List<AuditRecord> same, long seq) {
        VerificationProgress next = p;
        List<AuditRecord> inOrder = same.stream()
                .sorted(Comparator.comparing(AuditRecord::position))
                .toList();
        for (AuditRecord record : inOrder.subList(1, inOrder.size())) {
            next = next.with(new Finding(AuditChainFindingCode.RECORD_REPEATED, seq, record.id()), record.position());
        }
        return next;
    }

    private static VerificationProgress compared(
            VerificationProgress p, AuditRecord record, ChainEntry entry, String entryContent, Reach reach) {
        if (!reach.given.includes(record.position())) {
            return p.with(
                    new Finding(AuditChainFindingCode.RECORD_OUT_OF_REACH, entry.seq(), record.id()),
                    record.position());
        }
        String content = Canonical.contentOf(record);
        if (record.position().compareTo(p.newest()) > 0) {
            // Its newest state is not chained yet, but not every state can follow the one that is.
            return Canonical.canBecome(entryContent, content)
                    ? p.toBuilder().later(p.later() + 1).build()
                    : p.with(
                            new Finding(AuditChainFindingCode.RECORD_CHANGED, entry.seq(), record.id()),
                            record.position());
        }
        if (!entryContent.equals(content)) {
            return p.with(
                    new Finding(AuditChainFindingCode.RECORD_CHANGED, entry.seq(), record.id()), record.position());
        }
        Instant at = record.ts();
        return p.toBuilder()
                .records(p.records() + 1)
                .recordsFrom(p.recordsFrom() == null || at.isBefore(p.recordsFrom()) ? at : p.recordsFrom())
                .recordsTo(p.recordsTo() == null || at.isAfter(p.recordsTo()) ? at : p.recordsTo())
                .build();
    }

    /**
     * Entries whose records a purge can have removed: unless a legal hold was there before it.
     *
     * @param chained whether that purge has an entry itself
     */
    private VerificationProgress unlessHeld(VerificationProgress p, List<ChainEntry> purged, boolean chained) {
        if (purged.isEmpty()) {
            return p;
        }
        Set<Long> held =
                holds.keptFromTheStart(purged.stream().map(Canonical::gone).toList(), leastOfTheTrail());
        VerificationProgress next = p;
        for (ChainEntry entry : purged) {
            if (held.contains(entry.eventId())) {
                next = deleted(next, entry);
            } else {
                next = chained ? next.toBuilder().removed(next.removed() + 1).build() : notProvable(next);
            }
        }
        return next;
    }

    private static VerificationProgress notProvable(VerificationProgress p) {
        return p.toBuilder().notProvable(p.notProvable() + 1).build();
    }

    /** A record that is gone has no place that tells whether it was gone before, so it may be counted again. */
    private static VerificationProgress deleted(VerificationProgress p, ChainEntry entry) {
        return p.with(new Finding(AuditChainFindingCode.RECORD_DELETED, entry.seq(), entry.eventId()));
    }

    /** A record of the trail that has no entry among those the run looks at. */
    private VerificationProgress withoutEntry(VerificationProgress p, AuditRecord record, Reach reach) {
        if (!reach.given.includes(record.position())) {
            return p.with(
                    new Finding(
                            AuditChainFindingCode.RECORD_OUT_OF_REACH, store.seqAfter(record.position()), record.id()),
                    record.position());
        }
        if (record.position().compareTo(p.newest()) > 0) {
            boolean recent = record.ts().isAfter(p.begunAt().minus(VerificationProgress.GRACE))
                    && record.ts().isBefore(reach.given.at().plus(VerificationProgress.GRACE));
            return recent
                    ? p.toBuilder().later(p.later() + 1).build()
                    : p.toBuilder().overdue(p.overdue() + 1).build();
        }
        if (record.position().compareTo(reach.state.purgedPosition()) > 0) {
            return p.with(
                    new Finding(
                            AuditChainFindingCode.RECORD_NOT_CHAINED, store.seqAfter(record.position()), record.id()),
                    record.position());
        }
        return switch (reach.outOfChain(record.ts())) {
            case BY_THE_CHAIN ->
                p.toBuilder().withoutEntry(p.withoutEntry() + 1).build();
            case NOT_CHAINED_YET -> notProvable(p);
            case NOT ->
                p.with(
                        new Finding(AuditChainFindingCode.ENTRY_REMOVED, reach.state.firstSeq(), record.id()),
                        record.position());
        };
    }

    /** Whether something can be gone because of retention. */
    private enum Explained {
        BY_THE_CHAIN,
        /** By an audit record that has no entry yet: a purge during the run, or one that somebody made up. */
        NOT_CHAINED_YET,
        NOT
    }

    /**
     * What retention can have removed. The marks it leaves in its own tables can be changed by whoever deletes a record, so
     * they are not enough: a purge also has an audit record that names its cutoff, and so has turning the chain on. Only
     * one with an entry that this run checked explains anything, so there is no way to make one up and hide it. When
     * those are not enough, the ones that are not chained yet are read, and only once until a mark moves.
     */
    private final class Reach {

        private final VerificationProgress progress;
        private final ChainState state;
        private final Instant removedThrough;
        private final GivenOut given;
        private Waiting waiting;

        /** @param removedThrough null when nothing was removed */
        Reach(VerificationProgress p, ChainState state, Instant removedThrough, GivenOut given) {
            this.progress = p;
            this.state = state;
            this.removedThrough = removedThrough;
            this.given = given;
            this.waiting = p.waiting();
        }

        Explained purgedFromTrail(Instant at) {
            return reaches(removedThrough, at) ? explained(r -> reaches(r.trail(), at)) : Explained.NOT;
        }

        /** The entry of an old purge may itself be gone, but only with everything that is older. */
        Explained outOfChain(Instant at) {
            return explained(r -> reaches(r.chain(), at) || reaches(r.trail(), at));
        }

        private Explained explained(Predicate<Removals> by) {
            if (by.test(progress.removals())) {
                return Explained.BY_THE_CHAIN;
            }
            if (waiting == null
                    || !by.test(waiting.removals())
                            && (waiting.firstSeq() != state.firstSeq()
                                    || !Objects.equals(waiting.trailMark(), removedThrough))) {
                waiting = new Waiting(notChainedYet(), removedThrough, state.firstSeq());
            }
            return by.test(waiting.removals()) ? Explained.NOT_CHAINED_YET : Explained.NOT;
        }

        private Removals notChainedYet() {
            return Removals.NONE
                    .and(
                            latest(PURGE, TRAIL_STORE, CUTOFF, leastOfTheTrail()),
                            latest(PURGE, ChainRetention.ID, CUTOFF, ChainRetention.LEAST))
                    .and(
                            null,
                            latest(AuditChain.START, AuditChain.TARGET, AuditChain.RECORDS_FROM, ChainRetention.LEAST));
        }

        private Instant latest(String action, String target, String param, Duration least) {
            return followers
                    .latest(progress.newest(), action, target, param, least)
                    .orElse(null);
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
