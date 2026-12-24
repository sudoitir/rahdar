package io.github.sudoitir.rahdar.feature.auditexport;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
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

    void clear() {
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
     * @param through the last own entry whose record is here, or that is about none
     * @param missing the first own entry whose record is not here although later ones are; null when there is none
     */
    record Compared(long through, Long missing, boolean more) {}

    /** The own entries after {@code seq}. One behind the end of the copy is not missing: it can still come. */
    Compared compare(long seq, int limit) {
        List<Row> rows = jdbc.query(
                """
                WITH reached AS (
                    SELECT pos_txid, pos_seq FROM audit_chain_incoming WHERE kind = 'EVENT' ORDER BY seq DESC LIMIT 1)
                SELECT own.seq,
                       own.kind <> 'EVENT' OR EXISTS (SELECT 1 FROM audit_chain_incoming i
                           WHERE i.kind = 'EVENT' AND i.pos_txid = own.pos_txid AND i.pos_seq = own.pos_seq) AS here,
                       coalesce((own.pos_txid, own.pos_seq) <= (SELECT pos_txid, pos_seq FROM reached), false) AS passed
                FROM (SELECT seq, kind, pos_txid, pos_seq FROM audit_chain_entry WHERE seq > ? ORDER BY seq LIMIT ?) own
                ORDER BY own.seq""",
                (rs, _) -> new Row(rs.getLong(1), rs.getBoolean(2), rs.getBoolean(3)),
                seq,
                limit);
        long through = seq;
        for (Row row : rows) {
            if (!row.here()) {
                return new Compared(through, row.passed() ? row.seq() : null, false);
            }
            through = row.seq();
        }
        return new Compared(through, null, rows.size() == limit);
    }

    private record Row(long seq, boolean here, boolean passed) {}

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
