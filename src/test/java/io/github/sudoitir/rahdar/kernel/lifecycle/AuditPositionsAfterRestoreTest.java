package io.github.sudoitir.rahdar.kernel.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditFeed;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditDeliveryHealth;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceivers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard;
import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHoldStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PartitionDrops;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.support.RestoredDatabase;
import io.github.sudoitir.rahdar.support.TestPartitions;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Audit delivery, retention and health on a database that was dumped and restored into another server (ADR-0296). */
class AuditPositionsAfterRestoreTest {

    private static final String RECEIVER = "receiver";

    /** How far above {@code commit_counter.reached} positions may be before it moves. */
    private static final long GIVEN_OUT = 1L << 31;

    @Test
    void aRestoredTrailGoesOnWhereItsReceiverStopped() {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrate(source);
        TestPartitions.ensureBack(new JdbcTemplate(source));
        AuditPosition delivered = record(source, "delivered", "3 hours");
        receiverAt(source, delivered);
        record(source, "waiting", "2 hours");

        DataSource restored = RestoredDatabase.restoreToNewServer(source);
        assertThat(RestoredDatabase.counter(restored)).isLessThan(delivered.txid());

        // Before anything is written there, what was waiting can be read.
        assertThat(actionsAfter(restored, delivered)).containsExactly("waiting");
        AuditPosition written = record(restored, "written", "0 minutes");
        assertThat(actionsAfter(restored, delivered)).containsExactly("waiting", "written");

        // The purge would take the delivered record only, and the receiver is behind until it has the rest.
        assertThat(purgeable(restored)).isEqualTo(1);
        assertThat(behind(restored)).isTrue();
        receiverAt(restored, written);
        assertThat(actionsAfter(restored, written)).isEmpty();
        assertThat(behind(restored)).isFalse();
        assertThat(purgeable(restored)).isEqualTo(3);

        // A backup of that server on yet another one, whose counter is the higher of the two.
        DataSource again = RestoredDatabase.restoreToOldServer(restored);
        record(again, "again", "0 minutes");
        assertThat(actionsAfter(again, delivered)).containsExactly("waiting", "written", "again");
    }

    /** The defect, as the previous release has it, and what the upgrade does about it. */
    @Test
    void theUpgradeSendsWhatARestoreUnderThePreviousReleaseHid() {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrateToPreviousRelease(source);
        AuditPosition delivered = record(source, "delivered", "3 hours");
        new JdbcTemplate(source)
                .update("INSERT INTO audit_event (ts, action) VALUES (now() - interval '3 hours', 'pending')");
        AuditPosition cursor = lastPosition(source);
        receiverAt(source, cursor);
        record(source, "waiting", "2 hours");

        DataSource restored = RestoredDatabase.restoreToNewServer(source);
        JdbcTemplate jdbc = new JdbcTemplate(restored);
        jdbc.update("UPDATE audit_event SET outcome = 'SUCCESS' WHERE action = 'pending'");
        AuditPosition hidden = record(restored, "hidden", "0 minutes");

        assertThat(hidden).isLessThan(cursor);
        assertThat(previousReleaseReads(restored, cursor)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM audit_event e, audit_receiver r WHERE (e.pos_txid, e.pos_seq) <= (r.pos_txid, r.pos_seq)",
                        Long.class))
                .as("records the previous purge takes for delivered")
                .isEqualTo(3);

        RestoredDatabase.migrate(restored);

        assertThat(actionsAfter(restored, cursor)).containsExactly("waiting", "pending", "hidden");
        assertThat(purgeable(restored)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT plugin_id FROM audit_receiver", String.class))
                .containsExactly(RECEIVER);
        // A replica of the previous release waits; it does not move its cursor past them.
        assertThat(previousReleaseReads(restored, cursor)).isEmpty();

        // The position of every other record stays where it is.
        jdbc.update("UPDATE audit_event SET pos_txid = '1', pos_seq = 1 WHERE action = 'delivered'");
        assertThat(jdbc.queryForObject(
                        "SELECT pos_txid::text::bigint FROM audit_event WHERE action = 'delivered'", Long.class))
                .isEqualTo(delivered.txid());
        AuditPosition last = lastPosition(restored);
        jdbc.update("UPDATE audit_event SET pos_seq = pos_seq");
        assertThat(lastPosition(restored)).isEqualTo(last);
    }

