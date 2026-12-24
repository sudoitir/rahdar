package io.github.sudoitir.rahdar.feature.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditFeed;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard.Purged;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.support.AuditChainFixture;
import io.github.sudoitir.rahdar.support.GateProbe;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.RowRace;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongUnaryOperator;
import java.util.stream.LongStream;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The chain over the real audit trail: what is added, in which order, and what it says when something is lost. */
@ExtendWith(OutputCaptureExtension.class)
class AuditChainIntegrationTest extends PostgresIntegrationTest {

    private static final String ACTION = "AUDIT_CHAIN_TEST";

    @Autowired
    AuditChain chain;

    @Autowired
    AuditChainVerifications verifications;

    @Autowired
    ChainWriter writer;

    @Autowired
    Verifier verifier;

    @Autowired
    ChainStore store;

    @Autowired
    ChainRetention retention;

    @Autowired
    AuditFollowers followers;

    @Autowired
    AuditRetentionGuard guard;

    @Autowired
    AuditFeed feed;

    @Autowired
    AuditService audit;

    @Autowired
    LifecycleRegistry lifecycle;

    @Autowired
    SettingsService settings;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    LockProvider locks;

    private AuditChainFixture fixture;
    private GateProbe user;

    @BeforeEach
    void start() {
        fixture = new AuditChainFixture(jdbc, locks);
        user = new GateProbe(jdbc);
        user.signIn(AuditExportPermissions.CHAIN);
    }

    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM rahdar_setting WHERE key = ?", ChainRetentionSetting.KEY);
        settings.applyRuntime();
        fixture.close();
        jdbc.update("DELETE FROM audit_event WHERE action IN (?, 'PURGE_STORE')", ACTION);
        SecurityContextHolder.clearContext();
    }

    private void startHere() {
        chain.start();
        fixture.skipTheTrail();
    }

    private AuditEvent record() {
        return audit.begin(Actor.ofSystem(), ACTION, "TEST", "orders", null, null, Map.of("n", 1), false);
    }

    private Instant written(AuditEvent event) {
        return feed.byId(event.getId(), 1).getFirst().ts();
    }

    private AuditPosition positionOf(long id) {
        return feed.byId(id, 1).getFirst().position();
    }

    private void chainTheWholeTrail() {
        chain.start();
        while (writer.appendBatch()) {
            // until all of it is chained
        }
    }

    private List<ChainEntry> entries() {
        return store.after(0, Long.MAX_VALUE, 1_000_000);
    }

    /** The entries of these records; other tests' leftovers may be written meanwhile. */
    private List<ChainEntry> entriesOf(AuditEvent... events) {
        List<Long> ids = List.of(events).stream().map(AuditEvent::getId).toList();
        return entries().stream().filter(e -> ids.contains(e.eventId())).toList();
    }

    private void assertUnbroken() {
        List<ChainEntry> all = entries();
        long first = all.getFirst().seq();
        assertThat(all)
                .extracting(ChainEntry::seq)
                .containsExactlyElementsOf(
                        LongStream.range(first, first + all.size()).boxed().toList());
        String hash = first == 1 ? ChainEntry.GENESIS : store.state().boundaryHash();
        for (ChainEntry entry : all) {
            assertThat(entry.prevHash()).as("entry " + entry.seq()).isEqualTo(hash);
            hash = ChainEntry.hash(hash, entry.body());
            assertThat(entry.hash()).as("entry " + entry.seq()).isEqualTo(hash);
        }
        assertThat(store.state().headHash()).isEqualTo(hash);
        assertThat(store.state().headSeq()).isEqualTo(all.getLast().seq());
    }

    private void lose(Instant at, int records) {
        guard.recordPurged(LongStream.rangeClosed(1, records)
                .mapToObj(n -> new Purged(new AuditPosition(Long.MAX_VALUE / 2, n), at))
                .toList());
    }

    // ---- on and off ----------------------------------------------------------------------------------

    @Test
    void nothingIsChainedAndRetentionWaitsForNothingUntilItIsTurnedOn() {
        record();

        writer.tick();

        assertThat(store.state().headSeq()).isZero();
        assertThat(fixture.retentionWaits()).isFalse();
        assertThat(chain.overview().state().running()).isFalse();
    }

    @Test
    void turningItOnBeginsWithTheOldestRecordInsideItsRetentionAndIsRecorded() {
        AuditEvent before = record();
        user.signIn(AuditExportPermissions.CHAIN, "data:write");
        settings.put(ChainRetentionSetting.KEY, "7d");

        chain.start();

        assertThat(fixture.retentionWaits()).isTrue();
        AuditPosition from =
                tx.execute(_ -> followers.lock(AuditExportModule.ID).orElseThrow());
        assertThat(from)
                .isLessThan(positionOf(before.getId()))
                .isEqualTo(store.state().purgedPosition());
        assertThat(followers.latest(
                        AuditPosition.START,
                        AuditChain.START,
                        AuditChain.TARGET,
                        AuditChain.RECORDS_FROM,
                        ChainRetention.LEAST))
                .get()
                .satisfies(at -> assertThat(at)
                        .isBetween(
                                Instant.now().minus(Duration.ofDays(8)),
                                Instant.now().minus(Duration.ofDays(6))));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE ts >= now() - interval '6 days' AND"
                                + " (pos_txid, pos_seq) <= (?::text::xid8, ?)",
                        Long.class,
                        Long.toString(from.txid()),
                        from.seq()))
                .as("nothing that is recent enough is before its beginning")
                .isZero();
        assertThat(chain.overview().standing().orElseThrow().waitingSince())
                .as("the records of before wait")
                .isBeforeOrEqualTo(written(before));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action = 'START_AUDIT_CHAIN' AND outcome = 'SUCCESS'",
                        Long.class))
                .isEqualTo(1);
        assertThatThrownBy(() -> chain.start())
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(AuditExportProblems.AUDIT_CHAIN_ON));
    }

    @Test
    void turningItOffKeepsTheEntriesAndRetentionWaitsNoLonger() {
        startHere();
        AuditEvent first = record();
        writer.tick();
        long head = store.state().headSeq();

        chain.stop();
        AuditEvent meanwhile = record();
        writer.tick();

        assertThat(fixture.retentionWaits()).isFalse();
        assertThat(store.state().headSeq()).isEqualTo(head);
        assertThat(user.recorded()).contains("audit-chain.stop SUCCEEDED");
        assertThatThrownBy(() -> chain.stop())
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(AuditExportProblems.AUDIT_CHAIN_OFF));

        chain.start();
        writer.tick();

        assertThat(entriesOf(first, meanwhile))
                .as("what was written while it was off is chained then")
                .hasSize(2);
        assertThat(entries()).noneMatch(e -> e.kind() == AuditChainEntryKind.GAP);
        assertUnbroken();
    }

    @Test
    void recordsRemovedWhileItWasOffAreAGapWithoutACount() {
        startHere();
        record();
        writer.tick();
        chain.stop();
        Instant accounted = store.state().accountedTo();
        Instant removed = accounted.plusSeconds(60);
        lose(removed, 3);

        chain.start();

        ChainEntry gap = entries().getLast();
        assertThat(gap.kind()).isEqualTo(AuditChainEntryKind.GAP);
        assertThat(gap.body()).isEqualTo("{\"count\":null,\"from\":\"" + accounted + "\",\"to\":\"" + removed + "\"}");

        chain.stop();
        chain.start();
        assertThat(entries().getLast()).as("it is said once").isEqualTo(gap);
        assertUnbroken();
    }

    @Test
    void recordsThatWereChainedAndThenRemovedWhileItWasOffAreNoGap() {
        startHere();
        record();
        writer.tick();
        chain.stop();
        lose(store.state().accountedTo(), 1);

        chain.start();

        assertThat(entries()).noneMatch(e -> e.kind() == AuditChainEntryKind.GAP);
    }

    // ---- what is added -------------------------------------------------------------------------------

    @Test
    void aPendingRecordAndItsOutcomeAreTwoEntries() {
        startHere();
        AuditEvent event = record();
        writer.tick();
        audit.succeed(event, 7);
        writer.tick();

        List<ChainEntry> both = entriesOf(event);
        assertThat(both).hasSize(2);
        assertThat(both.getFirst().body()).contains("\"outcome\":\"PENDING\"");
        assertThat(both.getLast().body()).contains("\"outcome\":\"SUCCESS\"", "\"affectedCount\":7");
        assertUnbroken();
    }

    @Test
    void aFailureLeavesNothingBehindAndTheNextRunGoesOnWhereItWas(CapturedOutput output) {
        startHere();
        AuditEvent event = record();
        AuditFeed broken = mock(AuditFeed.class);
        when(broken.after(any(), anyInt()))
                .thenThrow(new DataIntegrityViolationException("Failing row contains (secret-of-alice)"));
        ChainWriter failing = new ChainWriter(store, followers, broken, tx, lifecycle, Clock.systemUTC());
        long head = store.state().headSeq();

        failing.tick();

        assertThat(store.state().headSeq()).isEqualTo(head);
        assertThat(chain.overview().standing().orElseThrow().failures()).isEqualTo(1);
        assertThat(output).contains("DataIntegrityViolationException").doesNotContain("secret-of-alice");
        assertThat(jdbc.queryForObject(
                        "SELECT last_error FROM audit_receiver WHERE plugin_id = 'feature:auditexport'", String.class))
                .isEqualTo("DataIntegrityViolationException");
        writer.tick();
        assertThat(entriesOf(event)).as("it waits two seconds first").isEmpty();

        jdbc.update("UPDATE audit_receiver SET next_attempt_at = now() WHERE plugin_id = 'feature:auditexport'");
        writer.tick();

        assertThat(entriesOf(event)).hasSize(1);
        assertThat(chain.overview().standing().orElseThrow().failures()).isZero();
        assertUnbroken();
    }

    @Test
    void whatIsRolledBackBeforeItCommitsIsAddedOnceAndWithTheSameNumber() {
        startHere();
        AuditEvent event = record();
        long head = store.state().headSeq();

        tx.executeWithoutResult(status -> {
            writer.appendBatch();
            assertThat(entriesOf(event)).hasSize(1);
            status.setRollbackOnly();
        });
        assertThat(store.state().headSeq()).isEqualTo(head);
        writer.appendBatch();
        writer.appendBatch();

        assertThat(entriesOf(event)).hasSize(1);
        assertUnbroken();
    }

    @Test
    void twoReplicasThatWriteAtTheSameTimeTakeTurns() {
        startHere();
        AuditEvent event = record();

        Throwable failure = RowRace.against(tx, jdbc, () -> writer.appendBatch(), () -> writer.appendBatch());

        assertThat(failure).isNull();
        assertThat(entriesOf(event)).hasSize(1);
        assertUnbroken();
    }

    @Test
    void recordsRetentionStoppedWaitingForAreAGapThatCountsThem() {
        startHere();
        record();
        writer.tick();
        Instant at = Instant.parse("2026-01-02T03:04:05Z");
        lose(at, 2);
        lose(at.plusSeconds(5), 1);

        writer.tick();

        assertThat(entries())
                .filteredOn(e -> e.kind() == AuditChainEntryKind.GAP)
                .singleElement()
                .satisfies(e -> assertThat(e.body())
                        .isEqualTo("{\"count\":3,\"from\":\"2026-01-02T03:04:05Z\",\"to\":\"2026-01-02T03:04:10Z\"}"));
        writer.tick();
        assertThat(entries())
                .filteredOn(e -> e.kind() == AuditChainEntryKind.GAP)
                .hasSize(1);
        assertUnbroken();
    }

    @Test
    void aRecordThatIsBeingChainedWhileRetentionRemovesItIsNoGap() {
        startHere();
        AuditEvent event = record();
        AuditPosition position = feed.byId(event.getId(), 1).getFirst().position();
        Instant removed = written(event);

        Throwable failure = RowRace.against(
                tx, jdbc, () -> writer.appendBatch(), () -> guard.recordPurged(List.of(new Purged(position, removed))));

        assertThat(failure).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_receiver_gap WHERE plugin_id = 'feature:auditexport'", Long.class))
                .isZero();
        assertThat(entriesOf(event)).hasSize(1);
    }

    /** Entries that were computed once and are kept as a file, as a chain that was written elsewhere brings them. */
    private void fillFromElsewhere() throws IOException {
        List<ChainEntry> filled = new ArrayList<>();
        String previous = ChainEntry.GENESIS;
        for (String line : new ClassPathResource("auditexport/chain-vectors.tsv")
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .toList()) {
            String[] field = line.split("\t");
            AuditChainEntryKind kind = AuditChainEntryKind.valueOf(field[1]);
            JsonNode body = JsonMapper.builder().build().readTree(field[3]);
            boolean event = kind == AuditChainEntryKind.EVENT;
            filled.add(new ChainEntry(
                    Long.parseLong(field[0]),
                    kind,
                    event
                            ? new AuditPosition(
                                    body.path("position").path("txid").asLong(),
                                    body.path("position").path("seq").asLong())
                            : null,
                    event ? body.path("id").asLong() : null,
                    event ? Instant.parse(body.path("ts").asString()) : Instant.parse("2026-03-04T05:10:00Z"),
                    previous,
                    field[2],
                    field[3]));
            previous = field[2];
        }
        store.add(filled);
        store.saveHead(filled.size(), previous, Instant.parse("2026-04-01T00:00:00Z"));
    }

    @Test
    void aChainThatWasFilledFromElsewhereGoesOnWithoutABreak() throws IOException {
        fillFromElsewhere();
        long filled = store.state().headSeq();
        assertUnbroken();
        startHere();
        AuditEvent event = record();

        writer.tick();

        assertThat(entriesOf(event))
                .singleElement()
                .satisfies(e -> assertThat(e.seq()).isGreaterThan(filled));
        assertThat(store.state().firstSeq()).isEqualTo(1);
        assertUnbroken();
        VerificationProgress p = verifier.begin();
        while (p.stage() == VerificationProgress.Stage.ENTRIES) {
            p = verifier.step(p, List.of());
        }
        assertThat(p.finding())
                .as("its entries verify together with the new ones")
                .isNull();
        assertThat(p.gaps()).isEqualTo(2);
        assertThat(p.checkedTo()).isEqualTo(store.state().headSeq());
    }

    @Test
    void aPlaceBehindWhatTheChainHoldsRepeatsNothing() {
        AuditEvent event = record();
        chain.start();
        fixture.skipTheTrail();
        AuditPosition before = feed.byId(event.getId(), 1).getFirst().position();
        // Its place in the trail is behind what it holds, as after a copy that did not set it.
        AuditEvent next = record();
        writer.tick();
        jdbc.update(
                "UPDATE audit_receiver SET pos_txid = ?::text::xid8, pos_seq = ? WHERE plugin_id = 'feature:auditexport'",
                Long.toString(before.txid()),
                before.seq());

        writer.tick();

        assertThat(entriesOf(next)).hasSize(1);
    }

    // ---- retention -----------------------------------------------------------------------------------

    @Test
    void entriesHaveARetentionOfTheirOwnAndTheRestStaysProvable() {
        assertThat(lifecycle.retention("audit-chain")).contains(Duration.ofDays(90));
        startHere();
        AuditEvent first = record();
        writer.tick();
        AuditEvent second = record();
        writer.tick();
        ChainEntry last = entriesOf(first).getLast();
        // By their time, which is that of the record: everything up to the first one is old.
        jdbc.update("UPDATE audit_chain_entry SET ts = ts - interval '1 day' WHERE seq <= ?", last.seq());
        Instant cutoff = written(second).minus(Duration.ofHours(1));

        assertThat(retention.preview(cutoff).rows()).isEqualTo(last.seq());
        assertThat(retention.purgeBatch(cutoff, 1000)).isEqualTo(last.seq());

        assertThat(store.state().firstSeq()).isEqualTo(last.seq() + 1);
        assertThat(store.state().boundaryHash()).isEqualTo(last.hash());
        assertUnbroken();

        retention.purgeBatch(Instant.now().plusSeconds(60), 1000);

        assertThat(entries()).as("the next one links to the newest").hasSize(1);
        assertUnbroken();
    }

    // ---- verification --------------------------------------------------------------------------------

    private Verification finished(Verification v) {
        for (int i = 0; i < 200; i++) {
            Verification now = verifications.get(v.id());
            if (now.finishedAt() != null) {
                return now;
            }
            verifications.tick();
        }
        throw new AssertionError("The verification does not end.");
    }

    @Test
    void aVerificationRunsInTheBackgroundOnceAtATimeAndIsRecorded() {
        assertThatThrownBy(() -> verifications.request(List.of()))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(AuditExportProblems.AUDIT_CHAIN_EMPTY));
        startHere();
        AuditEvent event = record();
        writer.tick();
        ChainEntry kept = entriesOf(event).getFirst();

        Verification asked = verifications.request(List.of(new ChainHead(kept.seq(), kept.hash())));
        assertThat(asked.status()).isEqualTo(AuditVerificationStatus.RUNNING);
        assertThatThrownBy(() -> verifications.request(List.of()))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(AuditExportProblems.AUDIT_VERIFICATION_RUNNING));

        Verification done = finished(asked);

        assertThat(done.progress().checkedTo()).isEqualTo(asked.progress().headSeq());
        assertThat(done.progress().headsMatched()).isEqualTo(1);
        // This test left the records of before out, as only somebody with access to the database can.
        assertThat(done.status()).isEqualTo(AuditVerificationStatus.BROKEN);
        assertThat(done.progress().finding().code()).isEqualTo(AuditChainFindingCode.RECORD_NOT_CHAINED);
        assertThat(jdbc.queryForObject(
                        "SELECT outcome FROM audit_event WHERE id = ?", String.class, done.auditEventId()))
                .isEqualTo("FAILURE");
        assertThat(verifications.list(null, 10).data())
                .extracting(Verification::id)
                .containsExactly(asked.id());
        assertThatThrownBy(() -> verifications.cancel(asked.id()))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(AuditExportProblems.AUDIT_VERIFICATION_ENDED));
    }

    @Test
    void aWholeTrailThatWasChainedIsVerified() {
        AuditEvent event = record();
        chainTheWholeTrail();
        audit.succeed(event, 1);
        writer.appendBatch();

        Verification done = finished(verifications.request(List.of()));

        assertThat(done.progress().finding()).isNull();
        // Other tests may have left records that are older than the chain keeps.
        assertThat(done.status())
                .isIn(AuditVerificationStatus.VERIFIED, AuditVerificationStatus.VERIFIED_WITHIN_RETENTION);
        assertThat(done.progress().records()).isPositive();
        assertThat(done.progress().later()).as("its own audit record").isPositive();
        assertThat(jdbc.queryForObject(
                        "SELECT outcome FROM audit_event WHERE id = ?", String.class, done.auditEventId()))
                .isEqualTo("SUCCESS");
    }

    /** Somebody with access to the database gets past the guard, and the change is chained like any other. */
    private void changeAFinished(AuditEvent event) {
        tx.executeWithoutResult(_ -> {
            jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER tg_audit_event_guard");
            jdbc.update("UPDATE audit_event SET username = 'mallory' WHERE id = ?", event.getId());
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER tg_audit_event_guard");
        });
    }

    @Test
    void aFinishedRecordThatIsChangedIsFoundBeforeAndAfterItIsChainedAgain() {
        AuditEvent event = record();
        audit.succeed(event, 1);
        chainTheWholeTrail();
        AuditPosition before = positionOf(event.getId());

        changeAFinished(event);

        assertThat(positionOf(event.getId())).as("the trigger moved it").isGreaterThan(before);
        Verification waiting = finished(verifications.request(List.of()));
        assertThat(waiting.progress().finding().code()).isEqualTo(AuditChainFindingCode.RECORD_CHANGED);
        assertThat(waiting.progress().finding().eventId()).isEqualTo(event.getId());

        writer.tick();

        assertThat(entriesOf(event)).hasSizeGreaterThanOrEqualTo(2);
        Verification chained = finished(verifications.request(List.of()));
        assertThat(chained.status()).isEqualTo(AuditVerificationStatus.BROKEN);
        assertThat(chained.progress().findings()).isEqualTo(1);
        assertThat(chained.progress().finding().code()).isEqualTo(AuditChainFindingCode.RECORD_REWRITTEN);
        assertThat(chained.progress().finding().eventId()).isEqualTo(event.getId());
    }

    /** A trail of its own, so that a verdict is about this test alone. */
    private void emptyTrail() {
        jdbc.update("DELETE FROM audit_event");
    }

    private long insert(String action, String target, String age, Map<String, String> params) {
        return jdbc.queryForObject(
                "INSERT INTO audit_event (ts, action, target_type, target_name, outcome, params)"
                        + " VALUES (now() - ?::interval, ?, 'STORE', ?, 'SUCCESS', ?::jsonb) RETURNING id",
                Long.class,
                age,
                action,
                target,
                JsonMapper.builder().build().writeValueAsString(params));
    }

    /** What a purge that began {@code age} ago with this cutoff leaves in the trail. */
    private long purgeRecord(String store, Instant cutoff, String age) {
        return insert("PURGE_STORE", store, age, Map.of("cutoff", cutoff.toString()));
    }

    /** Somebody with access to the database gets past the trigger too, and chooses the place in the trail. */
    private void beyondTheTrigger(Runnable write) {
        tx.executeWithoutResult(_ -> {
            jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER tg_audit_event_position");
            jdbc.execute("ALTER TABLE audit_event ALTER COLUMN pos_txid SET DEFAULT '4611686018427387904'");
            jdbc.execute("ALTER TABLE audit_event ALTER COLUMN pos_seq SET DEFAULT 1");
            write.run();
            jdbc.execute("ALTER TABLE audit_event ALTER COLUMN pos_txid DROP DEFAULT");
            jdbc.execute("ALTER TABLE audit_event ALTER COLUMN pos_seq DROP DEFAULT");
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER tg_audit_event_position");
        });
    }

    @Test
    void aMadeUpPurgeThatIsKeptOutOfTheChainHidesNoDeletedRecord() {
        emptyTrail();
        AuditEvent event = record();
        audit.succeed(event, 1);
        chainTheWholeTrail();
        long entry = entriesOf(event).getLast().seq();
        jdbc.update("DELETE FROM audit_event WHERE id = ?", event.getId());
        jdbc.update("UPDATE audit_feed_state SET retained_from = now()");
        Instant cutoff = Instant.now().plusSeconds(3600);
        beyondTheTrigger(() -> purgeRecord("audit", cutoff, "-2 days"));
        writer.tick();

        Verification done = finished(verifications.request(List.of()));

        assertThat(done.status()).isEqualTo(AuditVerificationStatus.BROKEN);
        assertThat(done.progress().findings())
                .as("the deleted record and the made-up one")
                .isEqualTo(2);
        assertThat(done.progress().finding())
                .isEqualTo(
                        new VerificationProgress.Finding(AuditChainFindingCode.RECORD_DELETED, entry, event.getId()));

        jdbc.update("DELETE FROM audit_event WHERE action = 'PURGE_STORE'");
        purgeRecord("audit", cutoff, "0");
        writer.tick();

        assertThat(finished(verifications.request(List.of())).progress().findings())
                .as("no purge has such a cutoff")
                .isEqualTo(1);
    }

    /**
     * A trail of two pages and one record, chained, whose oldest record was then deleted, with a purge record made up to
     * explain it: with this id, and at a place that is chained already, so it never gets an entry.
     */
    private VerificationProgress deletedAndExplainedByAPurgeWithTheId(LongUnaryOperator idByOldest) {
        emptyTrail();
        long oldest = insert(ACTION, "orders", "40 days", Map.of());
        jdbc.update(
                "INSERT INTO audit_event (action, target_type, outcome) SELECT ?, 'TEST', 'SUCCESS'"
                        + " FROM generate_series(1, ?)",
                ACTION,
                2 * Verifier.PAGE);
        chainTheWholeTrail();
        AuditPosition taken = positionOf(oldest);
        assertThat(jdbc.update("DELETE FROM audit_event WHERE id = ?", oldest)).isEqualTo(1);
        jdbc.update("UPDATE audit_feed_state SET retained_from = now() - interval '35 days'");
        tx.executeWithoutResult(_ -> {
            jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER tg_audit_event_position");
            jdbc.update(
                    "INSERT INTO audit_event (id, ts, action, target_name, outcome, params, pos_txid, pos_seq)"
                            + " OVERRIDING SYSTEM VALUE VALUES (?, now() + interval '1 second', 'PURGE_STORE', 'audit',"
                            + " 'SUCCESS', jsonb_build_object('cutoff', ?::text), ?::text::xid8, ?)",
                    idByOldest.applyAsLong(oldest),
                    Instant.now().minus(Duration.ofDays(31)).toString(),
                    Long.toString(taken.txid()),
                    taken.seq());
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER tg_audit_event_position");
        });
        writer.tick();

        Verification done = finished(verifications.request(List.of()));

        assertThat(done.status()).isEqualTo(AuditVerificationStatus.BROKEN);
        assertThat(done.progress().removed()).isZero();
        assertThat(done.progress().finding().code()).isEqualTo(AuditChainFindingCode.RECORD_DELETED);
        assertThat(done.progress().finding().eventId()).isEqualTo(oldest);
        return done.progress();
    }

    @Test
    void aMadeUpPurgeWithANegativeIdExplainsNothingAndIsFound() {
        assertThat(deletedAndExplainedByAPurgeWithTheId(_ -> -1).findings()).isEqualTo(2);
    }

    @Test
    void aMadeUpPurgeWithTheLowestIdThereIsExplainsNothingAndIsFound() {
        assertThat(deletedAndExplainedByAPurgeWithTheId(_ -> Long.MIN_VALUE).findings())
                .isEqualTo(2);
    }

    @Test
    void aMadeUpPurgeWithTheIdOfAnotherRecordExplainsNothingAndIsFound() {
        assertThat(deletedAndExplainedByAPurgeWithTheId(oldest -> oldest + 7).findings())
                .isEqualTo(2);
    }

    @Test
    void aMadeUpPurgeWithTheIdOfTheLastRecordOfAPageExplainsNothingAndIsFound() {
        // The second page: the first one ends earlier in the trail than in the chain, because the oldest record is
        // gone.
        assertThat(deletedAndExplainedByAPurgeWithTheId(oldest -> oldest + 2 * Verifier.PAGE - 1)
                        .findings())
                .isEqualTo(2);
    }

    @Test
    void anInsertedRecordThatIsKeptOutOfTheChainIsFound() {
        emptyTrail();
        record();
        chainTheWholeTrail();
        beyondTheTrigger(() -> insert(ACTION, "orders", "-2 days", Map.of()));
        writer.tick();

        Verification done = finished(verifications.request(List.of()));

        assertThat(done.progress().findings()).isEqualTo(1);
        assertThat(done.progress().finding().code()).isEqualTo(AuditChainFindingCode.RECORD_OUT_OF_REACH);
    }

    @Test
    void aRecordThatIsChangedAfterRetentionRemovedItsEntryIsNotCalledChecked() {
        emptyTrail();
        long id = insert(ACTION, "orders", "8 days", Map.of());
        chainTheWholeTrail();
        Instant cutoff = Instant.now().minus(Duration.ofDays(7));
        purgeRecord("audit-chain", cutoff, "0");
        assertThat(retention.purgeBatch(cutoff, 1000)).isEqualTo(1);
        writer.tick();
        Verification before = finished(verifications.request(List.of()));
        assertThat(before.status()).isEqualTo(AuditVerificationStatus.VERIFIED_WITHIN_RETENTION);

        tx.executeWithoutResult(_ -> {
            jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER tg_audit_event_guard");
            jdbc.update("UPDATE audit_event SET username = 'mallory' WHERE id = ?", id);
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER tg_audit_event_guard");
        });
        writer.tick();
        Verification after = finished(verifications.request(List.of()));

        assertThat(entries())
                .filteredOn(e -> Long.valueOf(id).equals(e.eventId()))
                .hasSize(1);
        assertThat(after.status()).isEqualTo(AuditVerificationStatus.INCOMPLETE);
        assertThat(after.progress().notProvable()).isEqualTo(1);
        assertThat(after.progress().findings()).isZero();
    }

    private void hold(String action, String placed) {
        jdbc.update(
                "INSERT INTO audit_legal_hold (placed_at, reason, placed_by_username, action)"
                        + " VALUES (now() - ?::interval, 'test', 'alice', ?)",
                placed,
                action);
    }

    @Test
    void aHeldRecordThatIsDeletedByHandIsFoundWhenTheHoldWasThereBeforeAnyPurge() {
        emptyTrail();
        long id = insert(ACTION, "orders", "40 days", Map.of());
        chainTheWholeTrail();
        jdbc.update("DELETE FROM audit_event WHERE id = ?", id);
        jdbc.update("UPDATE audit_feed_state SET retained_from = now() - interval '35 days'");
        purgeRecord("audit", Instant.now().minus(Duration.ofDays(31)), "0");
        writer.tick();
        hold(ACTION, "5 days");
        hold("SOMETHING_ELSE", "39 days");

        VerificationProgress possible =
                finished(verifications.request(List.of())).progress();
        assertThat(possible.findings())
                .as("a purge can have come before the hold")
                .isZero();
        assertThat(possible.removed()).isEqualTo(1);

        hold(ACTION, "39 days");

        VerificationProgress held = finished(verifications.request(List.of())).progress();
        assertThat(held.finding().code()).isEqualTo(AuditChainFindingCode.RECORD_DELETED);
        assertThat(held.finding().eventId()).isEqualTo(id);
    }

    @Test
    void aRefusalThatIsRepeatedIsNoFinding() {
        AuditEvent event =
                audit.refused(Actor.ofSystem(), ACTION, "TEST", "orders", null, Map.of("n", 1), "Not allowed");
        chainTheWholeTrail();
        audit.recount(event, 2);
        writer.tick();
        audit.recount(event, 3);

        Verification done = finished(verifications.request(List.of()));

        assertThat(entriesOf(event)).hasSize(2);
        assertThat(done.progress().finding()).isNull();
    }

    @Test
    void anAuditRecordThatWasNotEndedWithItsVerificationIsEndedLater() {
        startHere();
        record();
        writer.tick();
        Verification run = verifications.request(List.of());
        // As when Rahdar stops between the two.
        assertThat(jdbc.update(
                        "UPDATE audit_chain_verification SET status = 'FAILED', finished_at = now() - interval '2 minutes'"
                                + " WHERE id = ?",
                        run.id()))
                .isEqualTo(1);
        String outcome = "SELECT outcome FROM audit_event WHERE id = ?";
        assertThat(jdbc.queryForObject(outcome, String.class, run.auditEventId()))
                .isEqualTo("PENDING");

        verifications.tick();

        assertThat(jdbc.queryForObject(outcome, String.class, run.auditEventId()))
                .isEqualTo("FAILURE");
        assertThat(jdbc.queryForObject(
                        "SELECT recorded FROM audit_chain_verification WHERE id = ?", Boolean.class, run.id()))
                .isTrue();
    }

    @Test
    void aCancelledVerificationEndsAndAnotherCanBeAskedFor() {
        startHere();
        record();
        writer.tick();
        Verification first = verifications.request(List.of());

        Verification cancelled = verifications.cancel(first.id());
        verifications.tick();

        assertThat(cancelled.status()).isEqualTo(AuditVerificationStatus.CANCELLED);
        assertThat(verifications.get(first.id())).isEqualTo(cancelled);
        assertThat(verifications.request(List.of()).status()).isEqualTo(AuditVerificationStatus.RUNNING);
    }

    @Test
    void onlyWellFormedHeadsAreCompared() {
        startHere();
        record();
        writer.tick();

        for (ChainHead head : List.of(new ChainHead(0, "a".repeat(64)), new ChainHead(1, "A".repeat(64)))) {
            assertThatThrownBy(() -> verifications.request(List.of(head))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    // ---- who may -------------------------------------------------------------------------------------

    @Test
    void withoutThePermissionNothingIsReadOrChanged() {
        user.signIn("audit:export", "audit:hold", "data:write");

        for (Runnable attempt : List.<Runnable>of(
                () -> chain.overview(),
                () -> chain.entries(null, 10),
                () -> chain.start(),
                () -> chain.stop(),
                () -> verifications.list(null, 10),
                () -> verifications.request(List.of()))) {
            assertThatThrownBy(attempt::run).isInstanceOf(AccessDeniedException.class);
        }
        assertThat(store.state().running()).isFalse();
    }
}
