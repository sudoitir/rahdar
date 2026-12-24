package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry.Expiry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which subscriptions of a log lose messages before they read them. Every one is asked about in turn, those that lose some
 * or are behind more often. One that is not behind is asked too: when all it had not read is deleted, its lag is zero.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class UnreadLosses {

    static final Duration EVERY = Duration.ofHours(1);

    /** How soon again while some were never asked about, as on a cluster that was just added. */
    static final Duration WHILE_WAITING = Duration.ofMinutes(10);

    /** The most asked about in one read; each costs the cluster a dozen requests. */
    static final int AT_MOST = 200;

    /** After this long the rest is left for the next read, so that a slow cluster does not hold up its other reads. */
    static final Duration AT_LONGEST = Duration.ofSeconds(60);

    /** How long an answer is shown for; after it, nothing is known of the subscription. */
    static final Duration HOLDS = Duration.ofDays(2);

    private static final Duration LATE_AGAIN = Duration.ofHours(1);
    private static final Duration IDLE_AGAIN = Duration.ofDays(1);

    /** What one never asked about counts as, so that it comes before those that were. */
    private static final Duration NEVER = Duration.ofDays(30);

    /** Reads are an hour apart give or take a minute, and one asked in the last is due in this one. */
    private static final double DUE = 0.9;

    /**
     * @param lostSince the first answer that found some lost; null when none is
     * @param expiring unread, and older than the log keeps messages for within {@code notice} of {@code answeredAt}
     */
    public record Loss(
            String id,
            String destination,
            long lost,
            @Nullable Instant lostSince,
            long expiring,
            Duration notice,
            Instant answeredAt) {}

    /**
     * @param losses the subscriptions that miss messages
     * @param notKnown the ids of those of which nothing is known, or nothing any more
     */
    public record Losses(List<Loss> losses, List<String> notKnown) {}

    private record Candidate(String id, String destination, boolean behind) {}

    /** What is stored of a subscription that matters for when it is asked again. */
    private record Asked(@Nullable Instant at, boolean loses) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final QueueSnapshots snapshots;
    private final Clock clock;

    /** What is known of the cluster's subscriptions; empty before its first read. */
    public Optional<Losses> ofCluster(UUID clusterId) {
        if (jdbc.queryForList("SELECT 1 FROM unread_expiry_read WHERE cluster_id = ?", clusterId)
                .isEmpty()) {
            return Optional.empty();
        }
        Timestamp oldest = Timestamp.from(clock.instant().minus(HOLDS));
        List<Loss> losses = jdbc.query(
                "SELECT * FROM unread_expiry WHERE cluster_id = ? AND answered_at >= ? AND lost + expiring > 0"
                        + " ORDER BY subscription_id",
                UnreadLosses::loss,
                clusterId,
                oldest);
        List<String> notKnown = jdbc.queryForList(
                "SELECT subscription_id FROM unread_expiry WHERE cluster_id = ?"
                        + " AND (answered_at IS NULL OR answered_at < ?)",
                String.class,
                clusterId,
                oldest);
        return Optional.of(new Losses(losses, notKnown));
    }

    /** Whether it is time to ask again: sooner while there is one that was never asked about. */
    private boolean due(UUID clusterId) {
        boolean waiting = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM unread_expiry WHERE cluster_id = ? AND asked_at IS NULL)",
                Boolean.class,
                clusterId));
        Timestamp since = Timestamp.from(clock.instant().minus(waiting ? WHILE_WAITING : EVERY));
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT NOT EXISTS (SELECT 1 FROM unread_expiry_read WHERE cluster_id = ? AND read_at > ?)",
                Boolean.class,
                clusterId,
                since));
    }

    /**
     * Lists the subscriptions the cluster has now, so that a new one counts as not known at once. When it is time, asks the
     * cluster about them, outside any transaction, and stores what it said of each.
     */
    void read(UUID clusterId, UnreadExpiry source) {
        List<Candidate> all = candidates(clusterId);
        transactions.executeWithoutResult(_ -> list(clusterId, all));
        if (!due(clusterId)) {
            return;
        }
        Instant start = clock.instant();
        List<Object[]> silent = new ArrayList<>();
        List<Object[]> answers = new ArrayList<>();
        for (Candidate candidate : due(clusterId, all, start)) {
            Instant now = clock.instant();
            if (now.isAfter(start.plus(AT_LONGEST))) {
                break;
            }
            Optional<Expiry> answer = ask(clusterId, source, candidate, now);
            Timestamp at = Timestamp.from(now);
            if (answer.isEmpty()) {
                silent.add(new Object[] {at, clusterId, candidate.id()});
            } else {
                Expiry e = answer.get();
                answers.add(new Object[] {
                    at, at, e.lost(), at, e.lost(), e.expiring(), e.notice().toSeconds(), clusterId, candidate.id()
                });
            }
        }
        transactions.executeWithoutResult(_ -> {
            jdbc.batchUpdate(
                    "UPDATE unread_expiry SET asked_at = ? WHERE cluster_id = ? AND subscription_id = ?", silent);
            jdbc.batchUpdate(
                    "UPDATE unread_expiry SET asked_at = ?, answered_at = ?,"
                            + " lost_since = CASE WHEN ? > 0 THEN coalesce(lost_since, ?) END,"
                            + " lost = ?, expiring = ?, notice_seconds = ?"
                            + " WHERE cluster_id = ? AND subscription_id = ?",
                    answers);
            jdbc.update(
                    "INSERT INTO unread_expiry_read (read_at, cluster_id) VALUES (?, ?)"
                            + " ON CONFLICT (cluster_id) DO UPDATE SET read_at = EXCLUDED.read_at",
                    Timestamp.from(start),
                    clusterId);
        });
    }

    private static Optional<Expiry> ask(UUID clusterId, UnreadExpiry source, Candidate candidate, Instant now) {
        try {
            return source.of(clusterId, ResourceId.parse(candidate.id()), now);
        } catch (RuntimeException e) {
            log.debug("What {} of cluster {} loses is not known: {}", candidate.id(), clusterId, e.toString());
            return Optional.empty();
        }
    }

    /** One without a backlog figure has no position in the log, so there is nothing it could miss. */
    private List<Candidate> candidates(UUID clusterId) {
        return snapshots.totals(List.of(clusterId)).stream()
                .filter(t -> t.kind() != null && t.path() != null && t.destination() != null && t.backlog() != null)
                .map(t -> new Candidate(t.kind() + "/" + t.path(), t.destination(), t.backlog() > 0))
                .distinct()
                .toList();
    }

    /** Those whose turn it is, the most overdue for how often they are asked first. */
    private List<Candidate> due(UUID clusterId, List<Candidate> all, Instant now) {
        Map<String, Asked> asked = new HashMap<>();
        jdbc.query(
                "SELECT subscription_id, asked_at, lost + expiring > 0 AS loses FROM unread_expiry WHERE cluster_id = ?",
                rs -> {
                    asked.put(rs.getString(1), new Asked(instant(rs.getTimestamp(2)), rs.getBoolean(3)));
                },
                clusterId);
        Map<Candidate, Double> overdue = new HashMap<>();
        all.forEach(c -> overdue.put(c, overdue(c, asked.getOrDefault(c.id(), new Asked(null, false)), now)));
        return all.stream()
                .filter(c -> overdue.get(c) >= DUE)
                .sorted(Comparator.comparing((Candidate c) -> overdue.get(c))
                        .reversed()
                        .thenComparing(Candidate::id))
                .limit(AT_MOST)
                .toList();
    }

    private static double overdue(Candidate candidate, Asked asked, Instant now) {
        Duration since = asked.at() == null ? NEVER : Duration.between(asked.at(), now);
        Duration again = asked.loses() || candidate.behind() ? LATE_AGAIN : IDLE_AGAIN;
        return (double) since.toSeconds() / again.toSeconds();
    }

    /** One row for each, so that what was not asked about yet is known to be missing. */
    private void list(UUID clusterId, List<Candidate> all) {
        String[] ids = all.stream().map(Candidate::id).toArray(String[]::new);
        jdbc.update(
                "INSERT INTO unread_expiry (cluster_id, subscription_id, destination)"
                        + " SELECT ?, id, destination FROM unnest(?::text[], ?::text[]) AS u(id, destination)"
                        + " ON CONFLICT (cluster_id, subscription_id) DO NOTHING",
                clusterId,
                ids,
                all.stream().map(Candidate::destination).toArray(String[]::new));
        jdbc.update(
                "DELETE FROM unread_expiry WHERE cluster_id = ? AND NOT (subscription_id = ANY (?::text[]))",
                clusterId,
                ids);
    }

    private static Loss loss(ResultSet rs, int row) throws SQLException {
        return new Loss(
                rs.getString("subscription_id"),
                rs.getString("destination"),
                rs.getLong("lost"),
                instant(rs.getTimestamp("lost_since")),
                rs.getLong("expiring"),
                Duration.ofSeconds(rs.getLong("notice_seconds")),
                rs.getTimestamp("answered_at").toInstant());
    }

    private static @Nullable Instant instant(@Nullable Timestamp at) {
        return at == null ? null : at.toInstant();
    }
}