    @Test
    void theUpgradeFindsARestoreWhoseServerHasCaughtUpSince() {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrateToPreviousRelease(source);
        AuditPosition before = record(source, "before", "5 hours");
        DataSource restored = RestoredDatabase.restoreToNewServer(source);
        record(restored, "hidden-1", "4 hours");
        record(restored, "hidden-2", "3 hours");
        RestoredDatabase.advance(restored, before.txid());
        AuditPosition cursor = record(restored, "sent", "2 hours");
        receiverAt(restored, cursor);
        assertThat(cursor).isGreaterThan(before);

        RestoredDatabase.migrate(restored);

        assertThat(actionsAfter(restored, cursor)).containsExactly("hidden-1", "hidden-2");
        // The offset is still 0, so a replica of the previous release sends them too.
        assertThat(previousReleaseReads(restored, cursor)).containsExactly("hidden-1", "hidden-2");
    }

    /** The second server's records are above the third server's counter, and below the first server's. */
    @Test
    void theUpgradeSendsWhatTwoRestoresHid() {
        DataSource source = RestoredDatabase.sourceForTwoRestores();
        RestoredDatabase.migrateToPreviousRelease(source);
        AuditPosition cursor = record(source, "delivered", "5 hours");
        receiverAt(source, cursor);
        DataSource second = RestoredDatabase.restoreToNewServer(source);
        AuditPosition onSecond = record(second, "hidden-on-second", "4 hours");
        DataSource third = RestoredDatabase.restoreToThirdServer(second);
        record(third, "hidden-on-third", "3 hours");
        assertThat(onSecond).isLessThan(cursor);
        assertThat(RestoredDatabase.counter(third)).isLessThan(onSecond.txid());

        RestoredDatabase.migrate(third);

        assertThat(actionsAfter(third, cursor)).containsExactly("hidden-on-second", "hidden-on-third");
        assertThat(purgeable(third)).isEqualTo(1);
    }

    /** The receiver's cursor is all that is left from before the restore. */
    @Test
    void theUpgradeSendsWhatThePurgeLeft() {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrateToPreviousRelease(source);
        AuditPosition cursor = record(source, "delivered", "70 days");
        receiverAt(source, cursor);
        DataSource restored = RestoredDatabase.restoreToNewServer(source);
        record(restored, "purged", "40 days");
        record(restored, "kept", "1 day");
        new JdbcTemplate(restored).update("DELETE FROM audit_event WHERE action IN ('purged', 'delivered')");

        RestoredDatabase.migrate(restored);

        assertThat(actionsAfter(restored, cursor)).containsExactly("kept");
    }

