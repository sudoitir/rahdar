package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The chain of a plugin while it is copied, in a table that nothing else reads (ADR-0308). At the switch it changes names with
 * the one in use, so how many entries it has makes no difference there.
 */
@Component
@RequiredArgsConstructor
class IncomingChain {

    private static final String IN_USE = "audit_chain_entry";
    private static final String INCOMING = "audit_chain_incoming";
    private static final String BETWEEN = "audit_chain_between";

    private final JdbcTemplate jdbc;
    private final AuditFollowers followers;
    private final AuditHandOvers handOvers;

    void add(List<ChainEntry> entries) {
        jdbc.batchUpdate(
                "INSERT INTO audit_chain_incoming (seq, kind, pos_txid, pos_seq, event_id, ts, prev_hash, hash, body)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                entries.stream()
                        .map(e -> new Object[] {
                            e.seq(),
                            e.kind().name(),
                            e.position() == null ? null : e.position().txid(),
                            e.position() == null ? null : e.position().seq(),
                            e.eventId(),
                            Timestamp.from(e.ts()),
                            e.prevHash(),
                            e.hash(),
                            e.body()
                        })
                        .toList());
    }

    /** Whoever reads the table, such as a backup, is not waited for longer than other changes are. */
    void clear() {
        jdbc.execute("SET LOCAL lock_timeout = '5s'");
        jdbc.execute("TRUNCATE audit_chain_incoming");
    }

    /** When the oldest record of it was written. */
    Optional<Instant> beginning() {
        return jdbc
                .query(
                        "SELECT ts FROM audit_chain_incoming WHERE kind = 'EVENT' ORDER BY seq LIMIT 1",
                        (rs, _) -> rs.getTimestamp(1).toInstant())
                .stream()
                .findFirst();
    }

    /** When the newest record of it was written. */
    Optional<Instant> newest() {
        return jdbc
                .query(
                        "SELECT ts FROM audit_chain_incoming WHERE kind = 'EVENT' ORDER BY seq DESC LIMIT 1",
                        (rs, _) -> rs.getTimestamp(1).toInstant())
                .stream()
                .findFirst();
    }

    /**
     * Looks for the records of the product's own chain in the copy.
     *
     * @param through every own entry up to this one has its record here
     * @param missing the first own entry whose record would have no entry after the switch; null when there is none
     * @param all whether every entry that was looked at has its record here
     * @param more whether there are probably own entries that were not looked at
     */
    record Compared(long through, Long missing, boolean all, boolean more) {}

    /**
     * The own entries after {@code seq}. The record of one is not lost when the copy has it, there or, because it got its
     * outcome, later. Otherwise it has to be in the trail behind the end of the copy, from where the chain goes on.
     *
     * @param whole whether the copy has all of the plugin's chain. Before that, what is behind its end can still come
     */
    Compared compare(long seq, int limit, boolean whole) {
        List<Row> rows = jdbc.query(
                """
                SELECT own.seq, own.event_id, own.pos_txid, own.pos_seq,
                       own.kind <> 'EVENT' OR EXISTS (SELECT 1 FROM audit_chain_incoming i
                           WHERE i.kind = 'EVENT' AND i.pos_txid = own.pos_txid AND i.pos_seq = own.pos_seq)
                       OR EXISTS (SELECT 1 FROM audit_chain_incoming i
                           WHERE i.kind = 'EVENT' AND i.event_id = own.event_id
                             AND (i.pos_txid, i.pos_seq) > (own.pos_txid, own.pos_seq)) AS here
                FROM (SELECT seq, kind, event_id, pos_txid, pos_seq FROM audit_chain_entry WHERE seq > ? ORDER BY seq LIMIT ?) own
                ORDER BY own.seq""",
                (rs, _) -> new Row(
                        rs.getLong(1),
                        rs.getLong(2),
                        new AuditPosition(rs.getLong(3), rs.getLong(4)),
                        rs.getBoolean(5)),
                seq,
                limit);
        long through = seq;
        for (Row row : rows) {
            if (!row.here()) {
                break;
            }
            through = row.seq();
        }
        List<Row> elsewhere = rows.stream().filter(row -> !row.here()).toList();
        return new Compared(
                through,
                elsewhere.isEmpty() ? null : lost(elsewhere, whole),
                elsewhere.isEmpty(),
                rows.size() == limit);
    }

    private Long lost(List<Row> elsewhere, boolean whole) {
        AuditPosition end = end();
        Map<Long, AuditPosition> trail =
                followers.positions(elsewhere.stream().map(Row::eventId).toList());
        return elsewhere.stream()
                .filter(row -> whole || row.position().compareTo(end) <= 0)
                .filter(row ->
                        trail.getOrDefault(row.eventId(), AuditPosition.START).compareTo(end) <= 0)
                .map(Row::seq)
                .findFirst()
                .orElse(null);
    }

    /** The position of the newest record it has, or up to which the plugin said that none has an entry. */
    private AuditPosition end() {
        return jdbc
                .query(
                        "SELECT pos_txid, pos_seq FROM audit_chain_incoming WHERE kind = 'EVENT' ORDER BY seq DESC LIMIT 1",
                        (rs, _) -> new AuditPosition(rs.getLong(1), rs.getLong(2)))
                .stream()
                .findFirst()
                .orElseGet(() -> handOvers.all().stream()
                        .filter(h -> !h.done())
                        .map(HandOver::purged)
                        .findFirst()
                        .orElse(AuditPosition.START));
    }

    private record Row(long seq, long eventId, AuditPosition position, boolean here) {}

    /**
     * The copy becomes the chain in use, and what was in use is deleted. In the caller's transaction, under the lock of the
     * chain; whoever reads an entry meanwhile waits for some milliseconds.
     */
    void takePlace() {
        rename(IN_USE, BETWEEN);
        rename(INCOMING, IN_USE);
        rename(BETWEEN, INCOMING);
        clear();
    }

    /** With its constraints and indexes, so that the schema is afterwards what it was. */
    private void rename(String from, String to) {
        jdbc.execute("ALTER TABLE " + from + " RENAME TO " + to);
        for (String constraint : List.of("pk_%s", "ck_%s_kind", "ck_%s_event")) {
            jdbc.execute("ALTER TABLE " + to + " RENAME CONSTRAINT " + constraint.formatted(from) + " TO "
                    + constraint.formatted(to));
        }
        for (String index : List.of("uq_%s_position", "ix_%s_event")) {
            jdbc.execute("ALTER INDEX " + index.formatted(from) + " RENAME TO " + index.formatted(to));
        }
    }
}
