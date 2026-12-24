package io.github.sudoitir.rahdar.platform.scrape;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry.Expiry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which subscriptions of a log lose messages to its retention before they are read. The cluster is asked about those that
 * are behind, the furthest behind first, and about those that were losing messages at the last read: once all it had not
 * read is deleted, a subscription is no longer behind.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class UnreadLosses {

    static final Duration EVERY = Duration.ofHours(1);

    /** The most asked about in one read; each costs the cluster a few requests. */
    static final int AT_MOST = 200;

    /** After this long the rest is left for the next read, so that a slow cluster does not hold up its other reads. */
    static final Duration AT_LONGEST = Duration.ofSeconds(60);

    /**
     * @param lostSince the first read that found some lost; null when none is
     * @param expiring unread, and deleted within {@code notice} of the read
     */
    public record Loss(
            String id,
            String subscription,
            String destination,
            long lost,
            @Nullable Instant lostSince,
            long expiring,
            Duration notice,
            Duration retention) {}

    /** @param notAsked how many that were behind got no answer, so that nothing is known of them */
    public record Losses(Instant readAt, int notAsked, List<Loss> losses) {}

    private record Candidate(String id, String subscription, String destination, long backlog) {}

    private record Answer(Candidate of, Expiry expiry) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final QueueSnapshots snapshots;
    private final Clock clock;

    /** What the cluster's last read found; empty before the first one. */
    public Optional<Losses> ofCluster(UUID clusterId) {
        return jdbc
                .query(
                        "SELECT read_at, not_asked FROM unread_expiry_read WHERE cluster_id = ?",
                        (rs, _) -> new Losses(rs.getTimestamp(1).toInstant(), rs.getInt(2), stored(clusterId)),
                        clusterId)
                .stream()
                .findFirst();
    }

    boolean due(UUID clusterId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT NOT EXISTS (SELECT 1 FROM unread_expiry_read"
                        + " WHERE cluster_id = ? AND read_at > now() - make_interval(secs => ?))",
                Boolean.class,
                clusterId,
                (double) EVERY.toSeconds()));
    }

    /** Asks the cluster, outside any transaction, and then stores what it said. */
    void read(UUID clusterId, UnreadExpiry source) {
        List<Candidate> candidates = candidates(clusterId);
        Instant start = clock.instant();
        List<Answer> answers = new ArrayList<>();
        Set<String> unanswered = new HashSet<>();
        for (Candidate candidate : candidates) {
            if (answers.size() + unanswered.size() >= AT_MOST || clock.instant().isAfter(start.plus(AT_LONGEST))) {
                break;
            }
            try {
                source.of(clusterId, ResourceId.parse(candidate.id()), start)
                        .ifPresentOrElse(
                                expiry -> answers.add(new Answer(candidate, expiry)),
                                () -> answers.add(
                                        new Answer(candidate, new Expiry(0, 0, Duration.ZERO, Duration.ZERO))));
            } catch (RuntimeException e) {
                unanswered.add(candidate.id());
                log.debug("What {} of cluster {} loses is not known: {}", candidate.id(), clusterId, e.toString());
            }
        }
        int notAsked = candidates.size() - answers.size();
        if (notAsked > 0) {
            log.info("{} subscriptions of cluster {} that are behind were not checked for expiry", notAsked, clusterId);
        }
        transactions.executeWithoutResult(_ -> store(clusterId, candidates, answers, notAsked));
    }

    private List<Candidate> candidates(UUID clusterId) {
        Set<String> losing = new HashSet<>();
        stored(clusterId).forEach(loss -> losing.add(loss.id()));
        return snapshots.totals(List.of(clusterId)).stream()
                .filter(t -> t.kind() != null && t.path() != null && t.destination() != null)
                .map(t -> new Candidate(
                        t.kind() + "/" + t.path(),
                        t.subscription(),
                        t.destination(),
                        t.backlog() == null ? 0 : t.backlog()))
                .filter(c -> c.backlog() > 0 || losing.contains(c.id()))
                .sorted(Comparator.comparing((Candidate c) -> !losing.contains(c.id()))
                        .thenComparing(
                                Comparator.comparingLong(Candidate::backlog).reversed()))
                .toList();
    }

    /** One that got no answer keeps what was known of it; one that is no longer listed or behind goes. */
    private void store(UUID clusterId, List<Candidate> candidates, List<Answer> answers, int notAsked) {
        Set<String> gone = new HashSet<>();
        stored(clusterId).forEach(loss -> gone.add(loss.id()));
        candidates.forEach(c -> gone.remove(c.id()));
        for (Answer answer : answers) {
            Expiry expiry = answer.expiry();
            if (expiry.lost() == 0 && expiry.expiring() == 0) {
                gone.add(answer.of().id());
                continue;
            }
            jdbc.update(
                    """
                    INSERT INTO unread_expiry AS e (lost_since, lost, expiring, notice_seconds, retention_seconds,
                                                    subscription, destination, subscription_id, cluster_id)
                    VALUES (CASE WHEN ? > 0 THEN now() END, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (cluster_id, subscription_id) DO UPDATE SET
                       lost_since        = CASE WHEN EXCLUDED.lost > 0 THEN coalesce(e.lost_since, EXCLUDED.lost_since) END,
                       lost              = EXCLUDED.lost,
                       expiring          = EXCLUDED.expiring,
                       notice_seconds    = EXCLUDED.notice_seconds,
                       retention_seconds = EXCLUDED.retention_seconds
                    """,
                    expiry.lost(),
                    expiry.lost(),
                    expiry.expiring(),
                    expiry.notice().toSeconds(),
                    expiry.retention().toSeconds(),
                    answer.of().subscription(),
                    answer.of().destination(),
                    answer.of().id(),
                    clusterId);
        }
        jdbc.update(
                "DELETE FROM unread_expiry WHERE cluster_id = ? AND subscription_id = ANY (?::text[])",
                clusterId,
                gone.toArray(String[]::new));
        jdbc.update(
                "INSERT INTO unread_expiry_read (read_at, cluster_id, not_asked) VALUES (now(), ?, ?)"
                        + " ON CONFLICT (cluster_id) DO UPDATE SET read_at = EXCLUDED.read_at, not_asked = EXCLUDED.not_asked",
                clusterId,
                notAsked);
    }

    private List<Loss> stored(UUID clusterId) {
        return jdbc.query(
                "SELECT * FROM unread_expiry WHERE cluster_id = ? ORDER BY lost + expiring DESC, subscription_id",
                (rs, _) -> {
                    Timestamp since = rs.getTimestamp("lost_since");
                    return new Loss(
                            rs.getString("subscription_id"),
                            rs.getString("subscription"),
                            rs.getString("destination"),
                            rs.getLong("lost"),
                            since == null ? null : since.toInstant(),
                            rs.getLong("expiring"),
                            Duration.ofSeconds(rs.getLong("notice_seconds")),
                            Duration.ofSeconds(rs.getLong("retention_seconds")));
                },
                clusterId);
    }
}
