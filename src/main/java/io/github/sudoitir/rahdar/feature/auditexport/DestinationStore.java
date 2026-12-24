package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The table of destinations (ADR-0307). Leases are measured by the clock of the database, which all instances share. */
@Component
@RequiredArgsConstructor
class DestinationStore {

    /** Longer than one batch may take, so a lease that is renewed before each batch never ends during one. */
    static final Duration LEASE = Duration.ofSeconds(60);

    private static final String SELECT = """
            SELECT id, name, kind, enabled, settings::text, secret_names, sealed, cursor_seq, skip_seq, created_at, updated_at
            FROM audit_destination""";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcTemplate jdbc;
    private final SecretVault vault;

    List<AuditDestination> all() {
        return jdbc.query(SELECT + " ORDER BY lower(name), id", (rs, _) -> destination(rs));
    }

    List<UUID> ids() {
        return jdbc.queryForList("SELECT id FROM audit_destination", UUID.class);
    }

    Optional<AuditDestination> find(UUID id) {
        return jdbc.query(SELECT + " WHERE id = ?", (rs, _) -> destination(rs), id).stream()
                .findFirst();
    }

    /** The destination, which nobody changes until the transaction ends. */
    Optional<AuditDestination> lock(UUID id) {
        return jdbc.query(SELECT + " WHERE id = ? FOR UPDATE", (rs, _) -> destination(rs), id).stream()
                .findFirst();
    }

    /** All of them, none of which gets further until the transaction ends. */
    List<AuditDestination> lockCursors() {
        return jdbc.query(SELECT + " ORDER BY id FOR SHARE", (rs, _) -> destination(rs));
    }

    long count() {
        Long count = jdbc.queryForObject("SELECT count(*) FROM audit_destination", Long.class);
        return count == null ? 0 : count;
    }

