package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.rahdar.kernel.gate.EventCursor;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import io.github.sudoitir.rahdar.support.RestoredDatabase;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Held-operation events on a database that was dumped and restored into another server (ADR-0296). */
class HeldEventsAfterRestoreTest {

    private static final String PROVIDER = "provider";

    @Test
    void aStoredCursorStaysValidAfterARestore() {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrate(source);
        UUID held = hold(source);
        event(source, held, "read");
        EventCursor cursor = last(source);
        event(source, held, "waiting");

        DataSource restored = RestoredDatabase.restoreToNewServer(source);
        event(restored, held, "written");

        assertThat(after(restored, cursor)).containsExactly("waiting", "written");
    }

    @Test
    void theUpgradeMovesOnlyTheEventsARestoreHid() {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrateToPreviousRelease(source);
        UUID held = hold(source);
        event(source, held, "read");
        EventCursor cursor = last(source);
        event(source, held, "waiting");
        DataSource restored = RestoredDatabase.restoreToNewServer(source);
        event(restored, held, "hidden-1");
        event(restored, held, "hidden-2");

        RestoredDatabase.migrate(restored);

        assertThat(after(restored, cursor)).containsExactly("waiting", "hidden-1", "hidden-2");
        theGuardStillRefusesEveryChange(restored);
    }

    @Test
    void theUpgradeFindsARestoreWhoseServerHasCaughtUpSince() {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrateToPreviousRelease(source);
        UUID held = hold(source);
        event(source, held, "before");
        long before = last(source).txid();
        DataSource restored = RestoredDatabase.restoreToNewServer(source);
        JdbcTemplate jdbc = new JdbcTemplate(restored);
        // The guard sets every event's time to now, so the past is made with it off.
        jdbc.execute("ALTER TABLE held_operation_event DISABLE TRIGGER tg_held_operation_event_guard");
        jdbc.update("UPDATE held_operation_event SET at = at - interval '1 hour'");
        jdbc.execute("ALTER TABLE held_operation_event ENABLE TRIGGER tg_held_operation_event_guard");
        event(restored, held, "hidden");
        RestoredDatabase.advance(restored, before);
        event(restored, held, "read");
        EventCursor cursor = last(restored);

        RestoredDatabase.migrate(restored);

        assertThat(after(restored, cursor)).containsExactly("hidden");
        theGuardStillRefusesEveryChange(restored);
    }

    @Test
    void theAuditTrailShowsARestoreTheEventsNoLongerDo() {
        DataSource source = RestoredDatabase.source();
        RestoredDatabase.migrateToPreviousRelease(source);
        UUID held = hold(source);
        event(source, held, "read");
        EventCursor cursor = last(source);
        audited(source);
        DataSource restored = RestoredDatabase.restoreToNewServer(source);
        audited(restored);
        event(restored, held, "hidden");
        // Retention removes an operation with its events; the guard lets nothing else, so it is off here.
        JdbcTemplate jdbc = new JdbcTemplate(restored);
        jdbc.execute("ALTER TABLE held_operation_event DISABLE TRIGGER tg_held_operation_event_guard");
        jdbc.update("DELETE FROM held_operation_event WHERE detail = 'read'");
        jdbc.execute("ALTER TABLE held_operation_event ENABLE TRIGGER tg_held_operation_event_guard");

        RestoredDatabase.migrate(restored);

        assertThat(after(restored, cursor)).containsExactly("hidden");
        theGuardStillRefusesEveryChange(restored);
    }

    private static void audited(DataSource database) {
        new JdbcTemplate(database).update("INSERT INTO audit_event (action) VALUES ('audited')");
    }

    private static void theGuardStillRefusesEveryChange(DataSource database) {
        JdbcTemplate jdbc = new JdbcTemplate(database);
        for (String change : List.of("txid = txid", "txid = '1'", "detail = 'other'")) {
            assertThatThrownBy(() -> jdbc.update("UPDATE held_operation_event SET " + change))
                    .as(change)
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("never changed");
        }
    }

    private static UUID hold(DataSource database) {
        JdbcTemplate jdbc = new JdbcTemplate(database);
        UUID requester =
                jdbc.queryForObject("INSERT INTO app_user (username) VALUES ('requester') RETURNING id", UUID.class);
        return jdbc.queryForObject("""
                INSERT INTO held_operation (expires_at, request_audit_id, type_version, type, mode, auth_kind, provider_id,
                    requester_username, summary, traits, params, display, effect, policy, params_hash, sealed_payload,
                    requester_id)
                VALUES (now() + interval '1 day', 1, 1, 'test', 'ON_APPROVAL', 'SESSION', ?, 'requester', 'A test', '{}',
                    '{}', '[]', '{}', '{}', decode(repeat('00', 32), 'hex'), '\\x00', ?)
                RETURNING id""", UUID.class, PROVIDER, requester);
    }

    private static void event(DataSource database, UUID held, String detail) {
        new JdbcTemplate(database)
                .update(
                        "INSERT INTO held_operation_event (held_id, kind, detail) VALUES (?, 'REQUESTED', ?)",
                        held,
                        detail);
    }

    private static EventCursor last(DataSource database) {
        return new JdbcTemplate(database)
                .queryForObject(
                        "SELECT txid::text, seq FROM held_operation_event ORDER BY seq DESC LIMIT 1",
                        (rs, i) -> new EventCursor(Long.parseLong(rs.getString(1)), rs.getLong(2)));
    }

    private static List<String> after(DataSource database, EventCursor cursor) {
        return new HeldStore(new JdbcTemplate(database), mock(GatedOperationRegistry.class))
                .eventsAfter(PROVIDER, cursor, 100).stream()
                        .map(HeldEvent::detail)
                        .toList();
    }
}
