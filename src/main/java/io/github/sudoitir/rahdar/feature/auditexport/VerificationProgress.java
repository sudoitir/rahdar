package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.Builder;

/**
 * How far a verification is, what it checked and what it could not. It is stored after every page, so a run goes on where
 * it was after a restart or on another replica.
 *
 * @param begunAt when it was asked for
 * @param headSeq the newest entry when the run began; what came later is not part of it
 * @param newest the place in the trail up to which it was chained then
 * @param firstSeq the oldest entry it checked
 * @param checkedTo the newest entry it checked, with {@code checkedHash}
 * @param gaps how many GAP entries it met, which say that {@code lost} records are missing; {@code uncountedGaps} of them
 *     do not know how many
 * @param fromEventId the audit record it compares next has this id or a higher one
 * @param records how many audit records are as the chain has them, written from {@code recordsFrom} to {@code recordsTo}
 * @param removed records with an entry that the retention of the trail removed
 * @param withoutEntry records in the trail whose entry the retention of the chain removed, or that are older than the chain
 * @param later records that were written or got their outcome since the run began or shortly before
 * @param overdue records without an entry that were written {@link #GRACE} or more before the run began
 * @param youngest when the youngest record was written that has an entry up to {@code checkedTo}
 * @param notProvable records whose oldest entry was added when an entry from their time could be gone already, and records or
 *     entries that only a purge explains whose own record is not chained yet
 * @param removals what retention removed, as the entries say that were checked
 * @param waiting what audit records say of it that are not chained yet; null until something is missing
 * @param headsMatched how many of the given heads are the same here
 * @param headsTooOld how many of them are older than the oldest entry
 * @param findings how many things do not hold; {@code finding} is the one with the lowest entry
 * @param knownTo the newest entry that the run which this one goes on from checked; 0 when it goes on from none
 * @param knownPlace the place in the trail up to which that run compared; null when it goes on from none
 * @param kinds of every kind of finding the one with the lowest entry; null in what an earlier release stored
 */
@Builder(toBuilder = true)
public record VerificationProgress(
        Stage stage,
        Instant begunAt,
        long headSeq,
        String headHash,
        AuditPosition newest,
        long firstSeq,
        long checkedTo,
        String checkedHash,
        long gaps,
        long uncountedGaps,
        long lost,
        long fromEventId,
        long records,
        Instant recordsFrom,
        Instant recordsTo,
        long removed,
        long withoutEntry,
        long later,
        long overdue,
        Instant youngest,
        long notProvable,
        Removals removals,
        Waiting waiting,
        int headsMatched,
        int headsTooOld,
        long findings,
        Finding finding,
        long knownTo,
        AuditPosition knownPlace,
        List<Finding> kinds) {

    public VerificationProgress {
        kinds = kinds == null ? List.of() : List.copyOf(kinds);
    }

    /** How long a record may take to be chained: a batch waits for every transaction that is older. */
    static final Duration GRACE = Duration.ofMinutes(10);

    public enum Stage {
        /** Each entry follows the one before it. */
        ENTRIES,
        /** The entries are what the audit trail says. */
        TRAIL,
        /** The heads somebody kept elsewhere are entries of this chain. */
        HEADS,
        DONE
    }

    /**
     * What audit records say that retention removed.
     *
     * @param trail up to when purges removed audit records; null when there was none
     * @param chain the same for entries, or from when on records were chained at all
     */
    public record Removals(Instant trail, Instant chain) {

        static final Removals NONE = new Removals(null, null);

        Removals and(Instant moreOfTheTrail, Instant moreOfTheChain) {
            return new Removals(later(trail, moreOfTheTrail), later(chain, moreOfTheChain));
        }

        private static Instant later(Instant a, Instant b) {
            return a == null || b != null && b.isAfter(a) ? b : a;
        }
    }

    /**
     * What those say that are not chained yet, and what the marks of retention were when that was read. A purge moves its
     * mark when it removes something, so nothing new is to be read until then.
     *
     * @param trailMark the time of the newest audit record that was removed; null when none was
     * @param firstSeq the oldest entry there was
     */
    public record Waiting(Removals removals, Instant trailMark, long firstSeq) {}

    /** @param eventId the audit record it is about; null when it is about the chain alone */
    public record Finding(AuditChainFindingCode code, long seq, Long eventId) {

        public String text() {
            return code.text(seq, eventId);
        }
    }

    static VerificationProgress begin(ChainState state, AuditPosition newest, Instant at) {
        return VerificationProgress.builder()
                .stage(Stage.ENTRIES)
                .begunAt(at)
                .headSeq(state.headSeq())
                .headHash(state.headHash())
                .newest(newest)
                .firstSeq(state.firstSeq())
                .checkedTo(state.firstSeq() - 1)
                .checkedHash(state.boundaryHash())
                // Nothing keeps an id from being negative.
                .fromEventId(Long.MIN_VALUE)
                .removals(Removals.NONE)
                .build();
    }

    /** How many entries it checked. */
    public long entries() {
        return checkedTo - firstSeq + 1;
    }

    /** Whether it compared the whole trail; it does not when the chain itself is broken. */
    public boolean trailCompared() {
        return stage == Stage.HEADS || (stage == Stage.DONE && !brokenChain());
    }

    /** Whether something could not be checked that has to be there: lost, unchained or late records, or a given head. */
    boolean lacking() {
        return entries() == 0 || gaps > 0 || overdue > 0 || notProvable > 0 || headsTooOld > 0;
    }

    /** Whether retention, or a chain that began later, puts older entries or records out of reach. */
    boolean limited() {
        return firstSeq > 1 || removed > 0 || withoutEntry > 0;
    }

    private boolean brokenChain() {
        return finding != null
                && switch (finding.code()) {
                    case ENTRY_MISSING, LINK_BROKEN, ENTRY_CHANGED, NEWEST_MISSING, HEAD_CHANGED -> true;
                    default -> false;
                };
    }

    /** One more thing that does not hold. */
    VerificationProgress with(Finding found) {
        boolean lowest = finding == null || found.seq() < finding.seq();
        return toBuilder()
                .findings(findings + 1)
                .finding(lowest ? found : finding)
                .kinds(Stream.concat(kinds.stream(), Stream.of(found))
                        .collect(Collectors.toMap(
                                Finding::code,
                                Function.identity(),
                                (a, b) -> b.seq() < a.seq() ? b : a,
                                () -> new EnumMap<>(AuditChainFindingCode.class)))
                        .values()
                        .stream()
                        .toList())
                .build();
    }

    /**
     * The same about a record at this place in the trail. The run before has counted it only when it saw both the entry and the
     * place: a record moves when it gets its outcome, and is wrong then at an entry that was right before, and an entry
     * that is added can be wrong about a record that has not moved.
     */
    VerificationProgress with(Finding found, AuditPosition place) {
        return knownPlace != null && found.seq() <= knownTo && place.compareTo(knownPlace) <= 0 ? this : with(found);
    }
}
