package io.github.sudoitir.rahdar.kernel.auditfeed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.lifecycle.AuditHoldRelease;
import io.github.sudoitir.rahdar.support.GateProbe;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.RowRace;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

/** Placing, listing and releasing legal holds (ADR-0305). What a purge does about them is in {@code AuditStoreTest}. */
@ExtendWith(OutputCaptureExtension.class)
class LegalHoldsIntegrationTest extends PostgresIntegrationTest {

    private static final String ACTION = "LEGAL_HOLD_TEST";
    private static final String REASON = "The matter of J. Doe";
    private static final AuditHold RECORDS = new AuditHold(null, null, null, null, ACTION, null, null);

    @Autowired
    private AuditHoldRelease release;

    @Autowired
    LegalHolds holds;

    @Autowired
    LegalHoldStore store;

    @Autowired
    HoldlessReplicas older;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    private GateProbe user;

    @BeforeEach
    void start() {
        clear();
        jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now()"
                + " WHERE NOT ('legal-holds' = ANY (capabilities))");
        user = new GateProbe(jdbc);
        user.signIn(AuditFeedPermissions.HOLD);
    }

    @AfterEach
    void clear() {
        // The row trigger does not see this.
        jdbc.execute("TRUNCATE audit_legal_hold_release, audit_legal_hold");
        jdbc.update("DELETE FROM audit_event WHERE action = ? OR target_type = 'LEGAL_HOLD'", ACTION);
        SecurityContextHolder.clearContext();
    }

    private void record(String username, UUID clusterId, String clusterName) {
        jdbc.update(
                "INSERT INTO audit_event (ts, action, username, cluster_id, cluster_name) VALUES (now(), ?, ?, ?, ?)",
                ACTION,
                username,
                clusterId,
                clusterName);
    }

    private UUID olderReplica(String state) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, capabilities, id)"
                        + " VALUES (now(), now(), 'old-host', '2026.12.22', ?, '{approval-policies}', ?)",
                state,
                id);
        return id;
    }

    private static AuditHold ofUser(String username) {
        return new AuditHold(null, null, null, username, ACTION, null, null);
    }

    // ---- the history ---------------------------------------------------------------------------------

    @Test
    void aReleasedHoldStaysInTheListWithWhoAndWhen() {
        LegalHold first = holds.place("  " + REASON + " ", RECORDS);
        LegalHold second = holds.place("Another", RECORDS);
        assertThat(holds.get(first.id())).isEqualTo(first);
        assertThat(first.reason()).isEqualTo(REASON);

        LegalHold released = holds.release(first.id(), "Settled");

        assertThat(released.active()).isFalse();
        assertThat(released.placedByUsername()).isEqualTo("gate-probe");
        assertThat(released.release().releasedByUsername()).isEqualTo("gate-probe");
        assertThat(released.release().releasedAt()).isAfterOrEqualTo(first.placedAt());
        assertThat(released.release().reason()).isEqualTo("Settled");
        assertThat(user.recorded()).containsExactly("legal-hold.release SUCCEEDED");
        assertThat(holds.list(true, null, 50).data()).containsExactly(second);
        assertThat(holds.list(false, null, 50).data()).containsExactly(released);
        assertThat(holds.standing().active()).isEqualTo(1);
        assertThatThrownBy(() -> holds.release(first.id(), "Again"))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(AuditFeedProblems.LEGAL_HOLD_RELEASED));
        assertThatThrownBy(() -> holds.release(UUID.randomUUID(), "Unknown")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theListIsReadPageByPageNewestFirst() {
        List<UUID> placed = List.of(
                holds.place("1", RECORDS).id(),
                holds.place("2", RECORDS).id(),
                holds.place("3", RECORDS).id());

        CursorPage<LegalHold> first = holds.list(null, null, 2);
        CursorPage<LegalHold> last = holds.list(null, UUID.fromString(first.next()), 2);

        assertThat(first.data()).extracting(LegalHold::id).containsExactly(placed.get(2), placed.get(1));
        assertThat(last.data()).extracting(LegalHold::id).containsExactly(placed.getFirst());
        assertThat(last.hasNext()).isFalse();
        assertThatThrownBy(() -> holds.list(null, UUID.randomUUID(), 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStoredHoldAndItsReleaseNeverChange() {
        LegalHold hold = holds.place(REASON, RECORDS);
        holds.release(hold.id(), "Settled");

        for (String change : List.of(
                "UPDATE audit_legal_hold SET action = 'OTHER'",
                "DELETE FROM audit_legal_hold",
                "UPDATE audit_legal_hold_release SET released_at = now()",
                "DELETE FROM audit_legal_hold_release")) {
            assertThatThrownBy(() -> jdbc.update(change)).as(change).isInstanceOf(DataAccessException.class);
        }
        assertThat(holds.get(hold.id()).active()).isFalse();
    }

    @Test
    void aHoldFromElsewhereKeepsItsIdAuthorAndTimes() {
        Instant placedAt = Instant.parse("2024-03-01T10:00:00Z");
        Instant releasedAt = Instant.parse("2025-03-01T10:00:00Z");
        LegalHold released = new LegalHold(
                UUID.randomUUID(),
                REASON,
                RECORDS,
                null,
                UUID.randomUUID(),
                "someone-else",
                placedAt,
                new LegalHold.Release(UUID.randomUUID(), "another", releasedAt, "Settled"));

        tx.executeWithoutResult(_ -> store.add(released));

        assertThat(holds.get(released.id())).isEqualTo(released);
        assertThat(store.active()).isEmpty();
        assertThatThrownBy(() -> store.add(released))
                .as("without a transaction it would not have the lock")
                .isInstanceOf(IllegalStateException.class);
    }

    /**
     * Whoever places a hold while one is active lets it pass beside an older release, because the active one keeps that
     * out. So the active one may not end in between.
     */
    @Test
    void aReleaseWaitsForAHoldThatIsBeingPlaced() {
        LegalHold first = holds.place(REASON, RECORDS);

        Throwable failure = RowRace.against(
                tx,
                jdbc,
                () -> holds.place("Another", RECORDS),
                () -> holds.release(first.id(), "Settled"),
                () -> assertThat(store.get(first.id()).orElseThrow().active()).isTrue());

        assertThat(failure).isNull();
        assertThat(holds.list(true, null, 50).data())
                .extracting(LegalHold::reason)
                .containsExactly("Another");
    }

    // ---- what is refused -----------------------------------------------------------------------------

    @Test
    void aHoldNeedsAReasonAndSaysWhatItCovers() {
        AuditHold nothing = new AuditHold(null, null, null, " ", null, null, null);
        AuditHold backwards = new AuditHold(Instant.now(), Instant.EPOCH, null, null, null, null, null);
        AuditHold unknownCluster = new AuditHold(null, null, UUID.randomUUID(), null, null, null, null);

        for (AuditHold covers : List.of(nothing, backwards, unknownCluster)) {
            assertThatThrownBy(() -> holds.place(REASON, covers)).isInstanceOf(IllegalArgumentException.class);
        }
        for (String reason : List.of(" ", "x".repeat(1001))) {
            assertThatThrownBy(() -> holds.place(reason, RECORDS)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(holds.standing().active()).isZero();
    }

    @Test
    void theTimesOfAHoldAreInTheYearsOneTo9999() {
        Instant first = Instant.parse("0001-01-01T00:00:00Z");
        Instant last = Instant.parse("9999-12-31T23:59:59.999999Z");
        for (Instant outside : List.of(first.minusNanos(1), last.plusNanos(1000), Instant.MIN, Instant.MAX)) {
            for (AuditHold covers : List.of(
                    new AuditHold(outside, null, null, null, ACTION, null, null),
                    new AuditHold(null, outside, null, null, ACTION, null, null))) {
                assertThatThrownBy(() -> holds.place(REASON, covers))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("1 to 9999");
            }
        }
        record("alice", null, null);

        LegalHold hold = holds.place(REASON, new AuditHold(first, last, null, null, ACTION, null, null));

        assertThat(holds.get(hold.id())).isEqualTo(hold);
        assertThat(holds.covered(hold)).isEqualTo(new HeldRecords.Count(1, false));
    }

    @Test
    void theRecordsOfARemovedClusterCanBeHeld() {
        UUID removed = UUID.randomUUID();
        record("alice", removed, "old-cluster");

        LegalHold hold = holds.place(REASON, new AuditHold(null, null, removed, null, null, null, null));

        assertThat(hold.clusterName()).isEqualTo("old-cluster");
    }

    @Test
    void atMostTwoHundredHoldsAreActive() {
        jdbc.update(
                "INSERT INTO audit_legal_hold (reason, placed_by_username, action) SELECT 'n ' || n, 'test', ?"
                        + " FROM generate_series(1, ?) n",
                ACTION,
                LegalHolds.MAX_ACTIVE);

        assertThatThrownBy(() -> holds.place(REASON, RECORDS))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type()).isEqualTo(AuditFeedProblems.LEGAL_HOLD_LIMIT))
                .hasMessageContaining("200");

        holds.release(holds.list(true, null, 1).data().getFirst().id(), "Settled");
        assertThat(holds.place(REASON, RECORDS).active()).isTrue();
    }

    @Test
    void theFirstHoldWaitsWhileAnOlderReleaseRunsAlsoWhenThatDrains() {
        for (String state : List.of("ready", "draining")) {
            UUID id = olderReplica(state);
            try {
                assertThatThrownBy(() -> holds.place(REASON, RECORDS))
                        .isInstanceOfSatisfying(
                                ConflictException.class,
                                e -> assertThat(e.type()).isEqualTo(AuditFeedProblems.LEGAL_HOLD_RELEASES_DIFFER))
                        .hasMessageContainingAll("2026.12.22", "old-host");
            } finally {
                jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", id);
            }
        }

        assertThat(holds.place(REASON, RECORDS).active()).isTrue();
    }

    @Test
    void anOlderReplicaThatJoinsLaterIsReportedAndStopsNoFurtherHold(CapturedOutput output) {
        UUID id = olderReplica("ready");
        try {
            older.report();
            assertThat(output).as("there is no hold").doesNotContain(id.toString());
            jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", id);
            holds.place(REASON, RECORDS);
            id = olderReplica("ready");

            older.report();

            assertThat(output).contains("older-replica id=" + id);
            assertThat(holds.standing().instancesWithoutHolds()).isEqualTo(1);
            assertThat(holds.place("Another", RECORDS).active()).isTrue();
        } finally {
            jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", id);
        }
    }

    @Test
    void withoutThePermissionNothingIsReadPlacedOrReleased() {
        LegalHold hold = holds.place(REASON, RECORDS);
        user.signIn("data:write", "audit:export", "cluster:read");

        for (Runnable attempt : List.<Runnable>of(
                () -> holds.list(null, null, 50),
                () -> holds.get(hold.id()),
                () -> holds.preview(RECORDS),
                () -> holds.pendingReleases(),
                () -> release.retention(),
                () -> release.preview(hold.id()),
                () -> holds.place(REASON, RECORDS),
                () -> holds.release(hold.id(), "Settled"))) {
            assertThatThrownBy(attempt::run).isInstanceOf(AccessDeniedException.class);
        }
        assertThat(store.countActive()).isEqualTo(1);
    }

    // ---- what is recorded, and where the reason goes ---------------------------------------------------

    @Test
    void bothAreAuditedAndTheReasonIsInNoEventAndNoLog(CapturedOutput output) {
        LegalHold hold = holds.place(REASON, RECORDS);
        holds.release(hold.id(), "Settled with J. Doe");

        List<String> events = jdbc.queryForList(
                "SELECT action || ' ' || outcome || ' ' || coalesce(params::text, '') FROM audit_event"
                        + " WHERE target_type = 'LEGAL_HOLD' AND target_name = ? ORDER BY id",
                String.class,
                hold.id().toString());
        assertThat(events).hasSize(2);
        assertThat(events.get(0)).startsWith("PLACE_LEGAL_HOLD SUCCESS").contains(ACTION);
        assertThat(events.get(1)).startsWith("RELEASE_LEGAL_HOLD SUCCESS");
        assertThat(String.join("", events)).doesNotContain("J. Doe");
        assertThat(output).contains(hold.id().toString()).doesNotContain("J. Doe");
        assertThat(hold.toString() + holds.get(hold.id()).release()).doesNotContain("J. Doe");
    }

    // ---- names ---------------------------------------------------------------------------------------

    @Test
    void aUserIsHeldInTheSpellingOfTheAccountAndAnybodyElseAsTyped() {
        String account = "Hold-" + UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (username) VALUES (?)", account);
        try {
            record(account, null, null);

            LegalHold hold = holds.place(REASON, ofUser(" " + account.toUpperCase(Locale.ROOT)));

            assertThat(hold.records().username()).isEqualTo(account);
            assertThat(holds.covered(hold)).isEqualTo(new HeldRecords.Count(1, false));

            // Records from when the account was spelled differently.
            String before = account.toUpperCase(Locale.ROOT);
            record(before + " [token: ci]", null, null);
            LegalHold asTyped = holds.place(REASON, ofUser(before));
            assertThat(asTyped.records().username()).isEqualTo(before);
            assertThat(holds.covered(asTyped)).isEqualTo(new HeldRecords.Count(1, false));

            LegalHold nobody = holds.place(REASON, ofUser("Nobody-Here"));
            assertThat(nobody.records().username()).isEqualTo("Nobody-Here");
            assertThat(holds.covered(nobody)).isEqualTo(new HeldRecords.Count(0, false));
        } finally {
            jdbc.update("DELETE FROM app_user WHERE username = ?", account);
        }
    }

    @Test
    void theNameOfATargetKeepsItsSpaces() {
        LegalHold hold = holds.place(REASON, new AuditHold(null, null, null, null, ACTION, " QUEUE ", " orders "));

        assertThat(hold.records().targetType()).isEqualTo("QUEUE");
        assertThat(hold.records().targetName()).isEqualTo(" orders ");
    }

    // ---- counting ------------------------------------------------------------------------------------

    @Test
    void thePreviewCountsWhatAUserDidAlsoWithAToken() {
        record("alice", null, null);
        record("alice [token: ci]", null, null);
        record("alicent", null, null);
        record(null, null, null);

        assertThat(holds.preview(ofUser("alice")).total()).isEqualTo(new HeldRecords.Count(2, false));
        assertThat(holds.preview(RECORDS))
                .isEqualTo(new HeldRecords.ByMonth(
                        new HeldRecords.Count(4, false),
                        List.of(new HeldRecords.Month(YearMonth.now(ZoneOffset.UTC), 4))));
        assertThat(holds.preview(new AuditHold(Instant.now().plusSeconds(3600), null, null, null, ACTION, null, null))
                        .total())
                .isEqualTo(new HeldRecords.Count(0, false));
    }

    @Test
    void aCountThatStopsAtItsBoundSaysAtLeast() {
        for (int i = 0; i < 4; i++) {
            record("alice", null, null);
        }

        assertThat(new HeldRecords(jdbc, tx, 3).count(List.of(RECORDS), null))
                .isEqualTo(new HeldRecords.Count(3, true));
        assertThat(new HeldRecords(jdbc, tx, 4).count(List.of(RECORDS), null))
                .isEqualTo(new HeldRecords.Count(4, false));
    }
}
