package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.sql.QueryHistory.Entry;
import io.github.sudoitir.rahdar.feature.sql.QueryHistory.Outcome;
import io.github.sudoitir.rahdar.kernel.core.Cursor;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.TestPartitions;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The search history against a real Postgres: own entries only, retention by partition, cascade on user delete. */
class QueryHistoryTest extends PostgresIntegrationTest {

    @Autowired
    QueryHistory history;

    @Autowired
    JdbcTemplate jdbc;

    private UUID alice;
    private UUID bob;

    @BeforeEach
    void users() {
        alice = user("history-alice-" + UUID.randomUUID());
        bob = user("history-bob-" + UUID.randomUUID());
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM app_user WHERE id IN (?, ?)", alice, bob);
    }

    private UUID user(String name) {
        return jdbc.queryForObject("INSERT INTO app_user (username) VALUES (?) RETURNING id", UUID.class, name);
    }

    private void write(UUID user, String text) {
        history.record(new Entry(user, text, 2, 7, Outcome.COMPLETE, 120L));
    }

    @Test
    void anOperatorSeesOnlyTheirOwnEntriesNewestFirst() {
        write(alice, "SELECT * FROM 'a.*'");
        write(bob, "SELECT * FROM 'b.*'");
        write(alice, "SELECT * FROM 'c.*'");

        CursorPage<QueryHistory.Item> page = history.list(alice, null, 50);

        assertThat(page.data())
                .extracting(QueryHistory.Item::query)
                .containsExactly("SELECT * FROM 'c.*'", "SELECT * FROM 'a.*'");
        assertThat(page.data().getFirst().outcome()).isEqualTo(Outcome.COMPLETE);
        assertThat(page.next()).isNull();
    }

    @Test
    void aFullPageHasACursorForTheNext() {
        write(alice, "one");
        write(alice, "two");

        CursorPage<QueryHistory.Item> first = history.list(alice, null, 1);

        assertThat(first.data()).hasSize(1);
        assertThat(first.next()).isNotNull();
        assertThat(history.list(alice, Cursor.decode(first.next()), 1).data())
                .extracting(QueryHistory.Item::query)
                .containsExactly("one");
    }

    @Test
    void deletingOneOrAllTouchesOnlyTheCallersEntries() {
        write(alice, "mine");
        write(bob, "theirs");
        UUID mine = history.list(alice, null, 50).data().getFirst().id();

        assertThat(history.delete(bob, mine)).isFalse();
        assertThat(history.delete(alice, mine)).isTrue();
        write(alice, "again");
        assertThat(history.deleteAll(alice)).isEqualTo(1);

        assertThat(history.list(alice, null, 50).data()).isEmpty();
        assertThat(history.list(bob, null, 50).data()).hasSize(1);
    }

    @Test
    void retentionDropsPartitionsOlderThanThirtyDaysAndKeepsRecentOnes() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        TestPartitions.ensure(jdbc, "sql_query_history", today.minusDays(40));
        TestPartitions.ensure(jdbc, "sql_query_history", today.minusDays(10));
        insertAt(alice, Instant.now().minusSeconds(40L * 86_400), "old");
        insertAt(alice, Instant.now().minusSeconds(10L * 86_400), "recent");

        history.expire();

        assertThat(history.list(alice, null, 50).data())
                .extracting(QueryHistory.Item::query)
                .contains("recent")
                .doesNotContain("old");
    }

    @Test
    void deletingAUserRemovesTheirHistory() {
        write(bob, "gone with the user");

        jdbc.update("DELETE FROM app_user WHERE id = ?", bob);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM sql_query_history WHERE user_id = ?", Long.class, bob))
                .isZero();
    }

    private void insertAt(UUID user, Instant at, String text) {
        jdbc.update(
                "INSERT INTO sql_query_history (ran_at, cluster_count, query, outcome, user_id) VALUES (?, 1, ?, 'COMPLETE', ?)",
                Timestamp.from(at),
                text,
                user);
    }
}
