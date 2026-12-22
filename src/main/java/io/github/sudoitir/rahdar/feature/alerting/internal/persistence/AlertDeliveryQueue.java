package io.github.sudoitir.rahdar.feature.alerting.internal.persistence;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The sending side of {@code alert_delivery}. A row is claimed by moving its {@code next_attempt_at} forward, so no
 * transaction and no lock is held while it is sent: until then no replica finds it due, and when the sender dies it
 * is due again. Every statement commits on its own and tells time by the database's clock.
 */
@Repository
@RequiredArgsConstructor
public class AlertDeliveryQueue {

    /**
     * A claimed delivery.
     *
     * @param lease the claim: what {@code next_attempt_at} was set to, so an outcome is recorded only while it holds
     * @param sendLimit how long sending may take, inside the lease
     */
    public record Claimed(
            long seq, UUID channelId, String payload, int attempts, Timestamp lease, Duration sendLimit) {}

    /** How long the lease outlives the time to send, so that a slow record still finds its claim. */
    private static final int MARGIN_SECONDS = 60;

    /** A message with many alerts may be one request for each: half a second for every alert's worth of payload. */
    private static final int PAYLOAD_BYTES_PER_SECOND = 500;

    /**
     * A delivery waits while an older one of the same rule and channel does, so a resolution never overtakes its alert, nor
     * the end of a request the notice that it was made. Only an alert has a rule and only a notice a subject, so one
     * expression says what it is about; {@code ix_alert_delivery_about} is on that same expression.
     */
    private static final String CLAIM =
            """
            UPDATE alert_delivery
               SET next_attempt_at = now() + make_interval(secs => ? + length(payload::text) / %d + %d)
             WHERE seq = (SELECT d.seq
                            FROM alert_delivery d
                           WHERE d.state = 'PENDING' AND d.next_attempt_at <= now() AND d.channel_id = ?
                             AND NOT EXISTS (SELECT 1 FROM alert_delivery older
                                              WHERE older.state = 'PENDING' AND older.channel_id = d.channel_id
                                                AND COALESCE(older.subject_id, older.rule_id)
                                                    = COALESCE(d.subject_id, d.rule_id)
                                                AND older.seq < d.seq)
                           ORDER BY d.seq LIMIT 1
                             FOR UPDATE SKIP LOCKED)
            RETURNING seq, channel_id, payload, attempts, next_attempt_at,
                      ? + length(payload::text) / %d AS send_seconds""".formatted(PAYLOAD_BYTES_PER_SECOND, MARGIN_SECONDS, PAYLOAD_BYTES_PER_SECOND);

    private final JdbcTemplate jdbc;

    /** The channels with something due. */
    public List<UUID> dueChannels() {
        return jdbc.queryForList(
                "SELECT DISTINCT channel_id FROM alert_delivery WHERE state = 'PENDING' AND next_attempt_at <= now()",
                UUID.class);
    }

    /** Claims the channel's oldest due delivery, with at least {@code sendLimit} to send it in. */
    public Optional<Claimed> claim(UUID channelId, Duration sendLimit) {
        int seconds = Math.toIntExact(sendLimit.toSeconds());
        return jdbc
                .query(
                        CLAIM,
                        (rs, i) -> new Claimed(
                                rs.getLong("seq"),
                                rs.getObject("channel_id", UUID.class),
                                rs.getString("payload"),
                                rs.getInt("attempts"),
                                rs.getTimestamp("next_attempt_at"),
                                Duration.ofSeconds(rs.getLong("send_seconds"))),
                        seconds,
                        channelId,
                        seconds)
                .stream()
                .findFirst();
    }

    /** It went out, so it is recorded even when the lease has passed: leaving it due would send it again. */
    public void sent(Claimed delivery) {
        jdbc.update(
                "UPDATE alert_delivery SET state = 'SENT', attempts = attempts + 1, delivered_at = now(), last_error = NULL"
                        + " WHERE seq = ? AND state = 'PENDING'",
                delivery.seq());
    }

    /** Due again after {@code delay}, or dead when this was the last of {@code maxAttempts}. */
    public void failed(Claimed delivery, String error, Duration delay, int maxAttempts) {
        jdbc.update(
                "UPDATE alert_delivery SET attempts = attempts + 1, last_error = ?,"
                        + " state = CASE WHEN attempts + 1 >= ? THEN 'DEAD' ELSE 'PENDING' END,"
                        + " next_attempt_at = now() + make_interval(secs => ?)"
                        + " WHERE seq = ? AND state = 'PENDING' AND next_attempt_at = ?",
                error,
                maxAttempts,
                delay.toMillis() / 1000.0,
                delivery.seq(),
                delivery.lease());
    }

    /** Never tried again: another attempt would end the same way. */
    public void dead(Claimed delivery, String error) {
        jdbc.update(
                "UPDATE alert_delivery SET state = 'DEAD', attempts = attempts + 1, last_error = ?"
                        + " WHERE seq = ? AND state = 'PENDING' AND next_attempt_at = ?",
                error,
                delivery.seq(),
                delivery.lease());
    }
}
