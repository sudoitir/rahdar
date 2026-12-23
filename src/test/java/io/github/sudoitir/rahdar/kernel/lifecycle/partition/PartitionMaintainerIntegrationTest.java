package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.rahdar.kernel.core.RahdarHealth;
import io.github.sudoitir.rahdar.kernel.core.SqlIdentifier;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TestPartitions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

/** The partition maintainer and the drops against a real Postgres (ADR-0193). */
@ExtendWith(OutputCaptureExtension.class)
class PartitionMaintainerIntegrationTest extends PostgresIntegrationTest {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    @Autowired
    PartitionMaintainer maintainer;

    @Autowired
    PartitionDrops drops;

    @Autowired
    PartitionsHealthIndicator health;

    @Autowired
    List<PartitionSpec> specs;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ObjectProvider<PartitionSpec> specProvider;

    private PartitionSpec spec(String table) {
        return specs.stream().filter(s -> s.table().equals(table)).findFirst().orElseThrow();
    }

    private List<String> partitions(String table) {
        return jdbc.queryForList("""
                SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
                 WHERE i.inhparent = to_regclass(?) ORDER BY c.relname
                """, String.class, table);
    }

    private static String day(String table, int offset) {
        return table + "_p" + DAY.format(LocalDate.now(ZoneOffset.UTC).plusDays(offset));
    }

    private void insertSample(Instant ts, UUID clusterId) {
        jdbc.update("""
                INSERT INTO metric_sample (ts, value, subject_kind, subject_path, metric, cluster_id)
                VALUES (?, 1.0, 'QUEUE', 'Q', 'openbroker.backlog', ?)
                """, Timestamp.from(ts), clusterId);
    }

    @Test
    void everyTableOwnerContributesASpec() {
        assertThat(specs)
                .extracting(PartitionSpec::table)
                .containsExactlyInAnyOrder(
                        "metric_sample",
                        "metric_chunk",
                        "metric_day",
                        "message_index",
                        "broker_event",
                        "rr_event",
                        "audit_event",
                        "sql_query_history");
    }

    @Test
    void startUpAndTheHourlyRunKeepThePeriodsAheadWithoutCreatingTwice() {
        maintainer.ensureAhead();
        List<String> before = partitions("metric_sample");

        maintainer.ensureAhead();

        assertThat(partitions("metric_sample")).isEqualTo(before);
        for (int i = 0; i <= 7; i++) {
            assertThat(before).contains(day("metric_sample", i));
        }
        assertThat(partitions("audit_event")).hasSizeGreaterThanOrEqualTo(4);
    }

    @Test
    void aPartitionCarriesTheSpecsStorageParametersAndTheParentCarriesNone() {
        maintainer.ensureAhead();

        String partition = day("metric_sample", 1);
        assertThat(jdbc.queryForObject(
                        "SELECT reloptions::text FROM pg_class WHERE oid = to_regclass(?)", String.class, partition))
                .contains("fillfactor=100")
                .contains("autovacuum_vacuum_insert_threshold=10000");
        assertThat(jdbc.queryForObject(
                        "SELECT reloptions::text FROM pg_class WHERE oid = to_regclass('metric_sample')", String.class))
                .isNull();
    }

    @Test
    void aWriteWithoutAPartitionFailsAndIsRetriedOnceAfterTheyAreCreated() {
        maintainer.ensureAhead();
        UUID cluster = UUID.randomUUID();
        Instant tomorrow = Instant.now().plus(Duration.ofDays(1));
        jdbc.execute("ALTER TABLE metric_sample DETACH PARTITION " + day("metric_sample", 1));
        jdbc.execute("DROP TABLE " + day("metric_sample", 1));
        try {
            assertThatThrownBy(() -> insertSample(tomorrow, cluster))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("no partition of relation");

            maintainer.retryingNoPartition(() -> {
                insertSample(tomorrow, cluster);
                return null;
            });

            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM metric_sample WHERE cluster_id = ?", Long.class, cluster))
                    .isEqualTo(1);
        } finally {
            maintainer.ensureAhead();
            jdbc.update("DELETE FROM metric_sample WHERE cluster_id = ?", cluster);
        }
    }

