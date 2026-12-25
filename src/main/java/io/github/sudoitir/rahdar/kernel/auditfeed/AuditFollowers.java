package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditGap;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureRegistry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The places in the audit trail up to which Rahdar's own features have carried it elsewhere (ADR-0306). A feature that
 * follows the trail has a row beside the plugins that receive it, so retention waits for it in the same way, in an older
 * release too, and leaves it a gap when it stops waiting.
 *
 * <p>Unlike a plugin, a feature reads the trail itself and moves its place in the transaction in which it stores what it
 * read. So nothing is taken twice or left out.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AuditFollowers {

    /** A plugin's id has no colon, so the two cannot be taken for each other. */
    static final String PREFIX = "feature:";

    private static final int SAME_MOMENT = 1000;

    /** How far the clock of Rahdar, which sets a cutoff, and that of the database, which dates its record, may differ. */
    private static final Duration CLOCKS = Duration.ofMinutes(10);

    /**
     * The first transaction id, with the offset of positions (ADR-0296), that no committed record has. Until something is
     * written on a server that was started again, that is the most the server before it can have given out.
     */
    private static final String GIVEN_OUT_BELOW = """
            (SELECT CASE WHEN server_started <> pg_postmaster_start_time() THEN reached + 2147483649
                    ELSE pg_snapshot_xmax(pg_current_snapshot())::text::bigint + txid_offset END
             FROM commit_counter)""";

    /**
     * How a follower stands.
     *
     * @param failures how often in a row it could not go on
     * @param waitingSince when the oldest record it has not taken was written; null when it has taken all
     */
    public record Standing(int failures, Instant waitingSince) {}

    /**
     * The delivery to a follower that sends what it reads elsewhere.
     *
     * @param lastError null once it goes on
     * @param deliveredAt null when nothing was delivered yet
     * @param nextAttemptAt when it is tried again, which counts only after a failure
     */
    public record Delivery(
            int failures, String lastError, Instant waitingSince, Instant deliveredAt, Instant nextAttemptAt) {}

    /** What a follower was not told yet. {@code through} is for {@link #told}: more can be lost in the meantime. */
    public record Untold(long through, AuditGap gap) {}

    private final JdbcTemplate jdbc;
    private final FeatureRegistry features;

    /**
     * Makes retention wait for {@code featureId} from {@code from} on.
     *
     * @return the time of the newest record retention removed before that, which the follower may never have seen; empty
     *     when it has removed none
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> follow(String featureId, AuditPosition from) {
        // A purge changes this row before it looks who follows. So either it has ended and its mark is read here, or it
        // finds the new follower and leaves it a gap.
        Optional<Instant> removed = jdbc
                .query(
                        "SELECT retained_from FROM audit_feed_state FOR SHARE",
                        (rs, _) -> Optional.ofNullable(rs.getTimestamp(1)).map(Timestamp::toInstant))
                .stream()
                .flatMap(Optional::stream)
                .findFirst();
        jdbc.update(
                "INSERT INTO audit_receiver (plugin_id, pos_txid, pos_seq) VALUES (?, ?::text::xid8, ?)",
                PREFIX + featureId,
                Long.toString(from.txid()),
                from.seq());
        return removed;
    }

    /**
     * The place in the trail before every record that was written at {@code oldest} or later, also before those that are not
     * committed yet. A record that is older can come after it, when it got its outcome later.
     */
    public AuditPosition before(Instant oldest) {
        return jdbc.queryForObject(
                """
                SELECT least(coalesce((SELECT e.pos_txid FROM audit_event e WHERE e.ts >= ?
                                       ORDER BY e.pos_txid LIMIT 1), commit_horizon()), commit_horizon())::text""", (rs, _) -> new AuditPosition(Long.parseLong(rs.getString(1)), 0), Timestamp.from(oldest));
    }

    /**
     * The id of one part of a feature that receives what the feature has taken of the trail, such as an audit destination.
     * It is followed, waited for and alerted on like a feature. What retention removes of the trail is no gap for it, because
     * the feature has it already; when the feature gives something up, it says so with {@link #lost}.
     */
    public static String part(String featureId, UUID part) {
        return featureId + ":" + part;
    }

    /** The parts of {@code featureId} that are followed for. */
    public Set<String> parts(String featureId) {
        return jdbc
                .queryForList(
                        "SELECT plugin_id FROM audit_receiver WHERE starts_with(plugin_id, ?)",
                        String.class,
                        PREFIX + featureId + ":")
                .stream()
                .map(id -> id.substring(PREFIX.length()))
                .collect(Collectors.toSet());
    }

    static boolean isPart(String receiverId) {
        return receiverId.startsWith(PREFIX) && receiverId.indexOf(':', PREFIX.length()) > 0;
    }

    /** What alerts and records call {@code featureId}. */
    public void name(String featureId, String title) {
        jdbc.update("UPDATE audit_receiver SET title = ? WHERE plugin_id = ?", title, PREFIX + featureId);
    }

    /** Retention no longer waits for {@code featureId}. What it was not told about yet is forgotten. */
    public void unfollow(String featureId) {
        jdbc.update("DELETE FROM audit_receiver WHERE plugin_id = ?", PREFIX + featureId);
    }

    /**
     * Where {@code featureId} is, which nobody changes and no purge passes until the transaction ends; empty when it does
     * not follow.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AuditPosition> lock(String featureId) {
        return jdbc
                .query(
                        "SELECT pos_txid::text, pos_seq FROM audit_receiver WHERE plugin_id = ? FOR NO KEY UPDATE",
                        (rs, _) -> new AuditPosition(Long.parseLong(rs.getString(1)), rs.getLong(2)),
                        PREFIX + featureId)
                .stream()
                .findFirst();
    }

    /** The records retention removed before {@code featureId} took them, once: whoever asks has to store the answer. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AuditGap> takeGap(String featureId) {
        Optional<AuditGap> gap = jdbc.query("""
                        WITH told AS (
                            UPDATE audit_receiver_gap SET delivered_at = now()
                            WHERE plugin_id = ? AND delivered_at IS NULL
                            RETURNING count, first_ts, last_ts)
                        SELECT sum(count)::bigint, min(first_ts), max(last_ts) FROM told""", (rs, _) -> gap(rs), PREFIX + featureId).stream()
                .flatMap(Optional::stream)
                .findFirst();
        if (gap.isPresent()) {
            jdbc.update(AuditDeliveryJob.REMOVE_SETTLED_GAPS);
        }
        return gap;
    }

    /** {@link #takeGap} for a follower that has to send the answer first, and says {@link #told} when it has arrived. */
    public Optional<Untold> untold(String featureId) {
        return jdbc
                .query(
                        """
                        SELECT sum(count)::bigint, min(first_ts), max(last_ts), max(id)
                        FROM audit_receiver_gap WHERE plugin_id = ? AND delivered_at IS NULL""",
                        (rs, _) -> {
                            long through = rs.getLong(4);
                            return gap(rs).map(gap -> new Untold(through, gap));
                        },
                        PREFIX + featureId)
                .stream()
                .flatMap(Optional::stream)
                .findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void told(String featureId, Untold untold) {
        jdbc.update(
                "UPDATE audit_receiver_gap SET delivered_at = now() WHERE plugin_id = ? AND delivered_at IS NULL AND id <= ?",
                PREFIX + featureId,
                untold.through());
        jdbc.update(AuditDeliveryJob.REMOVE_SETTLED_GAPS);
    }

    /** {@code featureId} will never get these records. It is alerted on until it was told, and an audit record says so. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lost(String featureId, AuditGap gap) {
        jdbc.update(
                "INSERT INTO audit_receiver_gap (count, first_ts, last_ts, plugin_id)"
                        + " SELECT ?, ?, ?, plugin_id FROM audit_receiver WHERE plugin_id = ?",
                gap.count(),
                Timestamp.from(gap.from()),
                Timestamp.from(gap.to()),
                PREFIX + featureId);
    }

    /**
     * {@code featureId}, which follows from where the plugin ended, is told what the plugin was not told yet, and retention no
     * longer waits for the plugin.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void succeed(String featureId, String pluginId) {
        jdbc.update(
                "UPDATE audit_receiver_gap SET plugin_id = ? WHERE plugin_id = ? AND delivered_at IS NULL",
                PREFIX + featureId,
                pluginId);
        jdbc.update("DELETE FROM audit_receiver WHERE plugin_id = ?", pluginId);
    }

    private static Optional<AuditGap> gap(ResultSet rs) throws SQLException {
        long count = rs.getLong(1);
        return rs.wasNull()
                ? Optional.empty()
                : Optional.of(new AuditGap(
                        count,
                        rs.getTimestamp(2).toInstant(),
                        rs.getTimestamp(3).toInstant()));
    }

    /** Moves {@code featureId} to {@code to}, in the transaction that stores everything up to there. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void advance(String featureId, AuditPosition to) {
        jdbc.update("""
                UPDATE audit_receiver
                SET pos_txid = ?::text::xid8, pos_seq = ?, acked_at = now(), next_attempt_at = now(),
                    failures = 0, last_error = NULL
                WHERE plugin_id = ?""", Long.toString(to.txid()), to.seq(), PREFIX + featureId);
    }

    /** Moves {@code featureId} back to {@code to}, so that it takes what follows again. Nothing was delivered by that. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void moveBack(String featureId, AuditPosition to) {
        jdbc.update("""
                UPDATE audit_receiver
                SET pos_txid = ?::text::xid8, pos_seq = ?, next_attempt_at = now(), failures = 0, last_error = NULL
                WHERE plugin_id = ?""", Long.toString(to.txid()), to.seq(), PREFIX + featureId);
    }

    /** {@code featureId} could not go on. It is due again after 2 seconds, doubling up to 5 minutes. */
    public void failed(String featureId, String error) {
        jdbc.update(AuditDeliveryJob.FAILED, error, PREFIX + featureId);
    }

    /** {@code featureId} is due now, whatever failed before. */
    public void retry(String featureId) {
        jdbc.update("UPDATE audit_receiver SET next_attempt_at = now() WHERE plugin_id = ?", PREFIX + featureId);
    }

    /**
     * {@code featureId} is due now, and what was said about its last failure is not true any more: it goes somewhere else. It
     * stays behind and is alerted on until something arrives.
     */
    public void retryElsewhere(String featureId) {
        jdbc.update(
                "UPDATE audit_receiver SET next_attempt_at = now(), last_error = NULL WHERE plugin_id = ?",
                PREFIX + featureId);
    }

    /** Where {@code featureId} is; empty when it does not follow. */
    public Optional<AuditPosition> position(String featureId) {
        return jdbc
                .query(
                        "SELECT pos_txid::text, pos_seq FROM audit_receiver WHERE plugin_id = ?",
                        (rs, _) -> new AuditPosition(Long.parseLong(rs.getString(1)), rs.getLong(2)),
                        PREFIX + featureId)
                .stream()
                .findFirst();
    }

    /** Lets no purge of the trail begin until the transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdPurges() {
        jdbc.query("SELECT 1 FROM audit_feed_state FOR SHARE", _ -> {});
    }

    /** Where in the trail these records are now, by id; the ones that are gone are left out. */
    public Map<Long, AuditPosition> positions(Collection<Long> eventIds) {
        Map<Long, AuditPosition> found = new HashMap<>();
        jdbc.query(
                "SELECT id, pos_txid::text, pos_seq FROM audit_event WHERE id = ANY (?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", eventIds.toArray())),
                rs -> {
                    AuditPosition at = new AuditPosition(Long.parseLong(rs.getString(2)), rs.getLong(3));
                    found.merge(rs.getLong(1), at, (a, b) -> a.compareTo(b) > 0 ? a : b);
                });
        return found;
    }

    /** The lowest id of a record behind {@code after} and up to {@code through}; empty when there is none. */
    public Optional<Long> lowestIdBetween(AuditPosition after, AuditPosition through) {
        // OFFSET 0 keeps PostgreSQL from walking the index on the ids until it meets one of these.
        return Optional.ofNullable(jdbc.queryForObject(
                """
                SELECT min(id) FROM (SELECT id FROM audit_event
                    WHERE (pos_txid, pos_seq) > (?::text::xid8, ?) AND (pos_txid, pos_seq) <= (?::text::xid8, ?) OFFSET 0) added""",
                Long.class,
                Long.toString(after.txid()),
                after.seq(),
                Long.toString(through.txid()),
                through.seq()));
    }

    /**
     * When the newest record up to and with this position was written; empty when there is none. Times and positions follow each
     * other but for what was written at the same moment, so the last {@value #SAME_MOMENT} are looked at.
     */
    public Optional<Instant> newestUpTo(AuditPosition position) {
        return Optional.ofNullable(jdbc.queryForObject(
                        """
                        SELECT max(ts) FROM (SELECT ts FROM audit_event WHERE (pos_txid, pos_seq) <= (?::text::xid8, ?)
                                             ORDER BY pos_txid DESC, pos_seq DESC LIMIT ?) last""", Timestamp.class, Long.toString(position.txid()), position.seq(), SAME_MOMENT))
                .map(Timestamp::toInstant);
    }

    /** When the record at this position was written; empty when there is none, or none any more. */
    public Optional<Instant> writtenAt(AuditPosition position) {
        return jdbc
                .query(
                        "SELECT ts FROM audit_event WHERE pos_txid = ?::text::xid8 AND pos_seq = ?",
                        (rs, _) -> rs.getTimestamp(1).toInstant(),
                        Long.toString(position.txid()),
                        position.seq())
                .stream()
                .findFirst();
    }

    /** How the delivery to {@code featureId} stands; empty when it does not follow. */
    public Optional<Delivery> delivery(String featureId) {
        return jdbc
                .query(
                        """
                        SELECT r.failures, r.last_error, r.acked_at, r.next_attempt_at,
                               (SELECT e.ts FROM audit_event e WHERE (e.pos_txid, e.pos_seq) > (r.pos_txid, r.pos_seq)
                                ORDER BY e.pos_txid, e.pos_seq LIMIT 1)
                        FROM audit_receiver r WHERE r.plugin_id = ?""",
                        (rs, _) -> new Delivery(
                                rs.getInt(1), rs.getString(2), instant(rs, 5), instant(rs, 3), instant(rs, 4)),
                        PREFIX + featureId)
                .stream()
                .findFirst();
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }

    /** Whether {@code featureId} may go on now: it is not waiting after a failure. */
    public boolean due(String featureId) {
        return !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM audit_receiver WHERE plugin_id = ? AND next_attempt_at > now())",
                Boolean.class,
                PREFIX + featureId));
    }

    /** How {@code featureId} stands; empty when it does not follow. */
    public Optional<Standing> standing(String featureId) {
        return jdbc
                .query(
                        """
                        SELECT r.failures,
                               (SELECT e.ts FROM audit_event e WHERE (e.pos_txid, e.pos_seq) > (r.pos_txid, r.pos_seq)
                                ORDER BY e.pos_txid, e.pos_seq LIMIT 1)
                        FROM audit_receiver r WHERE r.plugin_id = ?""",
                        (rs, _) -> new Standing(
                                rs.getInt(1),
                                rs.getTimestamp(2) == null
                                        ? null
                                        : rs.getTimestamp(2).toInstant()),
                        PREFIX + featureId)
                .stream()
                .findFirst();
    }

    /**
     * The time of the newest record retention has removed; empty when it has removed none. Unlike {@code
     * AuditFeed.retainedFrom} it never answers with the oldest record there is, which anybody who deletes records moves.
     */
    public Optional<Instant> removedThrough() {
        return Optional.ofNullable(
                        jdbc.queryForObject("SELECT max(retained_from) FROM audit_feed_state", Timestamp.class))
                .map(Timestamp::toInstant);
    }

    /**
     * Up to where positions in the trail have been given out.
     *
     * @param below no record that was committed before this was asked has a transaction id of this or above
     * @param at the time in the database then
     */
    public record GivenOut(long below, Instant at) {

        /** False for a position that only somebody who got past the trigger can have written. No follower ever comes to it. */
        public boolean includes(AuditPosition position) {
            return position.txid() < below;
        }
    }

    /** It has to be asked after the records were read. */
    public GivenOut givenOut() {
        return jdbc.queryForObject(
                "SELECT " + GIVEN_OUT_BELOW + ", now()",
                (rs, _) -> new GivenOut(rs.getLong(1), rs.getTimestamp(2).toInstant()));
    }

    /**
     * Whether a record that was {@code written} then can name this time, as something that was {@code least} ago. It cannot be
     * from after {@code now}. Clocks may differ by {@link #CLOCKS}.
     */
    public static boolean canName(Instant named, Duration least, Instant written, Instant now) {
        return !written.isAfter(now.plus(CLOCKS)) && !named.isAfter(written.minus(least.minus(CLOCKS)));
    }

    /**
     * The latest time that an audit record of this action and target behind {@code after} names in {@code param}; empty when
     * none does.
     *
     * <p>A record counts only when it can be what it says: at a position that was given out, not from the future, and with a
     * time that {@link #canName it can name}.
     */
    public Optional<Instant> latest(
            AuditPosition after, String action, String targetName, String param, Duration least) {
        return Optional.ofNullable(StatementTimeout.inLongTransaction(
                        jdbc,
                        () -> jdbc.queryForObject(
                                """
                                SELECT max(named) FROM (
                                    SELECT ts, CASE WHEN pg_input_is_valid(params ->> ?, 'timestamptz')
                                        THEN (params ->> ?)::timestamptz END AS named
                                    FROM audit_event
                                    WHERE (pos_txid, pos_seq) > (?::text::xid8, ?)
                                        AND action = ? AND target_name = ? AND ts <= now() + make_interval(secs => ?)
                                        AND pos_txid < (%s)::text::xid8) evidence
                                WHERE named <= ts - make_interval(secs => ?)""".formatted(GIVEN_OUT_BELOW),
                                Timestamp.class,
                                param,
                                param,
                                Long.toString(after.txid()),
                                after.seq(),
                                action,
                                targetName,
                                CLOCKS.toSeconds(),
                                least.minus(CLOCKS).toSeconds())))
                .map(Timestamp::toInstant);
    }

    /**
     * With its parts. A feature that is switched off in the configuration does not run here, so it cannot say itself that nobody has to
     * wait for it. When another replica still runs it, it begins to follow again.
     */
    @EventListener(ApplicationReadyEvent.class)
    void forgetDisabledFeatures() {
        List<String> disabled = features.all().stream()
                .map(FeatureDescriptor::id)
                .filter(id -> !features.isEnabled(id))
                .toList();
        for (String id : disabled) {
            if (jdbc.update(
                            "DELETE FROM audit_receiver WHERE plugin_id = ? OR starts_with(plugin_id, ?)",
                            PREFIX + id,
                            PREFIX + id + ":")
                    > 0) {
                log.info("audit-follower removed feature={}: it is switched off, so retention no longer waits", id);
            }
        }
    }
}
