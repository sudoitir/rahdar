package io.github.sudoitir.rahdar.kernel.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditReceiver;
import io.github.sudoitir.rahdar.kernel.audit.AuditRetentionHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedProblems;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedSettings;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditPurgeRefused;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures.FakeHandle;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures.TestHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceiverFixtures.TestReceiver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceivers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard.Plan;
import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.SqlIdentifier;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.DetachedPartition;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionDrops;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionMaintainer;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.RowRace;
import io.github.sudoitir.rahdar.support.TestPartitions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToLongFunction;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** The audit trail is kept forever until an administrator sets a retention, and its purge is itself recorded. */
@ExtendWith(AdminAuthenticationExtension.class)
class AuditStoreTest extends PostgresIntegrationTest {

    private static final String RETENTION = "lifecycle.audit.retention";
    private static final String OLD = "AUDIT_STORE_TEST_OLD";
    private static final String RECENT = "AUDIT_STORE_TEST_RECENT";

    @Autowired
    AuditStore store;

    @Autowired
    Housekeeper housekeeper;

    @Autowired
    LifecycleRegistry registry;

    @Autowired
    SettingsService settings;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AuditReceivers receivers;

    @Autowired
    PurgeStatus purgeStatus;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PartitionDrops drops;

    @Autowired
    LegalHolds holds;

    @Autowired
    AuditFollowers followers;

    @Autowired
    AuditRetentionGuard guard;

    @Autowired
    LifecycleService lifecycle;

    @Autowired
    AuditHoldRelease release;

    @Autowired
    PartitionMaintainer maintainer;

