package io.github.sudoitir.rahdar.feature.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Finding;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Stage;
import io.github.sudoitir.rahdar.kernel.audit.AuditFeed;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.GivenOut;
import io.github.sudoitir.rahdar.kernel.auditfeed.HoldEvidence;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.support.AuditChainFixture;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** A chain of five records in the database, against a trail that each test changes as somebody with access to it would. */
class VerifierTest extends PostgresIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-03-04T10:00:00Z");

    /** The id of the record that says what retention removed. */
    private static final long EVIDENCE = 100_000;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ChainStore store;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    LockProvider locks;

    @Autowired
    LifecycleRegistry stores;

    private final AuditFeed feed = mock(AuditFeed.class);
    private final AuditFollowers followers = mock(AuditFollowers.class);
    private final HoldEvidence holds = mock(HoldEvidence.class);
    private final List<AuditRecord> trail = new ArrayList<>();
    private AuditChainFixture chain;
    private Verifier verifier;

    @BeforeEach
    void fiveRecordsInBoth() {
        chain = new AuditChainFixture(jdbc, locks);
        verifier = new Verifier(store, feed, followers, holds, stores, Clock.fixed(T0.plusSeconds(60), ZoneOffset.UTC));
        for (int id = 1; id <= 5; id++) {
            trail.add(record(id, "alice"));
        }
        chainAll(trail);
        when(feed.byId(anyLong(), anyInt()))
                .thenAnswer(call -> trail.stream()
                        .filter(r -> r.id() >= call.<Long>getArgument(0))
                        .limit(call.<Integer>getArgument(1))
                        .toList());
        when(followers.removedThrough()).thenReturn(Optional.empty());
        when(followers.givenOut()).thenReturn(new GivenOut(100, T0.plus(Duration.ofDays(40))));
    }

    @AfterEach
    void clear() {
        chain.close();
    }

    private static AuditRecord record(long id, String username) {
        return record(id, username, "SUCCESS", new AuditPosition(1, id));
    }

    private static AuditRecord record(long id, String username, String outcome, AuditPosition position) {
        return record(id, T0.plusSeconds(id), username, outcome, position);
    }

    private static AuditRecord record(long id, Instant ts, String username, String outcome, AuditPosition position) {
        return record(id, ts, "DELETE_QUEUE", "orders-" + id, username, outcome, "{\"b\":2,\"a\":[1.50]}", position);
    }

    private static AuditRecord record(
            long id,
            Instant ts,
            String action,
            String target,
            String username,
            String outcome,
            String params,
            AuditPosition position) {
        return new AuditRecord(
                id,
                ts,
                action,
                "SUBSCRIPTION",
                target,
                null,
                null,
                null,
                username,
                outcome,
                null,
                1L,
                null,
                params,
                null,
                null,
                false,
                null,
                null,
                position);
    }

    /** Writes entries as the writer does, after those there are. */
    private void chainAll(List<AuditRecord> records) {
        List<ChainEntry> entries = new ArrayList<>();
        ChainState state = store.state();
        long seq = state.headSeq();
        String hash = state.headHash();
        for (AuditRecord r : records) {
            String body = Canonical.of(r);
            String next = ChainEntry.hash(hash, body);
            entries.add(
                    new ChainEntry(++seq, AuditChainEntryKind.EVENT, r.position(), r.id(), r.ts(), hash, next, body));
            hash = next;
        }
        store.add(entries);
        store.saveHead(seq, hash, T0.plusSeconds(seq));
    }

    /** The chain anew, with a third record that has no outcome yet. */
    private void pendingThird() {
        chain.clear();
        trail.set(2, record(3, "alice", "PENDING", new AuditPosition(1, 3)));
        chainAll(trail);
    }

    private void gap(Long count) {
        ChainState state = store.state();
        Map<String, Object> fields = new HashMap<>();
        fields.put("count", count);
        fields.put("from", T0.toString());
        fields.put("to", T0.toString());
        String body = Canonical.json(fields);
        long seq = state.headSeq() + 1;
        String hash = ChainEntry.hash(state.headHash(), body);
        store.add(List.of(new ChainEntry(seq, AuditChainEntryKind.GAP, null, null, T0, state.headHash(), hash, body)));
        store.saveHead(seq, hash, state.accountedTo());
    }

    /** An audit record of this action and target, chained like any other, that names a time {@code least} before it. */
    private void named(String action, String target, String param, Instant at, Duration least) {
        AuditRecord record = record(
                EVIDENCE,
                at.plus(least),
                action,
                target,
                "system",
                "SUCCESS",
                "{\"" + param + "\":\"" + at + "\"}",
                new AuditPosition(1, EVIDENCE));
        trail.add(record);
        chainAll(List.of(record));
    }

    /** The same, but it is not chained yet. */
    private void waiting(String target, Instant cutoff) {
        when(followers.latest(any(), eq(Verifier.PURGE), eq(target), eq(Verifier.CUTOFF), any()))
                .thenReturn(Optional.of(cutoff));
    }

    /** As a purge of the trail leaves it: its mark, and its audit record. */
    private void trailPurged(Instant newestRemoved) {
        when(followers.removedThrough()).thenReturn(Optional.of(newestRemoved));
        named(Verifier.PURGE, Verifier.TRAIL_STORE, Verifier.CUTOFF, newestRemoved.plusMillis(1), Duration.ofDays(30));
    }

    private void chainPurged(Instant cutoff) {
        named(Verifier.PURGE, ChainRetention.ID, Verifier.CUTOFF, cutoff, ChainRetention.LEAST);
    }

    private void removeEntriesBefore(long id) {
        tx.executeWithoutResult(_ -> store.removeOldest(T0.plusSeconds(id), 100, Instant.now(), _ -> false));
    }

    private void purgeBefore(long id) {
        chainPurged(T0.plusSeconds(id));
        removeEntriesBefore(id);
    }

    private VerificationProgress verify(ChainHead... heads) {
        return goOn(verifier.begin(), heads);
    }

    private VerificationProgress goOn(VerificationProgress from, ChainHead... heads) {
        VerificationProgress p = from;
        for (int i = 0; p.stage() != Stage.DONE; i++) {
            assertThat(i).as("a verification ends").isLessThan(50);
            p = verifier.step(p, List.of(heads));
        }
        return p;
    }

    private ChainHead head(long seq) {
        return new ChainHead(seq, store.hashes(List.of(seq)).get(seq));
    }

    private static void assertBroken(VerificationProgress p, AuditChainFindingCode code, long seq, Long eventId) {
        assertThat(p.finding()).isEqualTo(new Finding(code, seq, eventId));
        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.BROKEN);
    }

    // ---- what holds ----------------------------------------------------------------------------------

    @Test
    void anUntouchedChainIsVerifiedAndSaysFromWhereToWhere() {
        VerificationProgress p = verify(head(5));

        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.VERIFIED);
        assertThat(p.firstSeq()).isEqualTo(1);
        assertThat(p.checkedTo()).isEqualTo(5);
        assertThat(p.records()).isEqualTo(5);
        assertThat(p.recordsFrom()).isEqualTo(T0.plusSeconds(1));
        assertThat(p.recordsTo()).isEqualTo(T0.plusSeconds(5));
        assertThat(p.headsMatched()).isEqualTo(1);
        assertThat(p.trailCompared()).isTrue();
    }

    @Test
    void aRecordThatGotItsOutcomeLaterIsComparedWithItsNewestEntry() {
        pendingThird();
        AuditRecord finished = record(3, "alice", "FAILURE", new AuditPosition(2, 1));
        trail.set(2, finished);
        chainAll(List.of(finished));

        VerificationProgress p = verify();

        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.VERIFIED);
        assertThat(p.entries()).isEqualTo(6);
        assertThat(p.records()).isEqualTo(5);
    }

    @Test
    void whatCameAfterTheRunBeganIsLeftOut() {
        pendingThird();
        VerificationProgress began = verifier.begin();
        AuditRecord finished = record(3, "alice", "FAILURE", new AuditPosition(2, 1));
        trail.set(2, finished);
        trail.add(record(6, "alice", "SUCCESS", new AuditPosition(2, 2)));
        chainAll(List.of(finished, trail.getLast()));

        VerificationProgress p = goOn(began);

        assertThat(p.findings()).isZero();
        assertThat(p.checkedTo()).isEqualTo(5);
        assertThat(p.records()).isEqualTo(4);
        assertThat(p.later()).isEqualTo(2);
    }

    // ---- what does not hold --------------------------------------------------------------------------

    @Test
    void aChangedEntryBreaksItsHash() {
        jdbc.update("UPDATE audit_chain_entry SET body = replace(body, 'alice', 'mallory') WHERE seq = 3");

        VerificationProgress p = verify();

        assertBroken(p, AuditChainFindingCode.ENTRY_CHANGED, 3, null);
        assertThat(p.checkedTo()).as("what holds up to there").isEqualTo(2);
        assertThat(p.trailCompared()).isFalse();
    }

    @Test
    void anEntryThatIsMadeToStandForAnotherRecordIsFound() {
        jdbc.update("UPDATE audit_chain_entry SET event_id = 99 WHERE seq = 3");

        assertBroken(verify(), AuditChainFindingCode.ENTRY_CHANGED, 3, null);
    }

    @Test
    void anEntryMissingInTheMiddleOrAtTheEndIsFound() {
        jdbc.update("DELETE FROM audit_chain_entry WHERE seq = 5");
        assertBroken(verify(), AuditChainFindingCode.NEWEST_MISSING, 5, null);

        jdbc.update("DELETE FROM audit_chain_entry WHERE seq = 3");
        assertBroken(verify(), AuditChainFindingCode.ENTRY_MISSING, 3, null);
    }

    @Test
    void anEntryWithARecomputedHashBreaksTheLinkAfterIt() {
        jdbc.update("UPDATE audit_chain_entry SET hash = ? WHERE seq = 3", "a".repeat(64));
        assertBroken(verify(), AuditChainFindingCode.ENTRY_CHANGED, 3, null);

        String prev = head(2).hash();
        String body = Canonical.of(record(3, "mallory"));
        jdbc.update("UPDATE audit_chain_entry SET hash = ?, body = ? WHERE seq = 3", ChainEntry.hash(prev, body), body);
        assertBroken(verify(), AuditChainFindingCode.LINK_BROKEN, 4, null);
    }

    @Test
    void aRecordThatWasChangedInTheTrailIsFoundAndSoAreAllOthers() {
        trail.set(2, record(3, "mallory"));
        trail.set(3, record(4, "mallory"));

        VerificationProgress p = verify();

        assertBroken(p, AuditChainFindingCode.RECORD_CHANGED, 3, 3L);
        assertThat(p.findings()).isEqualTo(2);
        assertThat(p.records()).isEqualTo(3);
    }

    @Test
    void aFinishedRecordThatWasChangedAndChainedAgainIsFoundAmongItsOwnEntries() {
        AuditRecord changed = record(3, "alice", "FAILURE", new AuditPosition(2, 1));
        trail.set(2, changed);
        chainAll(List.of(changed));

        assertBroken(verify(), AuditChainFindingCode.RECORD_REWRITTEN, 6, 3L);
    }

    @Test
    void aFinishedRecordThatWasChangedAndNotChainedAgainYetIsFound() {
        trail.set(2, record(3, "alice", "FAILURE", new AuditPosition(2, 1)));

        assertBroken(verify(), AuditChainFindingCode.RECORD_CHANGED, 3, 3L);
    }

    @Test
    void aRecordThatIsPassedOffAsAGapIsFound() {
        jdbc.update("UPDATE audit_chain_entry SET kind = 'GAP', event_id = NULL, pos_txid = NULL, pos_seq = NULL"
                + " WHERE seq = 3");

        assertBroken(verify(), AuditChainFindingCode.ENTRY_CHANGED, 3, null);
    }

    @Test
    void aRecordThatWasDeletedFromTheTrailIsFoundAlsoTheOldestOne() {
        trail.removeFirst();

        assertBroken(verify(), AuditChainFindingCode.RECORD_DELETED, 1, 1L);
    }

    @Test
    void aRecordThatWasPutIntoTheTrailIsFound() {
        trail.add(record(9, "mallory", "SUCCESS", new AuditPosition(1, 2)));

        assertBroken(verify(), AuditChainFindingCode.RECORD_NOT_CHAINED, 3, 9L);
    }

    @Test
    void newestEntriesRemovedWithTheirRecordsShowOnlyAgainstAHeadFromElsewhere() {
        ChainHead kept = head(5);
        jdbc.update("DELETE FROM audit_chain_entry WHERE seq = 5");
        store.saveHead(4, head(4).hash(), T0);
        trail.removeLast();

        assertThat(verify().findings()).isZero();
        assertBroken(verify(kept), AuditChainFindingCode.HEAD_BEYOND, 5, null);
    }

    @Test
    void aChainThatWasWrittenAnewShowsOnlyAgainstAHeadFromElsewhere() {
        ChainHead kept = head(4);
        chain.clear();
        trail.set(2, record(3, "mallory"));
        chainAll(trail);

        assertThat(verify().findings()).isZero();
        assertBroken(verify(kept), AuditChainFindingCode.HEAD_DIFFERS, 4, null);
    }

    @Test
    void aRecordWhereNoneCanBeIsFoundWithAndWithoutAnEntry() {
        trail.add(record(6, T0.plusSeconds(9_000_000), "mallory", "SUCCESS", new AuditPosition(100, 1)));

        assertBroken(verify(), AuditChainFindingCode.RECORD_OUT_OF_REACH, 6, 6L);

        trail.removeLast();
        pendingThird();
        trail.set(2, record(3, "alice", "SUCCESS", new AuditPosition(100, 1)));
        assertBroken(verify(), AuditChainFindingCode.RECORD_OUT_OF_REACH, 3, 3L);
    }

    @Test
    void aSecondRecordWithTheSameIdIsFoundWhicheverComesFirst() {
        AuditRecord second = record(3, T0.minusSeconds(9), "mallory", "SUCCESS", new AuditPosition(1, 0));
        for (int place : List.of(2, 3)) {
            trail.add(place, second);

            VerificationProgress p = verify();

            assertBroken(p, AuditChainFindingCode.RECORD_REPEATED, 3, 3L);
            assertThat(p.findings()).isEqualTo(1);
            assertThat(p.records()).as("the real one is as its entry says").isEqualTo(5);
            trail.remove(place);
        }
    }

    @Test
    void aRecordThatALegalHoldKeptFromTheStartWasNotRemovedByRetention() {
        trail.subList(0, 2).clear();
        trailPurged(T0.plusSeconds(2));
        when(holds.keptFromTheStart(any(), eq(Duration.ofDays(30)))).thenAnswer(call -> {
            assertThat(call.<List<HoldEvidence.Gone>>getArgument(0))
                    .containsExactly(
                            new HoldEvidence.Gone(
                                    1, T0.plusSeconds(1), null, "alice", "DELETE_QUEUE", "SUBSCRIPTION", "orders-1"),
                            new HoldEvidence.Gone(
                                    2, T0.plusSeconds(2), null, "alice", "DELETE_QUEUE", "SUBSCRIPTION", "orders-2"));
            return Set.of(2L);
        });

        VerificationProgress p = verify();

        assertBroken(p, AuditChainFindingCode.RECORD_DELETED, 2, 2L);
        assertThat(p.removed()).isEqualTo(1);
    }

    // ---- what cannot be checked ----------------------------------------------------------------------

    @Test
    void aChainWhoseOldestEntriesRetentionRemovedIsVerifiedWithinIt() {
        ChainHead tooOld = head(1);
        ChainHead boundary = head(2);
        purgeBefore(3);

        assertThat(Verification.verdict(verify(boundary))).isEqualTo(AuditVerificationStatus.VERIFIED_WITHIN_RETENTION);
        VerificationProgress p = verify(tooOld, boundary);

        assertThat(Verification.verdict(p))
                .as("a head somebody gave was not compared")
                .isEqualTo(AuditVerificationStatus.INCOMPLETE);
        assertThat(p.firstSeq()).isEqualTo(3);
        assertThat(p.entries()).as("three, and that of the purge").isEqualTo(4);
        assertThat(p.records()).isEqualTo(4);
        assertThat(p.withoutEntry())
                .as("records still in the trail, such as held ones")
                .isEqualTo(2);
        assertThat(p.headsMatched())
                .as("the hash the oldest entry links to is kept")
                .isEqualTo(1);
        assertThat(p.headsTooOld()).isEqualTo(1);
    }

    @Test
    void recordsThatRetentionRemovedAreCountedAndLaterOnesAreFound() {
        trail.subList(0, 2).clear();
        trailPurged(T0.plusSeconds(2));

        VerificationProgress p = verify();

        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.VERIFIED_WITHIN_RETENTION);
        assertThat(p.removed()).isEqualTo(2);

        trail.removeFirst();
        assertBroken(verify(), AuditChainFindingCode.RECORD_DELETED, 3, 3L);
    }

    @Test
    void theMarkOfRetentionAloneExplainsNothing() {
        trail.removeFirst();
        when(followers.removedThrough()).thenReturn(Optional.of(T0.plusSeconds(5)));

        assertBroken(verify(), AuditChainFindingCode.RECORD_DELETED, 1, 1L);
    }

    @Test
    void anEntryThatNoPurgeRemovedIsFoundByItsRecord() {
        chainPurged(T0.plusMillis(1500));
        removeEntriesBefore(3);

        VerificationProgress p = verify();

        assertBroken(p, AuditChainFindingCode.ENTRY_REMOVED, 3, 2L);
        assertThat(p.withoutEntry()).isEqualTo(1);
    }

    @Test
    void recordsFromBeforeTheChainBeganAreOutOfReach() {
        chain.clear();
        store.saveBeginning(new AuditPosition(1, 2));
        chainAll(trail.subList(2, 5));
        named(AuditChain.START, AuditChain.TARGET, AuditChain.RECORDS_FROM, T0.plusMillis(2500), ChainRetention.LEAST);

        VerificationProgress p = verify();

        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.VERIFIED_WITHIN_RETENTION);
        assertThat(p.firstSeq()).isEqualTo(1);
        assertThat(p.withoutEntry()).isEqualTo(2);
    }

    @Test
    void recordsThatShouldHaveBeenChainedLongAgoMakeItIncomplete() {
        trail.add(record(6, "alice", "SUCCESS", new AuditPosition(2, 1)));
        verifier =
                new Verifier(store, feed, followers, holds, stores, Clock.fixed(T0.plusSeconds(3600), ZoneOffset.UTC));

        VerificationProgress p = verify();

        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.INCOMPLETE);
        assertThat(p.overdue()).isEqualTo(1);
        assertThat(p.later()).isZero();
    }

    @Test
    void aChainThatSaysRecordsWereLostIsIncomplete() {
        gap(7L);
        gap(null);

        VerificationProgress p = verify();

        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.INCOMPLETE);
        assertThat(p.gaps()).isEqualTo(2);
        assertThat(p.lost()).isEqualTo(7);
        assertThat(p.uncountedGaps()).isEqualTo(1);
    }

    @Test
    void retentionThatRemovesEntriesDuringTheRunIsNotAFinding() {
        VerificationProgress began = verifier.begin();
        purgeBefore(3);
        waiting(ChainRetention.ID, T0.plusSeconds(3));

        VerificationProgress p = goOn(began);

        assertThat(p.findings()).isZero();
        assertThat(p.firstSeq()).isEqualTo(3);
        assertThat(p.checkedTo()).isEqualTo(5);
        assertThat(p.notProvable())
                .as("the purge has no entry that this run checks")
                .isEqualTo(2);
        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.INCOMPLETE);
        assertThat(Verification.verdict(verify())).isEqualTo(AuditVerificationStatus.VERIFIED_WITHIN_RETENTION);
    }

    @Test
    void aDeletionThatOnlyAPurgeExplainsThatIsNotChainedYetIsNotProvable() {
        trail.subList(0, 2).clear();
        when(followers.removedThrough()).thenReturn(Optional.of(T0.plusSeconds(2)));
        waiting(Verifier.TRAIL_STORE, T0.plusSeconds(3));

        VerificationProgress p = verify();

        assertThat(p.findings()).isZero();
        assertThat(p.removed()).isZero();
        assertThat(p.notProvable()).isEqualTo(2);
        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.INCOMPLETE);
    }

    @Test
    void aPurgeThatIsYoungerThanTheShortestRetentionAllowsExplainsNothing() {
        trail.removeFirst();
        when(followers.removedThrough()).thenReturn(Optional.of(T0.plusSeconds(5)));
        named(Verifier.PURGE, Verifier.TRAIL_STORE, Verifier.CUTOFF, T0.plusSeconds(5), Duration.ofDays(29));

        assertBroken(verify(), AuditChainFindingCode.RECORD_DELETED, 1, 1L);
    }

    /** Retention removed the entries of the first three records. Eight days later one of them is changed and chained again. */
    private VerificationProgress changedAfterItsEntryWasRemoved(String... outcomes) {
        purgeBefore(4);
        AuditRecord later = record(6, T0.plus(Duration.ofDays(8)), "alice", "SUCCESS", new AuditPosition(2, 1));
        trail.add(later);
        chainAll(List.of(later));
        for (int i = 0; i < outcomes.length; i++) {
            trail.set(2, record(3, "mallory", outcomes[i], new AuditPosition(2, 2L + i)));
            chainAll(List.of(trail.get(2)));
        }
        return verify();
    }

    @Test
    void aRecordThatIsChainedLongAfterItWasWrittenCannotBeProven() {
        VerificationProgress p = changedAfterItsEntryWasRemoved("SUCCESS");

        assertThat(p.findings()).isZero();
        assertThat(p.notProvable()).isEqualTo(1);
        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.INCOMPLETE);
    }

    @Test
    void norCanOneThatIsMadeToLookPendingFirst() {
        VerificationProgress p = changedAfterItsEntryWasRemoved("PENDING", "SUCCESS");

        assertThat(p.findings()).isZero();
        assertThat(p.notProvable()).isEqualTo(1);
    }

    @Test
    void anOutcomeAfterWeeksIsProvableWhileThePendingEntryIsThere() {
        pendingThird();
        AuditRecord later = record(6, T0.plus(Duration.ofDays(8)), "alice", "SUCCESS", new AuditPosition(2, 1));
        AuditRecord finished = record(3, "alice", "SUCCESS", new AuditPosition(2, 2));
        trail.add(later);
        trail.set(2, finished);
        chainAll(List.of(later, finished));

        VerificationProgress p = verify();

        assertThat(p.notProvable()).isZero();
        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.VERIFIED);
    }

    /** Three pages, each with a record that was deleted and that nothing explains. */
    private void threePagesWithADeletedRecord() {
        List<AuditRecord> more = new ArrayList<>();
        for (int id = 6; id <= 3 * Verifier.PAGE; id++) {
            more.add(record(id, "alice"));
        }
        trail.addAll(more);
        chainAll(more);
        trail.removeIf(r -> r.id() % Verifier.PAGE == 10);
    }

    private void assertTrailWasReadForEvidence(int times) {
        Mockito.verify(followers, times(times))
                .latest(any(), eq(Verifier.PURGE), eq(Verifier.TRAIL_STORE), any(), any());
    }

    @Test
    void whatPurgesSayIsReadOnceForAllPages() {
        threePagesWithADeletedRecord();
        when(followers.removedThrough()).thenReturn(Optional.of(T0.plusSeconds(100_000)));

        assertThat(verify().findings()).isEqualTo(3);

        assertTrailWasReadForEvidence(1);
    }

    @Test
    void whatPurgesSayIsReadAgainWhenOneRemovedSomethingSince() {
        threePagesWithADeletedRecord();
        VerificationProgress p = verifier.begin();
        when(followers.removedThrough()).thenReturn(Optional.of(T0.plusSeconds(100)));
        waiting(Verifier.TRAIL_STORE, T0.plusSeconds(5));
        while (p.findings() == 0) {
            p = verifier.step(p, List.of());
        }
        when(followers.removedThrough()).thenReturn(Optional.of(T0.plusSeconds(100_000)));
        waiting(Verifier.TRAIL_STORE, T0.plusSeconds(100_001));

        VerificationProgress end = goOn(p);

        assertThat(end.findings()).isEqualTo(1);
        assertThat(end.notProvable()).isEqualTo(2);
        assertTrailWasReadForEvidence(2);
    }

    @Test
    void aBoundaryThatWasMovedByHandBreaksTheFirstLink() {
        purgeBefore(3);
        jdbc.update("DELETE FROM audit_chain_entry WHERE seq = 3");
        jdbc.update("UPDATE audit_chain SET first_seq = 4");

        assertBroken(verify(), AuditChainFindingCode.LINK_BROKEN, 4, null);
    }

    @Test
    void severalPagesAreReadToTheEnd() {
        List<AuditRecord> more = new ArrayList<>();
        for (int id = 6; id <= 2 * Verifier.PAGE + 7; id++) {
            more.add(record(id, "alice"));
        }
        trail.addAll(more);
        chainAll(more);

        VerificationProgress p = verify();

        assertThat(Verification.verdict(p)).isEqualTo(AuditVerificationStatus.VERIFIED);
        assertThat(p.records()).isEqualTo(trail.size());
        assertThat(p.entries()).isEqualTo(trail.size());
    }

    @Test
    void aTrailThatLostItsFirstPagesIsReadPageByPageToo() {
        List<AuditRecord> more = new ArrayList<>();
        for (int id = 6; id <= Verifier.PAGE + 20; id++) {
            more.add(record(id, "alice"));
        }
        trail.addAll(more);
        chainAll(more);
        trail.subList(0, Verifier.PAGE + 10).clear();
        trailPurged(T0.plusSeconds(Verifier.PAGE + 10));

        VerificationProgress p = verify();

        assertThat(p.findings()).isZero();
        assertThat(p.removed()).isEqualTo(Verifier.PAGE + 10);
        assertThat(p.records()).as("ten, and that of the purge").isEqualTo(11);
    }
}
