package io.github.sudoitir.rahdar.feature.auditexport;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.sudoitir.rahdar.kernel.audit.AuditFeed;
import io.github.sudoitir.rahdar.kernel.audit.AuditHandOver;
import io.github.sudoitir.rahdar.kernel.audit.AuditKeeper;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A plugin that keeps the audit trail, with a pool and a schema of its own, as the host gives one to every plugin. Any thread
 * may {@link #pull} and {@link #send}, as any replica may.
 */
final class KeeperFixture implements AuditKeeper, AutoCloseable {

    static final String TOKEN = "keeper-token-that-nobody-sees";
    static final String CA = AuditDestinationsIntegrationTest.CA;

    /** More at once would need as much disk again to sort out. */
    private static final long FILLED_AT_ONCE = 10_000;

    /** Long before anything a purge may name now. */
    static final Instant FILLED_AT = Instant.now().minus(Duration.ofDays(400)).truncatedTo(ChronoUnit.SECONDS);

    private final HikariDataSource pool;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AuditFeed feed;
    private final AuditHandOver handOver;

    final List<Hold> holds = new CopyOnWriteArrayList<>();
    final Map<UUID, List<Long>> sent = new ConcurrentHashMap<>();
    volatile Map<String, String> operationTypes = Map.of();
    volatile String destinationsPermission;
    volatile String holdsPermission;
    volatile RuntimeException failure;
    volatile Runnable beforeAdding = () -> {};
    volatile Runnable whenStopping = () -> {};
    volatile Map<String, String> credentials = Map.of("token", TOKEN);
    volatile List<String> alertChannels = List.of("on-call");
    volatile String sourceType = "custom:audit";
    volatile boolean omitsNulls;
    /** The records it gives no entry, as if somebody had taken them out before it read them. */
    final Set<Long> overlooks = ConcurrentHashMap.newKeySet();

    volatile String caPem = "# made by alice\n" + CA;
    private volatile Connection standing;

    KeeperFixture(HikariDataSource host, AuditFeed feed, AuditHandOver handOver, AuditPosition from) {
        this.feed = feed;
        this.handOver = handOver;
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(host.getJdbcUrl());
        config.setUsername(host.getUsername());
        config.setPassword(host.getPassword());
        config.setMaximumPoolSize(10);
        pool = new HikariDataSource(config);
        jdbc = new JdbcTemplate(pool);
        tx = new TransactionTemplate(new DataSourceTransactionManager(pool));
        jdbc.execute("DROP SCHEMA IF EXISTS keeper_fixture CASCADE");
        jdbc.execute("CREATE SCHEMA keeper_fixture");
        jdbc.execute("""
                CREATE TABLE keeper_fixture.entry (seq bigint PRIMARY KEY, kind text NOT NULL, txid bigint, pos bigint,
                    event_id bigint, ts timestamptz NOT NULL, prev_hash text NOT NULL, hash text NOT NULL,
                    body text NOT NULL)""");
        jdbc.execute("""
                CREATE TABLE keeper_fixture.head (first_seq bigint NOT NULL, boundary text NOT NULL, seq bigint NOT NULL,
                    hash text NOT NULL, purged_txid bigint NOT NULL, purged_pos bigint NOT NULL, txid bigint NOT NULL,
                    pos bigint NOT NULL)""");
        jdbc.execute("""
                CREATE TABLE keeper_fixture.destination (id uuid PRIMARY KEY, name text NOT NULL, url text NOT NULL,
                    enabled boolean NOT NULL, last_entry bigint NOT NULL)""");
        jdbc.update(
                "INSERT INTO keeper_fixture.head VALUES (1, ?, 0, ?, ?, ?, ?, ?)",
                ChainEntry.GENESIS,
                ChainEntry.GENESIS,
                from.txid(),
                from.seq(),
                from.txid(),
                from.seq());
    }

    // ---- what the plugin does by itself --------------------------------------------------------------

    private record Head(long seq, String hash, AuditPosition at) {}

    private Head head(boolean lock) {
        return jdbc.queryForObject(
                "SELECT seq, hash, txid, pos FROM keeper_fixture.head" + (lock ? " FOR UPDATE" : ""),
                (rs, _) -> new Head(rs.getLong(1), rs.getString(2), new AuditPosition(rs.getLong(3), rs.getLong(4))));
    }

    /** Adds what is new in the trail; whether it added anything. */
    boolean pull() {
        List<AuditRecord> records = feed.after(head(false).at(), 200);
        beforeAdding.run();
        return Boolean.TRUE.equals(tx.execute(_ -> {
            Head head = head(true);
            if (handOver.handedOver()) {
                return false;
            }
            List<AuditRecord> fresh = records.stream()
                    .filter(r -> r.position().compareTo(head.at()) > 0)
                    .toList();
            if (fresh.isEmpty()) {
                return false;
            }
            long seq = head.seq();
            String hash = head.hash();
            List<Object[]> rows = new ArrayList<>();
            for (AuditRecord r : fresh) {
                if (overlooks.contains(r.id())) {
                    continue;
                }
                String body = omitsNulls ? withoutNulls(Canonical.of(r)) : Canonical.of(r);
                String next = ChainEntry.hash(hash, body);
                rows.add(new Object[] {
                    ++seq,
                    "EVENT",
                    r.position().txid(),
                    r.position().seq(),
                    r.id(),
                    Timestamp.from(r.ts()),
                    hash,
                    next,
                    body
                });
                hash = next;
            }
            jdbc.batchUpdate("INSERT INTO keeper_fixture.entry VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", rows);
            AuditPosition to = fresh.getLast().position();
            jdbc.update(
                    "UPDATE keeper_fixture.head SET seq = ?, hash = ?, txid = ?, pos = ?",
                    seq,
                    hash,
                    to.txid(),
                    to.seq());
            return true;
        }));
    }

    private static String withoutNulls(String body) {
        return body.replaceAll("\"[A-Za-z]+\":null,?", "").replace(",}", "}");
    }

    /** Sends the next entry of a destination; whether there was one. */
    boolean send(UUID id) {
        return Boolean.TRUE.equals(tx.execute(_ -> {
            Head head = head(true);
            Long last = jdbc.queryForObject(
                    "SELECT last_entry FROM keeper_fixture.destination WHERE id = ?", Long.class, id);
            if (handOver.handedOver() || last >= head.seq()) {
                return false;
            }
            sent.computeIfAbsent(id, _ -> new CopyOnWriteArrayList<>()).add(last + 1);
            jdbc.update("UPDATE keeper_fixture.destination SET last_entry = last_entry + 1 WHERE id = ?", id);
            return true;
        }));
    }

    /** Begins its chain behind this place in the trail. */
    void beginAt(AuditPosition from) {
        jdbc.update(
                "UPDATE keeper_fixture.head SET purged_txid = ?, purged_pos = ?, txid = ?, pos = ?",
                from.txid(),
                from.seq(),
                from.txid(),
                from.seq());
    }

    /** Ends a connection to the database, whoever's it is. */
    void kill(int backend) {
        jdbc.queryForObject("SELECT pg_terminate_backend(?, 5000)", Boolean.class, backend);
    }

    /** The process that holds it still ends, and its locks with it. */
    void dieWhileStopped() {
        try {
            standing.abort(Runnable::run);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Adds an entry that follows from the one before it and says whatever a test wants it to. */
    void forge(AuditChainEntryKind kind, AuditPosition position, Long eventId, Instant ts, String body) {
        tx.executeWithoutResult(_ -> {
            Head head = head(true);
            String hash = ChainEntry.hash(head.hash(), body);
            jdbc.update(
                    "INSERT INTO keeper_fixture.entry VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    head.seq() + 1,
                    kind.name(),
                    position == null ? null : position.txid(),
                    position == null ? null : position.seq(),
                    eventId,
                    Timestamp.from(ts),
                    head.hash(),
                    hash,
                    body);
            jdbc.update("UPDATE keeper_fixture.head SET seq = seq + 1, hash = ?", hash);
        });
    }

    /** Removes the entries up to {@code seq}, as its retention does. */
    void purge(long seq) {
        tx.executeWithoutResult(_ -> {
            head(true);
            jdbc.update("""
                    UPDATE keeper_fixture.head SET first_seq = e.seq + 1, boundary = e.hash, purged_txid = e.txid,
                        purged_pos = e.pos FROM keeper_fixture.entry e WHERE e.seq = ?""", seq);
            jdbc.update("DELETE FROM keeper_fixture.entry WHERE seq <= ?", seq);
        });
    }

    UUID destination(String name, String url, boolean enabled, long lastEntry) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO keeper_fixture.destination VALUES (?, ?, ?, ?, ?)", id, name, url, enabled, lastEntry);
        return id;
    }

    void tamper(long seq) {
        jdbc.update("UPDATE keeper_fixture.entry SET body = replace(body, '{', '{ ') WHERE seq = ?", seq);
    }

    /** Fills the chain in the database, which writes the hashes too. */
    void fill(int entries) {
        jdbc.execute("ALTER TABLE keeper_fixture.entry SET (autovacuum_enabled = false)");
        for (long from = 0; from < entries; from += FILLED_AT_ONCE) {
            jdbc.update("""
                WITH RECURSIVE written AS (SELECT ?::timestamptz AS at), chain AS (
                    SELECT ?::bigint AS seq, repeat('0', 64) AS prev, coalesce(
                        (SELECT hash FROM keeper_fixture.entry WHERE seq = ?), repeat('0', 64)) AS hash, ''::text AS body
                    UNION ALL
                    SELECT c.seq + 1, c.hash,
                        encode(sha256(convert_to(c.hash || chr(10) || b.body, 'UTF8')), 'hex'), b.body
                    FROM chain c, written w, LATERAL (SELECT '{"action":"FILLED","id":' || -(c.seq + 1) || ',"padding":"'
                        || repeat('x', 500) || '","position":{"seq":' || (c.seq + 1) || ',"txid":1},"ts":"'
                        || to_char(w.at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"') || '"}' AS body) b
                    WHERE c.seq < ?)
                INSERT INTO keeper_fixture.entry
                SELECT seq, 'EVENT', 1, seq, -seq, (SELECT at FROM written), prev, hash, body FROM chain WHERE seq > ?""", Timestamp.from(FILLED_AT), from, from, Math.min(from + FILLED_AT_ONCE, entries), from);
        }
        jdbc.update("""
                UPDATE keeper_fixture.head SET seq = e.seq, hash = e.hash, purged_txid = 0, purged_pos = 0
                FROM keeper_fixture.entry e WHERE e.seq = ?""", entries);
        jdbc.execute("ANALYZE keeper_fixture.entry");
    }

    long headSeq() {
        return head(false).seq();
    }

    // ---- what it answers -----------------------------------------------------------------------------

    private void maybeFail() {
        if (failure != null) {
            throw failure;
        }
    }

    @Override
    public Keeping keeping() {
        maybeFail();
        return new Keeping(
                chain(jdbc),
                Duration.ofDays(1),
                destinationsPermission,
                holdsPermission,
                operationTypes,
                alertChannels,
                List.of("Its report of last month"));
    }

    private static Chain chain(JdbcTemplate from) {
        return from.queryForObject(
                "SELECT first_seq, boundary, seq, hash, purged_txid, purged_pos FROM keeper_fixture.head",
                (rs, _) -> new Chain(
                        rs.getLong(1),
                        rs.getString(2),
                        rs.getLong(3),
                        rs.getString(4),
                        new AuditPosition(rs.getLong(5), rs.getLong(6)),
                        4096L));
    }

    @Override
    public List<Entry> entries(long after, int limit) {
        maybeFail();
        return jdbc.query(
                "SELECT seq, kind, txid, pos, event_id, ts, prev_hash, hash, body FROM keeper_fixture.entry"
                        + " WHERE seq > ? ORDER BY seq LIMIT ?",
                (rs, _) -> new Entry(
                        rs.getLong(1),
                        EntryKind.valueOf(rs.getString(2)),
                        new AuditPosition(rs.getLong(3), rs.getLong(4)),
                        rs.getLong(5),
                        rs.getTimestamp(6).toInstant(),
                        rs.getString(7),
                        rs.getString(8),
                        rs.getString(9)),
                after,
                limit);
    }

    @Override
    public List<Hold> holds() {
        maybeFail();
        return List.copyOf(holds);
    }

    @Override
    public List<Destination> destinations() {
        maybeFail();
        return destinations(jdbc);
    }

    private List<Destination> destinations(JdbcTemplate from) {
        return from.query(
                "SELECT id, name, url, enabled, last_entry FROM keeper_fixture.destination ORDER BY name",
                (rs, _) -> new Destination(
                        rs.getObject(1, UUID.class),
                        rs.getString(2),
                        DestinationKind.SPLUNK_HEC,
                        rs.getBoolean(4),
                        Map.of("url", rs.getString(3), "sourceType", sourceType, "caPem", caPem),
                        rs.getLong(5),
                        AuditPosition.START,
                        Instant.EPOCH,
                        null));
    }

    @Override
    public Stopped stop(Duration atMost) {
        maybeFail();
        whenStopping.run();
        try {
            Connection connection = pool.getConnection();
            try {
                connection.setAutoCommit(false);
                JdbcTemplate stopped = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                stopped.execute("SET LOCAL transaction_timeout = " + atMost.toMillis());
                stopped.execute("SET LOCAL lock_timeout = '5s'");
                stopped.queryForList("SELECT 1 FROM keeper_fixture.head FOR UPDATE");
                standing = connection;
                return new Standing(connection, stopped);
            } catch (RuntimeException | SQLException e) {
                connection.rollback();
                connection.close();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("It could not be stopped", e);
        }
    }

    private final class Standing implements Stopped {

        private final Connection connection;
        private final JdbcTemplate stopped;
        private boolean closed;

        Standing(Connection connection, JdbcTemplate stopped) {
            this.connection = connection;
            this.stopped = stopped;
        }

        @Override
        public Chain chain() {
            return KeeperFixture.chain(stopped);
        }

        @Override
        public List<Hold> holds() {
            return List.copyOf(holds);
        }

        @Override
        public List<Destination> destinations() {
            return KeeperFixture.this.destinations(stopped);
        }

        @Override
        public Map<String, String> credentials(UUID destinationId) {
            return credentials;
        }

        @Override
        public synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            try (connection) {
                connection.rollback();
            } catch (SQLException e) {
                throw new IllegalStateException("It could not go on", e);
            }
        }
    }

    @Override
    public void close() {
        jdbc.execute("DROP SCHEMA IF EXISTS keeper_fixture CASCADE");
        pool.close();
    }
}