    @BeforeEach
    void events() {
        // The first hold is refused while a replica of an older release runs, and other tests leave some behind.
        jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now()"
                + " WHERE NOT ('legal-holds' = ANY (capabilities))");
        jdbc.update("DELETE FROM audit_event WHERE action = 'PURGE_STORE' AND target_name = 'audit'");
        for (int i = 0; i < 5; i++) {
            insert(OLD, i == 0 ? null : 1L, "60 days");
        }
        insert(RECENT, null, "1 day");
    }

    @AfterEach
    void cleanUp() {
        // The row trigger does not see this.
        jdbc.execute("TRUNCATE audit_legal_hold_release, audit_legal_hold");
        ReflectionTestUtils.setField(store, "noDropBefore", Instant.EPOCH);
        ReflectionTestUtils.setField(store, "noSettlingBefore", Instant.EPOCH);
        settings.reset(RETENTION);
        settings.reset(AuditFeedSettings.MAX_UNACKNOWLEDGED_AGE);
        jdbc.update("DELETE FROM audit_receiver WHERE plugin_id LIKE 'audit-store-test-%'");
        jdbc.update("DELETE FROM audit_event WHERE action IN (?, ?, ?, 'PURGE_STORE')", OLD, RECENT, ANCIENT);
    }

    private void insert(String action, Long parentId, String age) {
        jdbc.update(
                "INSERT INTO audit_event (ts, action, parent_id) VALUES (now() - ?::interval, ?, ?)",
                age,
                action,
                parentId);
    }

    private long count(String action) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_event WHERE action = ?", Long.class, action);
    }

    @Test
    void keptForeverByDefault() {
        assertThat(registry.retention("audit")).isEmpty();

        housekeeper.purgeAll();

        assertThat(count(OLD)).isEqualTo(5);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action = 'PURGE_STORE' AND target_name = 'audit'",
                        Long.class))
                .isZero();
    }

    @Test
    void previewCountsWhatIsOldAndDeletesNothing() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(30));

        assertThat(store.preview(cutoff).rows()).isGreaterThanOrEqualTo(5);

        assertThat(count(OLD)).isEqualTo(5);
    }

    @Test
    void batchesRemoveOnlyWhatQualifiesAndFinallyReturnZero() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(30));
        long old = store.preview(cutoff).rows();

        long purged = 0;
        long batch;
        do {
            batch = store.purgeBatch(cutoff, 2);
            purged += batch;
        } while (batch > 0);

        assertThat(purged).isEqualTo(old);
        assertThat(count(OLD)).isZero();
        assertThat(count(RECENT)).isEqualTo(1);
    }

    @Test
    void aConfiguredRetentionPurgesOldEventsAndRecordsOnePurge() {
        long old = store.preview(Instant.now().minus(Duration.ofDays(30))).rows();
        settings.put(RETENTION, "30d");

        housekeeper.purgeAll();

        assertThat(count(OLD)).isZero();
        assertThat(count(RECENT)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                        "SELECT affected_count FROM audit_event WHERE action = 'PURGE_STORE' AND target_name = 'audit'",
                        Long.class))
                .containsExactly(old);
    }

    private FakeHandle holder(TestHold hold) {
        String id = "audit-store-test-hold";
        AuditReceiverFixtures.installHolder(jdbc, id);
        FakeHandle handle = new FakeHandle(id, false, true, Map.of(AuditRetentionHold.class, hold));
        receivers.attach(handle);
        return handle;
    }

    private void release(FakeHandle handle) {
        receivers.detach(handle);
        AuditReceiverFixtures.removeHolder(jdbc, handle.id());
    }

    private long purgeAll() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(30));
        long purged = 0;
        long batch;
        do {
            batch = store.purgeBatch(cutoff, 100);
            purged += batch;
        } while (batch > 0);
        return purged;
    }

    @Test
    void aHeldRecordIsLeftAloneWhateverTheRetention() {
        TestHold hold = new TestHold();
        hold.holds = List.of(new AuditHold(null, null, null, null, OLD, null, null));
        FakeHandle handle = holder(hold);
        try {
            purgeAll();

            assertThat(count(OLD)).isEqualTo(5);

            hold.holds = List.of();
            purgeAll();

            assertThat(count(OLD)).isZero();
        } finally {
            release(handle);
        }
    }

    @Test
    void aHoldThatThrowsRefusesThePurgeAndTheRunReportsWhy() {
        TestHold hold = new TestHold();
        hold.failure = new IllegalStateException("evidence store offline");
        FakeHandle handle = holder(hold);
        try {
            settings.put(RETENTION, "30d");

            assertThatThrownBy(this::purgeAll)
                    .isInstanceOf(AuditPurgeRefused.class)
                    .hasMessageContaining("audit-store-test-hold")
                    .hasMessageContaining("evidence store offline");
            housekeeper.purgeAll();

            assertThat(count(OLD)).isEqualTo(5);
            assertThat(purgeStatus.all().get("audit").error()).contains("evidence store offline");
        } finally {
            release(handle);
        }
    }

    @Test
    void aHoldPluginThatIsNotRunningHereRefusesThePurge() {
        AuditReceiverFixtures.installHolder(jdbc, "audit-store-test-hold");
        try {
            assertThatThrownBy(this::purgeAll)
                    .isInstanceOf(AuditPurgeRefused.class)
                    .hasMessageContaining("not running on this replica");
            assertThat(count(OLD)).isEqualTo(5);
        } finally {
            AuditReceiverFixtures.removeHolder(jdbc, "audit-store-test-hold");
        }
    }

    @Test
    void aDisabledHoldPluginStillRefusesThePurgeUntilItIsUninstalled() {
        String id = "audit-store-test-hold";
        AuditReceiverFixtures.installHolder(jdbc, id);
        try {
            jdbc.update("UPDATE plugin_install SET status = 'disabled' WHERE id = ?", id);
            settings.put(RETENTION, "30d");

            housekeeper.purgeAll();

            assertThat(count(OLD)).isEqualTo(5);
            assertThat(purgeStatus.all().get("audit").error()).contains(id, "is disabled", "uninstall it");

            jdbc.update("UPDATE plugin_install SET status = 'uninstalled' WHERE id = ?", id);
            housekeeper.purgeAll();

            assertThat(count(OLD)).isZero();
        } finally {
            AuditReceiverFixtures.removeHolder(jdbc, id);
        }
    }

    @Test
    void aHoldThatNamesTooManyRefusesThePurge() {
        TestHold hold = new TestHold();
        hold.holds = Collections.nCopies(201, new AuditHold(null, null, null, null, "NOTHING", null, null));
        FakeHandle handle = holder(hold);
        try {
            assertThatThrownBy(this::purgeAll)
                    .isInstanceOf(AuditPurgeRefused.class)
                    .hasMessageContaining("201");
            assertThat(count(OLD)).isEqualTo(5);
        } finally {
            release(handle);
        }
    }

    @Test
    void aHoldKeepsItsRecordsAlsoInTheHourThatAnAutumnNightRepeats() {
        // 02:35 in Berlin, the first of the two that night.
        Instant written = Instant.parse("2026-10-25T00:35:00Z");
        TestPartitions.ensure(jdbc, "audit_event", LocalDate.of(2026, 10, 25));
        jdbc.update("DELETE FROM audit_event WHERE action = ?", OLD);
        jdbc.update("INSERT INTO audit_event (ts, action) VALUES (?, ?)", Timestamp.from(written), OLD);
        AuditHold hold =
                new AuditHold(written.minusSeconds(300), written.plusSeconds(300), null, null, OLD, null, null);
        AuditRetentionGuard answers = mock(AuditRetentionGuard.class);
        when(answers.plan())
                .thenReturn(
                        new Plan(null, Instant.EPOCH, List.of(hold), List.of()),
                        new Plan(null, Instant.EPOCH, List.of(), List.of()));
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"));
        try {
            // Its own connections, because one takes the zone the JVM has when it is opened.
            JdbcTemplate inBerlin = new JdbcTemplate(
                    new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
            AuditStore own = new AuditStore(inBerlin, answers, mock(PartitionDrops.class));
            Instant cutoff = Instant.now().minus(Duration.ofDays(30));

            long purgedWithHold = own.preview(cutoff).rows();
            long purgedWithout = own.preview(cutoff).rows();

            assertThat(purgedWithHold).isEqualTo(purgedWithout - 1);
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test
    void recordsAReceiverHasNotAcknowledgedAreKeptUntilTheMaximumAgeThenPurgedWithAGap() {
        String pluginId = "audit-store-test-receiver";
        // The receiver refuses every batch, so the scheduled delivery job can never acknowledge the gap and remove it
        // between the purge and the assertion, as it did when the job ran in that window.
        TestReceiver receiver = new TestReceiver();
        receiver.failure = new IllegalStateException("not acknowledging");
        FakeHandle handle = new FakeHandle(pluginId, true, false, Map.of(AuditReceiver.class, receiver));
        receivers.attach(handle);
        try {
            settings.put(AuditFeedSettings.MAX_UNACKNOWLEDGED_AGE, "90d");

            purgeAll();

            assertThat(count(OLD)).isEqualTo(5);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM audit_receiver_gap WHERE plugin_id = ?", Long.class, pluginId))
                    .isZero();

            settings.put(AuditFeedSettings.MAX_UNACKNOWLEDGED_AGE, "45d");
            purgeAll();

            assertThat(count(OLD)).isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT sum(count) FROM audit_receiver_gap WHERE plugin_id = ? AND delivered_at IS NULL",
                            Long.class,
                            pluginId))
                    .isGreaterThanOrEqualTo(5);
        } finally {
            receivers.detach(handle);
        }
    }

    // ---- dropping a month ------------------------------------------------------------------------------

    private static final String ANCIENT = "AUDIT_STORE_TEST_ANCIENT";

    private static Instant thirtyDaysAgo() {
        return Instant.now().minus(Duration.ofDays(30));
    }

    /** One record in a month that ended before every cutoff here, whatever today is; the name of its partition. */
    private String ancient() {
        LocalDate day = LocalDate.now(ZoneOffset.UTC).minusDays(100);
        drops.interrupted(AuditStore.PARTITIONS).forEach(left -> jdbc.execute("DROP TABLE " + left));
        // Months are dropped from the oldest on, so this has to be the only one that is due.
        drops.expired(AuditStore.PARTITIONS, thirtyDaysAgo())
                .forEach(month -> drops.drop(AuditStore.PARTITIONS, month));
        jdbc.update("DELETE FROM audit_event WHERE ts < now() - interval '30 days'");
        TestPartitions.ensure(jdbc, "audit_event", day);
        jdbc.update(
                "INSERT INTO audit_event (ts, action) VALUES (?, ?)",
                Timestamp.from(day.atStartOfDay().toInstant(ZoneOffset.UTC)),
                ANCIENT);
        return "audit_event_p" + DateTimeFormatter.ofPattern("yyyyMM").format(day);
    }

    private boolean exists(String partition) {
        return jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, partition);
    }

    /** {@code attached}, {@code pending} or {@code alone}. */
    private String stateOf(String partition) {
        return jdbc.queryForObject("""
                SELECT coalesce((SELECT CASE WHEN inhdetachpending THEN 'pending' ELSE 'attached' END
                                 FROM pg_inherits WHERE inhrelid = to_regclass(?)), 'alone')""", String.class, partition);
    }

    /** Runs {@code meanwhile} while another connection has read the trail and not ended its transaction, as an export does. */
    private void whileTheTrailIsRead(Runnable meanwhile) throws SQLException {
        try (Connection reader = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement read = reader.createStatement()) {
            reader.setAutoCommit(false);
            read.execute("SELECT count(*) FROM audit_event");
            meanwhile.run();
            reader.rollback();
        }
    }

    /** What an earlier release leaves when something reads the trail while it drops a month. */
    private void interruptTheDetachOf(String partition) throws SQLException {
        whileTheTrailIsRead(() -> {
            try (Connection own = DriverManager.getConnection(
                            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                    Statement detach = own.createStatement()) {
                detach.execute("SET lock_timeout = '200ms'");
                assertThatThrownBy(() -> detach.execute(
                                "ALTER TABLE audit_event DETACH PARTITION " + partition + " CONCURRENTLY"))
                        .hasMessageContaining("lock timeout");
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(stateOf(partition)).isEqualTo("pending");
        assertThat(count(ANCIENT)).as("no query sees its records").isZero();
    }

    private FakeHandle receiverThatIsBehind() {
        TestReceiver receiver = new TestReceiver();
        receiver.failure = new IllegalStateException("not acknowledging");
        FakeHandle handle =
                new FakeHandle("audit-store-test-receiver", true, false, Map.of(AuditReceiver.class, receiver));
        receivers.attach(handle);
        return handle;
    }

    private long gaps() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM audit_receiver_gap WHERE plugin_id = 'audit-store-test-receiver'", Long.class);
    }

    @Test
    void aDropThatCannotHaveTheTrailLeavesTheMonthAndTellsNoGap() throws SQLException {
        String month = ancient();
        FakeHandle handle = receiverThatIsBehind();
        try {
            settings.put(AuditFeedSettings.MAX_UNACKNOWLEDGED_AGE, "45d");
            // No rows to purge in batches, so that a gap could only come from the drop.
            whileTheTrailIsRead(() -> store.purgeBatch(thirtyDaysAgo(), 0));

            assertThat(stateOf(month)).isEqualTo("attached");
            assertThat(count(ANCIENT)).isEqualTo(1);
            assertThat(gaps()).isZero();

            ReflectionTestUtils.setField(store, "noDropBefore", Instant.EPOCH);
            assertThat(purgeAll()).isEqualTo(1);
            assertThat(exists(month)).isFalse();
            assertThat(gaps()).isEqualTo(1);
        } finally {
            receivers.detach(handle);
        }
    }

    @Test
    void whileAMonthCannotBeDroppedItsRecordsArePurgedInBatches() throws SQLException {
        String month = ancient();

        whileTheTrailIsRead(() -> assertThat(purgeAll()).isEqualTo(1));

        assertThat(count(ANCIENT)).isZero();
        assertThat(stateOf(month)).isEqualTo("attached");
        assertThat(ReflectionTestUtils.getField(store, "noDropBefore"))
                .as("it does not hold everybody up again with the next batch")
                .isInstanceOfSatisfying(Instant.class, at -> assertThat(at).isAfter(Instant.now()));

        ReflectionTestUtils.setField(store, "noDropBefore", Instant.EPOCH);
        purgeAll();
        assertThat(exists(month)).isFalse();
    }

    @Test
    void aMonthWhoseDropWasInterruptedIsDropped() throws SQLException {
        String month = ancient();
        interruptTheDetachOf(month);

        assertThat(purgeAll()).as("its record is counted").isEqualTo(1);

        assertThat(exists(month)).isFalse();
    }

    @Test
    void aMonthWhoseDropWasInterruptedComesBackWhenAHoldCoversARecordInIt() throws SQLException {
        String month = ancient();
        interruptTheDetachOf(month);

        comesBackWhileHeld(month);
    }

    /** The position of the only record, read from its month, which may be in no query of the trail. */
    private String positionIn(String month) {
        return jdbc.queryForObject("SELECT pos_txid || '-' || pos_seq FROM " + month, String.class);
    }

    @Test
    void aMonthThatComesBackHasTheColumnsTheTrailGotSinceAndItsOldPositions() throws SQLException {
        String month = ancient();
        interruptTheDetachOf(month);
        jdbc.execute(
                "ALTER TABLE audit_event ADD COLUMN test_id uuid, ADD COLUMN test_kind text DEFAULT 'none' NOT NULL");
        try {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM pg_attribute WHERE attrelid = to_regclass(?) AND attname LIKE 'test%'",
                            Long.class, month))
                    .as("PostgreSQL leaves out a partition that is being detached")
                    .isZero();
            String before = positionIn(month);
            holds.place("Case 7", holdOn(ANCIENT));

            assertThat(purgeAll()).isZero();

            assertThat(stateOf(month)).isEqualTo("attached");
            assertThat(jdbc.queryForMap("SELECT test_id, test_kind FROM audit_event WHERE action = ?", ANCIENT))
                    .containsEntry("test_id", null)
                    .containsEntry("test_kind", "none");
            assertThat(positionIn(month)).isEqualTo(before);
            assertThat(jdbc.queryForObject("""
                    SELECT (SELECT count(*) FROM pg_index WHERE indrelid = to_regclass('audit_event')) = count(p.inhrelid)
                       AND count(*) = count(p.inhrelid)
                      FROM pg_index i LEFT JOIN pg_inherits p ON p.inhrelid = i.indexrelid
                     WHERE i.indrelid = to_regclass(?)""", Boolean.class, month))
                    .as("its indexes are those of the trail, and it has no other")
                    .isTrue();

            // The triggers of the trail are on it again.
            assertThatThrownBy(() -> jdbc.update("UPDATE audit_event SET username = 'x' WHERE action = ?", ANCIENT))
                    .hasMessageContaining("only its outcome may be changed");
            jdbc.update("UPDATE audit_event SET outcome = 'SUCCESS' WHERE action = ?", ANCIENT);
            assertThat(jdbc.queryForObject(
                            "SELECT (pos_txid, pos_seq) >= ALL (SELECT pos_txid, pos_seq FROM audit_event WHERE action = ?)"
                                    + " FROM audit_event WHERE action = ?",
                            Boolean.class,
                            OLD,
                            ANCIENT))
                    .as("a change moves it behind what was written before")
                    .isTrue();
        } finally {
            jdbc.execute("ALTER TABLE audit_event DROP COLUMN test_id, DROP COLUMN test_kind");
        }
    }

    @Test
    void aMonthThatCannotComeBackStopsNeitherTheOtherMonthsNorTheBatches() throws SQLException {
        String month = ancient();
        LocalDate later = LocalDate.now(ZoneOffset.UTC).minusDays(65);
        String due = "audit_event_p" + DateTimeFormatter.ofPattern("yyyyMM").format(later);
        TestPartitions.ensure(jdbc, "audit_event", later);
        TestPartitions.ensure(jdbc, "audit_event", LocalDate.now(ZoneOffset.UTC).minusDays(31));
        insert(OLD, null, "31 days");
        interruptTheDetachOf(month);
        jdbc.execute("ALTER TABLE audit_event ADD CONSTRAINT ck_test CHECK (action <> '" + ANCIENT + "')");
        LegalHold hold = holds.place("Case 7", holdOn(ANCIENT));
        try {
            purgeAll();

            assertThat(exists(due)).isFalse();
            assertThat(count(OLD)).isZero();
            assertThat(stateOf(month)).isEqualTo("pending");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + month, Long.class))
                    .isEqualTo(1);
        } finally {
            jdbc.execute("ALTER TABLE audit_event DROP CONSTRAINT ck_test");
        }
        maintainer.maintain();
        assertThat(stateOf(month)).as("it is not tried again at once").isEqualTo("pending");
        assertThat(commentOn(month)).contains("ck_test").doesNotContain(ANCIENT);
        jdbc.execute("COMMENT ON TABLE " + month + " IS NULL");
        maintainer.maintain();
        assertThat(count(ANCIENT)).isEqualTo(1);
        holds.release(hold.id(), "Case closed");
    }

    private String commentOn(String table) {
        return jdbc.queryForObject("SELECT obj_description(to_regclass(?), 'pg_class')", String.class, table);
    }

    @Test
    void aMonthThatLacksACheckOfTheTrailComesBackWithIt() throws SQLException {
        String month = ancient();
        interruptTheDetachOf(month);
        jdbc.execute("ALTER TABLE audit_event ADD CONSTRAINT ck_test CHECK (action <> 'NOBODY')");
        try {
            maintainer.maintain();

            assertThat(stateOf(month)).isEqualTo("attached");
            assertThat(count(ANCIENT)).isEqualTo(1);
            assertThat(jdbc.queryForList(
                            "SELECT conname FROM pg_constraint WHERE conrelid = to_regclass(?) AND contype = 'c'",
                            String.class,
                            month))
                    .containsExactlyInAnyOrder("ck_audit_event_outcome", "ck_test");
        } finally {
            jdbc.execute("ALTER TABLE audit_event DROP CONSTRAINT ck_test");
        }
    }

    @Test
    void whileAMonthIsPutBackLegalHoldsCanBePlaced() throws SQLException {
        String month = ancient();
        holds.place("Case 7", holdOn(ANCIENT));
        interruptTheDetachOf(month);

        // Somebody has the lock that placing a hold takes, and putting back does not wait for it.
        try (Connection other = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement lock = other.createStatement()) {
            other.setAutoCommit(false);
            lock.execute("SELECT pg_advisory_xact_lock(hashtext('audit.legal-holds'))");
            // The driver keeps the last query of a transaction open, and with it a snapshot, for which PostgreSQL
            // waits.
            lock.execute("SET LOCAL application_name = 'holds the lock'");

            store.purgeBatch(thirtyDaysAgo(), 0);

            assertThat(stateOf(month)).isEqualTo("attached");
            assertThatThrownBy(() -> holds.place("Case 8", holdOn(OLD)))
                    .as("the lock was the right one")
                    .isInstanceOf(ConflictException.class);
            other.rollback();
        }
    }

    @Test
    void twoInstancesThatPutAMonthBackAtOnceDoItOnce() throws SQLException {
        String month = ancient();
        interruptTheDetachOf(month);
        jdbc.execute("ALTER TABLE audit_event ADD CONSTRAINT ck_test CHECK (action <> 'NOBODY')");
        try {
            List<CompletableFuture<Boolean>> both = Stream.generate(
                            () -> CompletableFuture.supplyAsync(() -> drops.putBack(AuditStore.PARTITIONS, month)))
                    .limit(2)
                    .toList();

            assertThat(both)
                    .allSatisfy(one -> assertThat(one)
                            .succeedsWithin(Duration.ofSeconds(20))
                            .isEqualTo(true));
            assertThat(stateOf(month)).isEqualTo("attached");
            assertThat(count(ANCIENT)).isEqualTo(1);
            assertThat(commentOn(month)).isNull();
        } finally {
            jdbc.execute("ALTER TABLE audit_event DROP CONSTRAINT ck_test");
        }
    }

    @Test
    void theHourlyRunBringsAMonthBackAlsoWhenTheTrailIsKeptForever() throws SQLException {
        assertThat(registry.retention("audit")).isEmpty();
        String month = ancient();
        interruptTheDetachOf(month);

        maintainer.maintain();

        assertThat(stateOf(month)).isEqualTo("attached");
        assertThat(count(ANCIENT)).isEqualTo(1);
    }

    @Test
    void noStatementRemovesAMonthOfItsOwnWhileSomethingMayHoldItsRecords() {
        String month = ancient();
        Instant start = LocalDate.now(ZoneOffset.UTC)
                .minusDays(100)
                .withDayOfMonth(1)
                .atStartOfDay()
                .toInstant(ZoneOffset.UTC);
        jdbc.execute("ALTER TABLE audit_event DETACH PARTITION " + month);
        try {
            holds.place("Before it", new AuditHold(null, start.minusMillis(1), null, null, null, null, null));
            assertThat(detachedMonth().removal()).isNotNull();

            LegalHold hold = holds.place("Its first moment", new AuditHold(null, start, null, null, null, null, null));
            assertThat(detachedMonth().held().legal()).isEqualTo(1);
            assertThat(detachedMonth().removal()).isNull();

            holds.release(hold.id(), "Case closed");
            assertThat(detachedMonth().removal()).isNotNull();
            FakeHandle handle = holder(new TestHold());
            try {
                assertThat(detachedMonth().held().legal()).isZero();
                assertThat(detachedMonth().removal()).isNull();
            } finally {
                release(handle);
            }
        } finally {
            jdbc.execute("DROP TABLE " + month);
        }
    }

    private DetachedPartition detachedMonth() {
        List<DetachedPartition> detached = drops.detached(List.of("audit_event"));
        assertThat(detached).hasSize(1);
        return detached.getFirst();
    }

    @Test
    void aMonthThatIsATableOfItsOwnIsReportedAndLeftAlone() {
        String month = ancient();
        jdbc.execute("ALTER TABLE audit_event DETACH PARTITION " + month);
        try {
            assertThat(purgeAll()).isZero();

            assertThat(stateOf(month)).isEqualTo("alone");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + month, Long.class))
                    .isEqualTo(1);
            assertThat(lifecycle.stores())
                    .filteredOn(state -> state.store().id().equals("audit"))
                    .singleElement()
                    .satisfies(state -> assertThat(state.detached())
                            .singleElement()
                            .satisfies(table -> {
                                assertThat(table.name()).isEqualTo(month);
                                assertThat(table.bytes()).isPositive();
                                assertThat(table.removal()).isEqualTo("DROP TABLE " + SqlIdentifier.quote(month) + ";");
                            }));
        } finally {
            jdbc.execute("DROP TABLE " + month);
        }
    }

    private void comesBackWhileHeld(String month) {
        TestHold hold = new TestHold();
        hold.holds = List.of(new AuditHold(null, null, null, null, ANCIENT, null, null));
        FakeHandle handle = holder(hold);
        try {
            assertThat(purgeAll()).isZero();

            assertThat(stateOf(month)).isEqualTo("attached");
            assertThat(count(ANCIENT)).isEqualTo(1);

            hold.holds = List.of();
            assertThat(purgeAll()).isEqualTo(1);
            assertThat(exists(month)).isFalse();
        } finally {
            release(handle);
        }
    }

    @Test
    void anInterruptedDropDoesNotKeepOtherMonthsFromBeingPurged() throws SQLException {
        String month = ancient();
        // Making the ancient month dropped every other one that is due, this one too on some days of the month.
        TestPartitions.ensure(jdbc, "audit_event", LocalDate.now(ZoneOffset.UTC).minusDays(60));
        insert(OLD, null, "60 days");
        interruptTheDetachOf(month);

        whileTheTrailIsRead(this::purgeAll);

        assertThat(count(OLD)).isZero();
    }

    // ---- legal holds ---------------------------------------------------------------------------------

    private static AuditHold holdOn(String action) {
        return new AuditHold(null, null, null, null, action, null, null);
    }

    /** Leaves only the given expired records, so that one purge batch gets to them. */
    private void onlyExpired(String... actions) {
        jdbc.update("DELETE FROM audit_event WHERE ts < now() - interval '30 days' AND action <> ALL (?)", (Object)
                actions);
    }

    @Test
    void aLegalHoldKeepsItsRecordsUntilItIsReleased() {
        insert(ANCIENT, null, "60 days");
        LegalHold hold = holds.place("Case 7", holdOn(OLD));

        purgeAll();
        assertThat(count(OLD)).isEqualTo(5);
        assertThat(count(ANCIENT)).as("the hold does not cover it").isZero();

        holds.release(hold.id(), "Case closed");
        purgeAll();
        assertThat(count(OLD)).isZero();
    }

    @Test
    void aMonthWithAHeldRecordIsNotDroppedUntilTheHoldIsReleased() {
        String month = ancient();
        LegalHold hold = holds.place("Case 7", holdOn(ANCIENT));

        purgeAll();
        assertThat(stateOf(month)).isEqualTo("attached");
        assertThat(count(ANCIENT)).isEqualTo(1);

        holds.release(hold.id(), "Case closed");
        purgeAll();
        assertThat(exists(month)).isFalse();
    }

    @Test
    void aBatchChecksItsCandidatesAgainForAHoldPlacedSinceTheyWereChosen() {
        String kept = ANCIENT;
        insert(kept, null, "60 days");
        // A record that is held already keeps its month from being dropped whole, so the batch deletes row by row.
        holds.place("Case 6", holdOn(kept));
        onlyExpired(OLD, kept);

        Throwable failure = RowRace.against(
                tx, jdbc, () -> holds.place("Case 7", holdOn(OLD)), () -> store.purgeBatch(thirtyDaysAgo(), 100));

        assertThat(failure).isNull();
        assertThat(count(OLD)).isEqualTo(5);
    }

    @Test
    void aMonthThatWasFoundDueIsKeptForAHoldPlacedBeforeItIsDropped() {
        String month = ancient();

        Throwable failure = RowRace.against(
                tx, jdbc, () -> holds.place("Case 7", holdOn(ANCIENT)), () -> store.purgeBatch(thirtyDaysAgo(), 100));

        assertThat(failure).isNull();
        assertThat(stateOf(month)).isEqualTo("attached");
        assertThat(count(ANCIENT)).isEqualTo(1);
    }

    @Test
    void aMonthThatWasFoundDueIsKeptForAFeatureThatBeganToFollowTheTrailBeforeItIsDropped() {
        String month = ancient();
        try {
            Throwable failure = RowRace.against(
                    tx,
                    jdbc,
                    () -> followers.follow("auditstoretest", AuditPosition.START),
                    () -> store.purgeBatch(thirtyDaysAgo(), 100));

            assertThat(failure).isNull();
            assertThat(stateOf(month)).isEqualTo("attached");
            assertThat(count(ANCIENT)).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM audit_receiver_gap WHERE plugin_id = 'feature:auditstoretest'",
                            Long.class))
                    .isZero();
        } finally {
            followers.unfollow("auditstoretest");
        }
    }

    @Test
    void whileThePurgeHasTheLockNoHoldIsPlacedAndItSaysSo() {
        guard.purging(guard.plan(), plan -> {
            // Another thread, because the transaction that has the lock may take it again.
            CompletableFuture<Throwable> refusal = new CompletableFuture<>();
            Thread.ofVirtual()
                    .start(new DelegatingSecurityContextRunnable(
                            () -> refusal.complete(catchThrowable(() -> holds.place("Case 7", holdOn(OLD))))));
            assertThat(refusal)
                    .succeedsWithin(Duration.ofSeconds(20))
                    .isInstanceOfSatisfying(
                            ConflictException.class,
                            e -> assertThat(e.type()).isEqualTo(AuditFeedProblems.LEGAL_HOLD_BUSY));
            return null;
        });

        assertThat(holds.list(true, null, 50).data()).isEmpty();
        assertThat(holds.place("Case 7", holdOn(OLD)).active()).isTrue();
    }

    @Test
    void aMonthWhoseDropWasInterruptedComesBackWhenALegalHoldCoversARecordInIt() throws SQLException {
        String month = ancient();
        interruptTheDetachOf(month);
        LegalHold hold = holds.place("Case 7", holdOn(ANCIENT));

        assertThat(purgeAll()).isZero();
        assertThat(stateOf(month)).isEqualTo("attached");
        assertThat(count(ANCIENT)).isEqualTo(1);

        holds.release(hold.id(), "Case closed");
        assertThat(purgeAll()).isEqualTo(1);
        assertThat(exists(month)).isFalse();
    }

    @Test
    void legalHoldsAndThoseOfAPluginHoldSideBySide() {
        insert(ANCIENT, null, "60 days");
        TestHold ofPlugin = new TestHold();
        ofPlugin.holds = List.of(holdOn(ANCIENT));
        FakeHandle handle = holder(ofPlugin);
        try {
            LegalHold hold = holds.place("Case 7", holdOn(OLD));
            purgeAll();
            assertThat(count(OLD)).isEqualTo(5);
            assertThat(count(ANCIENT)).isEqualTo(1);

            holds.release(hold.id(), "Case closed");
            purgeAll();
            assertThat(count(OLD)).isZero();
            assertThat(count(ANCIENT)).as("the plugin still holds it").isEqualTo(1);
        } finally {
            release(handle);
        }
    }

    @Test
    void whenTheLegalHoldsCannotBeReadNothingIsDeleted() {
        jdbc.execute("ALTER TABLE audit_legal_hold RENAME TO audit_legal_hold_away");
        try {
            assertThatThrownBy(this::purgeAll)
                    .isInstanceOf(AuditPurgeRefused.class)
                    .hasMessageContaining("legal holds could not be read");
        } finally {
            jdbc.execute("ALTER TABLE audit_legal_hold_away RENAME TO audit_legal_hold");
        }
        assertThat(count(OLD)).isEqualTo(5);
    }

    /** An older release deletes a batch and moves the start of the trail in one transaction. */
    @Test
    void theDatabaseRollsBackABatchOfAnOlderReleaseWhileThereIsAHold() {
        Runnable olderBatch = () -> tx.executeWithoutResult(_ -> {
            jdbc.update("DELETE FROM audit_event WHERE action = ?", OLD);
            jdbc.update(OLDER_RELEASE_MOVES_THE_START);
        });
        LegalHold hold = holds.place("Case 7", holdOn(OLD));

        assertThatThrownBy(olderBatch::run)
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("legal holds, which this release does not know");
        assertThat(count(OLD)).isEqualTo(5);

        holds.release(hold.id(), "Case closed");
        olderBatch.run();
        assertThat(count(OLD)).isZero();
    }

    /** It moves the start of the trail in a transaction of its own first, and only then takes the month out. */
    @Test
    void theDatabaseStopsAnOlderReleaseBeforeItDropsAMonthWhileThereIsAHold() {
        String month = ancient();
        Runnable olderDrop = () -> {
            tx.executeWithoutResult(_ -> jdbc.update(OLDER_RELEASE_MOVES_THE_START));
            jdbc.execute("ALTER TABLE audit_event DETACH PARTITION " + month + " CONCURRENTLY");
            jdbc.execute("DROP TABLE " + month);
        };
        LegalHold hold = holds.place("Case 7", holdOn(ANCIENT));

        assertThatThrownBy(olderDrop::run)
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("legal holds, which this release does not know");
        assertThat(stateOf(month)).isEqualTo("attached");
        assertThat(count(ANCIENT)).isEqualTo(1);

        holds.release(hold.id(), "Case closed");
        olderDrop.run();
        assertThat(exists(month)).isFalse();
    }

    private static final String OLDER_RELEASE_MOVES_THE_START =
            "UPDATE audit_feed_state SET retained_from = greatest(coalesce(retained_from, now()), now())";

    @Test
    void theAuditStoreOffersNothingToAQuotaOrToTheLimitOfTheDatabase() {
        assertThat(registry.require("audit").canTrim()).isFalse();
        assertThat(store.reclaimOrder()).isZero();
        assertThat(store.trimOldest(1_000_000, 100)).isZero();
        assertThat(store.trimOldestBytes(1_000_000_000, 100)).isZero();
        assertThat(count(OLD)).isEqualTo(5);
    }

    @Test
    void thePreviewSaysHowManyRecordsHoldsKeepBack() {
        holds.place("Case 7", holdOn(OLD));
        holds.place("Case 8", holdOn(RECENT));

        assertThat(lifecycle.preview("audit", "30d").held())
                .as("the recent record is held too, but no purge would take it")
                .isEqualTo(new HeldRecords.Count(5, false));
        assertThat(lifecycle
                        .preview("access-change-log", registry.retentionValue("access-change-log"))
                        .held())
                .isNull();
    }

    @Test
    void aPreviewAsksEachPluginOnce() {
        AtomicInteger asked = new AtomicInteger();
        TestHold ofPlugin = new TestHold();
        ofPlugin.holds = List.of(holdOn(OLD));
        ofPlugin.beforeAnswer = asked::incrementAndGet;
        FakeHandle handle = holder(ofPlugin);
        try {
            assertThat(lifecycle.preview("audit", "30d").held()).isEqualTo(new HeldRecords.Count(5, false));
            assertThat(asked).hasValue(1);
        } finally {
            release(handle);
        }
    }

    private static long sum(HeldRecords.Release release, ToLongFunction<HeldRecords.Freed> part) {
        return release.months().stream().mapToLong(part).sum();
    }

    @Test
    void aReleaseSaysWhatTheNextPurgeWouldDeleteAndWhatOtherHoldsKeep() {
        insert(ANCIENT, null, "60 days");
        settings.put(RETENTION, "30d");
        AuditHold since = new AuditHold(Instant.now().minus(Duration.ofDays(90)), null, null, null, null, null, null);
        LegalHold all = holds.place("Case 7", since);
        onlyExpired(OLD, ANCIENT);
        holds.place("Case 8", holdOn(ANCIENT));

        AuditHoldRelease.Preview preview = release.preview(all.id());

        assertThat(preview.retention().retention()).isEqualTo("30d");
        assertThat(preview.retention().cutoff()).isBefore(Instant.now().minus(Duration.ofDays(29)));
        assertThat(sum(preview.release(), HeldRecords.Freed::due)).isEqualTo(5);
        assertThat(sum(preview.release(), HeldRecords.Freed::kept)).isEqualTo(1);
        assertThat(sum(preview.release(), HeldRecords.Freed::later)).isPositive();
        assertThat(preview.release().atLeast()).isFalse();

        holds.release(all.id(), "Case closed");
        purgeAll();
        assertThat(count(OLD)).isZero();
        assertThat(count(ANCIENT)).isEqualTo(1);
        assertThatThrownBy(() -> release.preview(all.id())).isInstanceOf(ConflictException.class);
    }

    @Test
    void aCountIsALowerBoundWhileAMonthIsOutOfEveryQuery() throws SQLException {
        String month = ancient();
        interruptTheDetachOf(month);
        settings.put(RETENTION, "30d");
        LegalHold hold = holds.place("Case 7", holdOn(ANCIENT));

        assertThat(holds.preview(holdOn(ANCIENT)).total()).isEqualTo(new HeldRecords.Count(0, true));
        assertThat(release.preview(hold.id()).release().atLeast()).isTrue();

        purgeAll();
        assertThat(stateOf(month)).isEqualTo("attached");
        assertThat(holds.preview(holdOn(ANCIENT)).total()).isEqualTo(new HeldRecords.Count(1, false));
        assertThat(release.preview(hold.id()).release().atLeast()).isFalse();
    }

    @Test
    void withoutARetentionAReleaseLetsNothingBeDeleted() {
        LegalHold hold = holds.place("Case 7", holdOn(OLD));

        AuditHoldRelease.Preview preview = release.preview(hold.id());

        assertThat(preview.retention().cutoff()).isNull();
        assertThat(sum(preview.release(), HeldRecords.Freed::due)).isZero();
        assertThat(sum(preview.release(), HeldRecords.Freed::later)).isEqualTo(5);
    }

    @Test
    void theSameHoldTwiceKeepsItsRecordsWhenOneIsReleased() {
        settings.put(RETENTION, "30d");
        LegalHold first = holds.place("Case 7", holdOn(OLD));
        holds.place("Case 8", holdOn(OLD));

        assertThat(sum(release.preview(first.id()).release(), HeldRecords.Freed::kept))
                .isEqualTo(5);
    }

    @Test
    void aReleaseSaysWhenRecordsAreKeptForAReceiverOrNothingCanBeDeleted() {
        settings.put(RETENTION, "30d");
        settings.put(AuditFeedSettings.MAX_UNACKNOWLEDGED_AGE, "90d");
        LegalHold hold = holds.place("Case 7", holdOn(OLD));
        TestReceiver receiver = new TestReceiver();
        receiver.failure = new IllegalStateException("not acknowledging");
        FakeHandle behind =
                new FakeHandle("audit-store-test-receiver", true, false, Map.of(AuditReceiver.class, receiver));
        receivers.attach(behind);
        try {
            assertThat(sum(release.preview(hold.id()).release(), HeldRecords.Freed::undelivered))
                    .isEqualTo(5);
        } finally {
            receivers.detach(behind);
        }

        AuditReceiverFixtures.installHolder(jdbc, "audit-store-test-hold");
        try {
            AuditHoldRelease.Preview refused = release.preview(hold.id());
            assertThat(refused.release()).isNull();
            assertThat(refused.purgeRefused()).contains("audit-store-test-hold");
        } finally {
            AuditReceiverFixtures.removeHolder(jdbc, "audit-store-test-hold");
        }
    }
}