    @Test
    void anUpgradeWithoutARestoreMovesNothing() throws Exception {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrateToPreviousRelease(source);
        try (Connection early = source.getConnection();
                Connection late = source.getConnection()) {
            early.setAutoCommit(false);
            insert(early, "early-1");
            insert(late, "late");
            insert(early, "early-2");
            early.commit();
        }
        List<Map<String, Object>> positions = positions(source);
        AuditPosition cursor = lastPosition(source);
        receiverAt(source, cursor);

        RestoredDatabase.migrate(source);

        assertThat(positions(source)).isEqualTo(positions);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commit_counter_break", Long.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT txid_offset FROM commit_counter", Long.class))
                .isZero();
        record(source, "after", "0 minutes");
        assertThat(previousReleaseReads(source, cursor)).containsExactly("after");
        assertThat(actionsAfter(source, cursor)).containsExactly("after");
    }

    @Test
    void theFirstWritersOnANewServerSkipNothing() throws Exception {
        DataSource database = RestoredDatabase.source();
        RestoredDatabase.migrate(database);
        JdbcTemplate jdbc = new JdbcTemplate(database);
        TestPartitions.ensureBack(jdbc);
        AuditPosition before = record(database, "before", "0 minutes");
        // Any other start time is another server, or this one after a restart.
        jdbc.update("UPDATE commit_counter SET server_started = 'epoch'");

        try (Connection first = database.getConnection();
                Connection second = database.getConnection();
                ExecutorService pool = Executors.newSingleThreadExecutor()) {
            first.setAutoCommit(false);
            insert(first, "first");
            Future<?> waiting = pool.submit(() -> {
                insert(second, "second");
                return null;
            });
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> jdbc.queryForObject(
                            "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock')",
                            Boolean.class));
            assertThat(actionsAfter(database, before)).isEmpty();

            first.commit();
            waiting.get(10, TimeUnit.SECONDS);
        }

        assertThat(actionsAfter(database, before)).containsExactly("first", "second");
    }

    /** The invariant of ADR-0296, for a server that counts from below, from above and from the edge of what was given out. */
    @Test
    void everyPositionAfterAStartIsAboveEveryPositionBeforeIt() {
        DataSource database = RestoredDatabase.source();
        RestoredDatabase.migrate(database);
        TestPartitions.ensureBack(new JdbcTemplate(database));
        long counter = RestoredDatabase.counter(database);
        for (long reached : List.of(0L, counter - 1, counter, counter + 1, GIVEN_OUT, 1_000_000_000_000L)) {
            for (long offset : List.of(0L, 2 * GIVEN_OUT, 1_000_000_000_000L)) {
                counter(database, "epoch", reached, offset);

                assertThat(record(database, "after", "0 minutes").txid())
                        .as("reached %d, offset %d", reached, offset)
                        .isGreaterThan(reached + GIVEN_OUT);
            }
        }
    }

    @Test
    void positionsGoOnWhereAsManyAsAreAllowedWereGivenOut() {
        DataSource database = RestoredDatabase.source();
        RestoredDatabase.migrate(database);
        TestPartitions.ensureBack(new JdbcTemplate(database));
        long reached = 1_000_000_000_000L;
        counter(database, null, reached, reached + GIVEN_OUT - RestoredDatabase.counter(database) - 20);

        AuditPosition last = AuditPosition.START;
        for (int i = 0; i < 40; i++) {
            AuditPosition next = record(database, "on-the-edge", "0 minutes");
            assertThat(next).isGreaterThan(last);
            last = next;
        }

        assertThat(last.txid()).isGreaterThan(reached + GIVEN_OUT);
        assertThat(new JdbcTemplate(database).queryForObject("SELECT reached FROM commit_counter", Long.class))
                .isGreaterThan(reached);
        new JdbcTemplate(database).update("UPDATE commit_counter SET server_started = 'epoch'");
        assertThat(record(database, "after", "0 minutes")).isGreaterThan(last);
    }

    /** As text, 10000000000 comes before 9999999999: a batch of the later records would leave the earlier ones behind. */
    @Test
    void aBatchHoldsTheEarliestRecordsWhenPositionsGainADigit() {
        DataSource database = RestoredDatabase.source();
        RestoredDatabase.migrate(database);
        TestPartitions.ensureBack(new JdbcTemplate(database));
        long digit = 10_000_000_000L;
        counter(database, null, digit, digit - RestoredDatabase.counter(database) - 20);
        AuditPosition first = record(database, "r1", "0 minutes");
        List<String> rest = new ArrayList<>();
        for (int i = 2; i <= 40; i++) {
            rest.add("r" + i);
            record(database, "r" + i, "0 minutes");
        }
        AuditPosition last = lastPosition(database);
        assertThat(first.txid()).isLessThan(digit);
        assertThat(last.txid()).isGreaterThan(digit);

        assertThat(new AuditFeed(new JdbcTemplate(database)).after(AuditPosition.START, 2))
                .extracting(AuditRecord::action)
                .containsExactly("r1", "r2");
        assertThat(actionsAfter(database, first)).isEqualTo(rest);

        // Retention waits for the receiver that is behind, not for the one whose position reads first.
        receiverAt(database, first);
        new JdbcTemplate(database)
                .update(
                        "INSERT INTO audit_receiver (plugin_id, pos_txid, pos_seq) VALUES ('ahead', ?::text::xid8, ?)",
                        Long.toString(last.txid()),
                        last.seq());
        assertThat(purgeable(database)).isEqualTo(1);
    }

    /** A null start time is this server's own. */
    private static void counter(DataSource database, String serverStarted, long reached, long offset) {
        new JdbcTemplate(database)
                .update(
                        "UPDATE commit_counter SET server_started = coalesce(?::timestamptz, pg_postmaster_start_time()), reached = ?, txid_offset = ?",
                        serverStarted,
                        reached,
                        offset);
    }

    private static AuditPosition record(DataSource database, String action, String age) {
        return new JdbcTemplate(database)
                .queryForObject(
                        "INSERT INTO audit_event (ts, action, outcome) VALUES (now() - ?::interval, ?, 'SUCCESS') RETURNING pos_txid::text, pos_seq",
                        (rs, i) -> new AuditPosition(Long.parseLong(rs.getString(1)), rs.getLong(2)),
                        age,
                        action);
    }

    private static void insert(Connection connection, String action) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO audit_event (action) VALUES ('" + action + "')");
        }
    }

    private static AuditPosition lastPosition(DataSource database) {
        return new JdbcTemplate(database)
                .queryForObject(
                        "SELECT pos_txid::text, pos_seq FROM audit_event e ORDER BY e.pos_txid DESC, e.pos_seq DESC LIMIT 1",
                        (rs, i) -> new AuditPosition(Long.parseLong(rs.getString(1)), rs.getLong(2)));
    }

    private static List<Map<String, Object>> positions(DataSource database) {
        return new JdbcTemplate(database)
                .queryForList("SELECT id, pos_txid::text AS txid, pos_seq FROM audit_event ORDER BY id");
    }

    private static void receiverAt(DataSource database, AuditPosition position) {
        new JdbcTemplate(database).update("""
                        INSERT INTO audit_receiver (plugin_id, acked_at, pos_txid, pos_seq)
                        SELECT ?, ts, pos_txid, pos_seq FROM audit_event WHERE pos_txid = ?::text::xid8 AND pos_seq = ?
                        ON CONFLICT (plugin_id) DO UPDATE SET pos_txid = excluded.pos_txid, pos_seq = excluded.pos_seq""", RECEIVER, Long.toString(position.txid()), position.seq());
    }

    private static List<String> actionsAfter(DataSource database, AuditPosition position) {
        return new AuditFeed(new JdbcTemplate(database))
                .after(position, AuditFeed.MAX_LIMIT).stream()
                        .map(AuditRecord::action)
                        .toList();
    }

    /** What the feed of the previous release returns, word for word but for the columns. */
    private static List<String> previousReleaseReads(DataSource database, AuditPosition position) {
        return new JdbcTemplate(database)
                .queryForList("""
                SELECT action FROM audit_event
                WHERE (pos_txid, pos_seq) > (?::text::xid8, ?)
                  AND pos_txid < pg_snapshot_xmin(pg_current_snapshot())
                ORDER BY pos_txid, pos_seq""", String.class, Long.toString(position.txid()), position.seq());
    }

    private static long purgeable(DataSource database) {
        JdbcTemplate jdbc = new JdbcTemplate(database);
        TransactionTemplate transactions = new TransactionTemplate(new JdbcTransactionManager(database));
        AuditRetentionGuard guard = new AuditRetentionGuard(
                jdbc,
                mock(AuditReceivers.class),
                null,
                settings(Duration.ofDays(30)),
                Clock.systemUTC(),
                new LegalHoldStore(jdbc),
                new HeldRecords(jdbc, transactions),
                transactions);
        AuditStore store = new AuditStore(jdbc, guard, mock(PartitionDrops.class));
        return store.preview(Instant.now().plusSeconds(60)).rows();
    }

    private static boolean behind(DataSource database) {
        return new AuditDeliveryHealth(new JdbcTemplate(database), settings(Duration.ofHours(1)), Clock.systemUTC())
                .receivers()
                .getFirst()
                .behind();
    }

    private static SettingsService settings(Duration every) {
        SettingsService settings = mock(SettingsService.class);
        when(settings.duration(anyString())).thenReturn(every);
        return settings;
    }
}