    boolean isNameTaken(String name, UUID except) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM audit_destination WHERE name = ? AND id IS DISTINCT FROM ?::uuid)",
                Boolean.class,
                name,
                except == null ? null : except.toString()));
    }

    void insert(
            UUID id,
            String name,
            AuditDestinationKind kind,
            boolean enabled,
            AuditDestinationSettings settings,
            Map<String, String> secrets,
            long cursor) {
        jdbc.update("""
                INSERT INTO audit_destination (id, name, kind, enabled, settings, secret_names, sealed, cursor_seq)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?)""", ps -> {
            ps.setObject(1, id);
            ps.setString(2, name);
            ps.setString(3, kind.name());
            ps.setBoolean(4, enabled);
            ps.setString(5, JSON.writeValueAsString(settings));
            ps.setArray(6, ps.getConnection().createArrayOf("text", names(secrets)));
            ps.setBytes(7, sealed(id, secrets));
            ps.setLong(8, cursor);
        });
    }

    /** @param secrets all it has from now on; null when the stored ones stay */
    void update(UUID id, String name, boolean enabled, AuditDestinationSettings settings, Map<String, String> secrets) {
        jdbc.update(
                "UPDATE audit_destination SET name = ?, enabled = ?, settings = ?::jsonb, updated_at = clock_timestamp()"
                        + " WHERE id = ?",
                name,
                enabled,
                JSON.writeValueAsString(settings),
                id);
        if (secrets != null) {
            jdbc.update("UPDATE audit_destination SET secret_names = ?, sealed = ? WHERE id = ?", ps -> {
                ps.setArray(1, ps.getConnection().createArrayOf("text", names(secrets)));
                ps.setBytes(2, sealed(id, secrets));
                ps.setObject(3, id);
            });
        }
    }

    void delete(UUID id) {
        jdbc.update("DELETE FROM audit_destination WHERE id = ?", id);
    }

    void skip(UUID id, long entry) {
        jdbc.update("UPDATE audit_destination SET skip_seq = ? WHERE id = ?", entry, id);
    }

    // ---- secrets -------------------------------------------------------------------------------------

    /** The stored secrets by name, for whoever is about to use them. */
    Map<String, String> secrets(UUID id) {
        return opened(id, sealed(id));
    }

    private byte[] sealed(UUID id) {
        return jdbc
                .query(
                        "SELECT sealed FROM audit_destination WHERE id = ?",
                        (rs, _) -> Optional.ofNullable(rs.getBytes(1)),
                        id)
                .stream()
                .flatMap(Optional::stream)
                .findFirst()
                .orElse(null);
    }

    private Map<String, String> opened(UUID id, byte[] sealed) {
        return sealed == null ? Map.of() : JSON.readValue(vault.open(aad(id), sealed), new TypeReference<>() {});
    }

    /**
     * The stored secrets of exactly this state of a destination, so that a new secret is never sent to an address from before.
     *
     * @throws StalePreviewException when others are stored by now
     */
    Map<String, String> secrets(AuditDestination destination) {
        byte[] sealed = sealed(destination.id());
        if (!Objects.equals(fingerprint(sealed), destination.sealedAs())) {
            throw SeenState.stale();
        }
        return opened(destination.id(), sealed);
    }

    private static String fingerprint(byte[] sealed) {
        return sealed == null ? null : SecretVault.fingerprint(sealed);
    }

    private byte[] sealed(UUID id, Map<String, String> secrets) {
        return secrets.isEmpty() ? null : vault.seal(aad(id), JSON.writeValueAsString(new TreeMap<>(secrets)));
    }

    private static String aad(UUID id) {
        return id + "|audit-destination";
    }

    private static Object[] names(Map<String, String> secrets) {
        return secrets.keySet().stream().sorted().toArray();
    }

    // ---- sending -------------------------------------------------------------------------------------

    /** The destinations that are on, are behind and have nobody who sends to them. */
    List<UUID> waiting() {
        return jdbc.queryForList(
                "SELECT id FROM audit_destination WHERE enabled AND (lease_until IS NULL OR lease_until < now())"
                        + " AND cursor_seq < (SELECT head_seq FROM audit_chain)",
                UUID.class);
    }

    /** Whether {@code owner} may send to it now. Only one of several that ask at once may. */
    boolean claim(UUID id, String owner) {
        return jdbc.update(
                        "UPDATE audit_destination SET lease_owner = ?, lease_until = now() + make_interval(secs => ?)"
                                + " WHERE id = ? AND enabled AND (lease_until IS NULL OR lease_until < now())",
                        owner,
                        LEASE.toSeconds(),
                        id)
                > 0;
    }

    /** False when another one has taken over. */
    boolean renew(UUID id, String owner) {
        return jdbc.update(
                        "UPDATE audit_destination SET lease_until = now() + make_interval(secs => ?)"
                                + " WHERE id = ? AND lease_owner = ?",
                        LEASE.toSeconds(),
                        id,
                        owner)
                > 0;
    }

    void release(UUID id, String owner) {
        jdbc.update(
                "UPDATE audit_destination SET lease_owner = NULL, lease_until = NULL WHERE id = ? AND lease_owner = ?",
                id,
                owner);
    }

    /** Moves it on. False when {@code owner} does not send to it any more, and then nothing moves. */
    boolean advance(UUID id, String owner, long from, long to) {
        return jdbc.update(
                        "UPDATE audit_destination SET cursor_seq = ? WHERE id = ? AND lease_owner = ? AND cursor_seq = ?",
                        to,
                        id,
                        owner,
                        from)
                > 0;
    }

    /**
     * Moves it back, whoever sends to it. That one's batch then does not count, because it began elsewhere, so it is sent
     * again. An entry that was left out after {@code to} is tried again too: what was wrong may be put right.
     */
    void moveBack(UUID id, long to) {
        jdbc.update(
                "UPDATE audit_destination SET cursor_seq = ?,"
                        + " skip_seq = CASE WHEN skip_seq > ? THEN NULL ELSE skip_seq END WHERE id = ?",
                to,
                to,
                id);
    }

    /** Moves it past entries that are gone and were not for it. Nothing happens when it moved in the meantime. */
    void pass(UUID id, long from, long to) {
        jdbc.update("UPDATE audit_destination SET cursor_seq = ? WHERE id = ? AND cursor_seq = ?", to, id, from);
    }

    private static AuditDestination destination(ResultSet rs) throws SQLException {
        byte[] sealed = rs.getBytes("sealed");
        return new AuditDestination(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                AuditDestinationKind.valueOf(rs.getString("kind")),
                rs.getBoolean("enabled"),
                JSON.readValue(rs.getString("settings"), AuditDestinationSettings.class),
                List.of((String[]) rs.getArray("secret_names").getArray()),
                fingerprint(sealed),
                rs.getLong("cursor_seq"),
                rs.getObject("skip_seq", Long.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