    @Test
    void anotherCheckViolationIsNotRetried() {
        int[] attempts = {0};

        assertThatThrownBy(() -> maintainer.retryingNoPartition(() -> {
                    attempts[0]++;
                    jdbc.update("INSERT INTO broker_node (name, ha_designation, cluster_id)"
                            + " VALUES ('n', 'NOPE', gen_random_uuid())");
                    return null;
                }))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(attempts[0]).isEqualTo(1);
    }

    @Test
    void theHealthCheckIsDownWhileTheCurrentPeriodHasNoPartitionAndNamesTheTable() {
        maintainer.ensureAhead();
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
        String today = day("rr_event", 0);
        jdbc.execute("ALTER TABLE rr_event DETACH PARTITION " + today);
        jdbc.execute("DROP TABLE " + today);
        try {
            Health down = health.health();

            assertThat(down.getStatus()).isEqualTo(Status.DOWN);
            assertThat(down.getDetails()).containsEntry("missing", List.of("rr_event"));
        } finally {
            maintainer.ensureAhead();
        }
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void aClosedPartitionIsFrozenOnceAndTheParentsAreAnalyzed() {
        TestPartitions.ensure(
                jdbc, "broker_event", LocalDate.now(ZoneOffset.UTC).minusDays(5));
        String closed = day("broker_event", -5);
        String open = day("broker_event", 0);

        maintainer.maintain();

        assertThat(comment(closed)).isEqualTo("frozen");
        assertThat(comment(open)).isNull();
        maintainer.maintain();
        assertThat(comment(closed)).as("a frozen partition stays marked").isEqualTo("frozen");
        assertThat(jdbc.queryForObject(
                        "SELECT last_analyze FROM pg_stat_all_tables WHERE relid = to_regclass('broker_event')",
                        Timestamp.class))
                .isNotNull();
    }

    @Test
    void dropOldestDetachesAndDropsOnlyPartitionsWhollyBeforeTheCutoff() {
        PartitionSpec spec = spec("rr_event");
        TestPartitions.ensure(jdbc, "rr_event", LocalDate.now(ZoneOffset.UTC).minusDays(9));
        TestPartitions.ensure(jdbc, "rr_event", LocalDate.now(ZoneOffset.UTC).minusDays(8));
        Instant cutoff = Instant.now().minus(Duration.ofDays(7));

        assertThat(drops.expired(spec, cutoff)).contains(day("rr_event", -9), day("rr_event", -8));
        assertThat(drops.preview(spec, cutoff).bytes()).isPositive();
        long dropped = 0;
        long batch;
        do {
            batch = drops.dropOldest(spec, cutoff);
            dropped += batch;
        } while (batch > 0);

        assertThat(dropped).isGreaterThanOrEqualTo(2);
        assertThat(drops.expired(spec, cutoff)).isEmpty();
        assertThat(partitions("rr_event")).contains(day("rr_event", 0)).doesNotContain(day("rr_event", -9));
    }

    /** What an earlier release leaves when something reads {@code rr_event} while it drops a day. */
    private void interruptTheDetachOf(String partition) throws SQLException {
        try (Connection reader = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Connection own = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement read = reader.createStatement();
                Statement detach = own.createStatement()) {
            reader.setAutoCommit(false);
            read.execute("SELECT count(*) FROM rr_event");
            detach.execute("SET lock_timeout = '200ms'");
            assertThatThrownBy(() ->
                            detach.execute("ALTER TABLE rr_event DETACH PARTITION " + partition + " CONCURRENTLY"))
                    .hasMessageContaining("lock timeout");
            reader.rollback();
        }
        assertThat(drops.interrupted(spec("rr_event"))).containsExactly(partition);
    }

    @Test
    void anInterruptedDropOfADayThatIsNotDueAnyMoreIsUndone() throws SQLException {
        PartitionSpec spec = spec("rr_event");
        String kept = day("rr_event", -3);
        TestPartitions.ensure(jdbc, "rr_event", LocalDate.now(ZoneOffset.UTC).minusDays(3));

        interruptTheDetachOf(kept);
        drops.dropOldest(spec, Instant.now().minus(Duration.ofDays(7)));
        assertThat(drops.interrupted(spec)).isEmpty();
        assertThat(partitions("rr_event")).contains(kept);

        interruptTheDetachOf(kept);
        drops.trimOldest(spec, Duration.ofDays(7));
        assertThat(drops.interrupted(spec)).isEmpty();
        assertThat(partitions("rr_event")).contains(kept);
    }

    @Test
    void aFailedPutBackIsInTheHealthCheckAndIsTriedAgainAfterAWhile() throws SQLException {
        maintainer.ensureAhead();
        String day = day("rr_event", -3);
        TestPartitions.ensure(jdbc, "rr_event", LocalDate.now(ZoneOffset.UTC).minusDays(3));
        interruptTheDetachOf(day);
        PartitionCatalog.comment(
                jdbc, day, new PutBackFailure(2, Instant.now().minus(Duration.ofHours(3)), "it's full").comment());

        maintainer.maintain();

        assertThat(drops.interrupted(spec("rr_event"))).containsExactly(day);
        assertThat(health.health().getStatus()).isEqualTo(RahdarHealth.DEGRADED);
        assertThat(health.health().getDetails()).containsEntry("notPutBack", Map.of(day, "it's full"));

        PartitionCatalog.comment(
                jdbc, day, new PutBackFailure(2, Instant.now().minus(Duration.ofHours(5)), "it's full").comment());
        maintainer.maintain();

        assertThat(drops.interrupted(spec("rr_event"))).isEmpty();
        assertThat(partitions("rr_event")).contains(day);
        assertThat(comment(day)).isEqualTo("frozen");
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void whileAnotherInstancePutsAPartitionBackNothingFailsAndThePartitionsAheadAreMade() throws SQLException {
        maintainer.ensureAhead();
        String day = day("rr_event", -3);
        String tomorrow = day("rr_event", 1);
        TestPartitions.ensure(jdbc, "rr_event", LocalDate.now(ZoneOffset.UTC).minusDays(3));
        interruptTheDetachOf(day);
        String comment = comment(day);
        jdbc.execute("DROP TABLE " + tomorrow);
        // Now the day has to be copied, which is what takes the other instance so long.
        jdbc.execute("ALTER TABLE rr_event ADD CONSTRAINT ck_test CHECK (ts IS NOT NULL)");
        try (Connection other = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement lock = other.createStatement()) {
            other.setAutoCommit(false);
            lock.execute("LOCK TABLE " + day + " IN SHARE ROW EXCLUSIVE MODE");

            assertThatCode(maintainer::maintain).doesNotThrowAnyException();

            assertThat(comment(day)).isEqualTo(comment);
            assertThat(health.health().getStatus()).isEqualTo(Status.UP);
            assertThat(partitions("rr_event")).contains(tomorrow);
            other.rollback();
        } finally {
            maintainer.maintain();
            jdbc.execute("ALTER TABLE rr_event DROP CONSTRAINT ck_test");
        }
        assertThat(drops.interrupted(spec("rr_event"))).isEmpty();
    }

    @Test
    void thePartitionsAheadAreMadeAlsoWhenPuttingBackBreaks() {
        maintainer.ensureAhead();
        String tomorrow = day("rr_event", 1);
        jdbc.execute("DROP TABLE " + tomorrow);
        PartitionDrops broken = mock(PartitionDrops.class);
        doThrow(new TransactionSystemException("connection lost")).when(broken).undoInterrupted(any());
        try {
            new PartitionMaintainer(jdbc, transactions, specProvider, broken, Clock.systemUTC()).maintain();

            assertThat(partitions("rr_event")).contains(tomorrow);
        } finally {
            maintainer.ensureAhead();
        }
    }

    @Test
    void theWaitAfterAFailedPutBackDoublesUpToADay() {
        Instant at = Instant.parse("2026-12-23T00:00:00Z");
        PutBackFailure failure = null;
        List<Long> hours = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            failure = PutBackFailure.after(failure, at, new SQLException("ERROR: no space left\n  Detail: a value"));
            assertThat(PutBackFailure.of(failure.comment())).isEqualTo(failure);
            hours.add(Duration.between(at, failure.again()).toHours());
        }
        assertThat(hours).containsExactly(2L, 4L, 8L, 16L, 24L, 24L, 24L);
        assertThat(failure.reason()).isEqualTo("ERROR: no space left");
        assertThat(PutBackFailure.of("frozen")).isNull();
        assertThat(PutBackFailure.of("not put back|x|y|z")).isNull();
    }

    /** Packing and folding of samples would stop for good if its past day could not be a partition again. */
    @Test
    void aPastDayThatPackingNeedsIsAttachedAgain() {
        LocalDate then = LocalDate.now(ZoneOffset.UTC).minusDays(100);
        Instant at = then.atStartOfDay().toInstant(ZoneOffset.UTC);
        for (String table : List.of("metric_chunk", "metric_day")) {
            Grain grain = spec(table).grain();
            String past = grain.name(table, grain.startOf(then));
            maintainer.ensureFor(table, at);
            jdbc.execute("ALTER TABLE " + table + " DETACH PARTITION " + past);
            assertThat(partitions(table)).doesNotContain(past);

            maintainer.ensureFor(table, at);

            assertThat(partitions(table)).contains(past);
            jdbc.execute("DROP TABLE " + past);
        }
    }

    @Test
    void anInterruptedDropIsFinishedAndATableOfItsOwnIsLeftAlone() throws SQLException {
        PartitionSpec spec = spec("rr_event");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        String detached = day("rr_event", -9);
        String pending = day("rr_event", -8);
        TestPartitions.ensure(jdbc, "rr_event", today.minusDays(9));
        TestPartitions.ensure(jdbc, "rr_event", today.minusDays(8));
        jdbc.execute("ALTER TABLE rr_event DETACH PARTITION " + detached);
        interruptTheDetachOf(pending);
        try {
            drops.dropOldest(spec, Instant.now().minus(Duration.ofDays(7)));
            drops.trimOldest(spec, Duration.ofDays(7));

            assertThat(drops.interrupted(spec)).isEmpty();
            assertThat(jdbc.queryForObject("SELECT to_regclass(?) IS NULL", Boolean.class, pending))
                    .isTrue();
            assertThat(drops.detached(List.of("rr_event")))
                    .extracting(DetachedPartition::name)
                    .containsExactly(detached);
        } finally {
            jdbc.execute("DROP TABLE " + detached);
        }
    }

    @Test
    void aTableOfItsOwnIsReportedOncePerStartAndNotAttachedAgain(CapturedOutput output) {
        String archive = day("rr_event", -9);
        TestPartitions.ensure(jdbc, "rr_event", LocalDate.now(ZoneOffset.UTC).minusDays(9));
        jdbc.execute("ALTER TABLE rr_event DETACH PARTITION " + archive);
        try {
            maintainer.start();
            maintainer.maintain();

            assertThat(output.getAll().split("The table " + archive, -1)).hasSize(2);
            assertThat(output).contains("DROP TABLE " + SqlIdentifier.quote(archive) + ";");
            assertThat(partitions("rr_event")).doesNotContain(archive);
        } finally {
            jdbc.execute("DROP TABLE " + archive);
        }
    }

    @Test
    void aDropGivesUpSoonWhileTheTableIsReadAndChangesNothing() throws SQLException {
        PartitionSpec spec = spec("rr_event");
        String partition = day("rr_event", -9);
        TestPartitions.ensure(jdbc, "rr_event", LocalDate.now(ZoneOffset.UTC).minusDays(9));
        try (Connection reader = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement read = reader.createStatement()) {
            reader.setAutoCommit(false);
            read.execute("SELECT count(*) FROM rr_event");

            assertThatThrownBy(() -> drops.drop(spec, partition)).isInstanceOf(PartitionInUseException.class);

            reader.rollback();
        }
        assertThat(partitions("rr_event")).contains(partition);
        assertThat(drops.interrupted(spec)).isEmpty();
        drops.drop(spec, partition);
        assertThat(partitions("rr_event")).doesNotContain(partition);
    }

    private String comment(String partition) {
        return jdbc.queryForObject("SELECT obj_description(to_regclass(?), 'pg_class')", String.class, partition);
    }
}
