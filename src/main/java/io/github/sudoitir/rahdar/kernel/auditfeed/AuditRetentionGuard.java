package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditRetentionHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditReceivers.Attached;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the audit purge must wait for and leave alone (ADR-0190). It does not delete the records a
 * receiver has not acknowledged until they are older than {@code audit.delivery.max-unacknowledged-age},
 * nor any record that a legal hold (ADR-0305) or a plugin's retention hold covers. When it deletes
 * records a receiver never acknowledged, the receiver gets a gap.
 *
 * <p>Records are deleted only inside {@link #purging}, which takes turns with placing and releasing a legal
 * hold: one that was placed before a batch commits is respected by it.
 */
@Component
@RequiredArgsConstructor
public class AuditRetentionGuard {

    /** The most holds one plugin may name; a plugin that names more is refused rather than trusted. */
    static final int MAX_HOLDS = 200;

    /**
     * What one purge batch must respect.
     *
     * @param floor the lowest position any receiver has acknowledged, null when there is no receiver
     * @param maxAgeCutoff records older than this are purged whether or not a receiver has them
     * @param pluginHolds what plugins hold back
     * @param legalHolds what the active legal holds cover
     */
    public record Plan(
            AuditPosition floor, Instant maxAgeCutoff, List<AuditHold> pluginHolds, List<AuditHold> legalHolds) {

        public Plan {
            pluginHolds = List.copyOf(pluginHolds);
            legalHolds = List.copyOf(legalHolds);
        }

        /** Every record one of these covers is kept. */
        public List<AuditHold> holds() {
            return Stream.concat(pluginHolds.stream(), legalHolds.stream()).toList();
        }

        private Plan with(AuditPosition floorNow, List<AuditHold> legalHoldsNow) {
            return new Plan(floorNow, maxAgeCutoff, pluginHolds, legalHoldsNow);
        }
    }

    /** A record the purge removed. */
    public record Purged(AuditPosition position, Instant ts) {}

    private final JdbcTemplate jdbc;
    private final AuditReceivers receivers;
    private final PluginCalls calls;
    private final SettingsService settings;
    private final Clock clock;
    private final LegalHoldStore legalHolds;
    private final HeldRecords heldRecords;
    private final TransactionTemplate transactions;

    /**
     * Reads the legal holds and asks every plugin that declares a retention hold, each call bounded by {@code
     * audit.delivery.timeout}. A disabled one still counts, because it cannot say what it holds: only uninstalling it
     * ends its holds, or that it handed them over.
     *
     * @throws AuditPurgeRefused when a declared plugin is disabled or not running on this replica, throws, times out or
     *     names more than 200 holds, or when the legal holds cannot be read
     */
    public Plan plan() {
        List<AuditHold> holds = new ArrayList<>();
        for (Holder holder : holders()) {
            holds.addAll(holdsOf(holder));
        }
        return new Plan(floor(), waitsSince(), holds, legalHolds());
    }

    /** Nothing that was written before this is kept for somebody who has not received it. */
    public Instant waitsSince() {
        return clock.instant().minus(settings.duration(AuditFeedSettings.MAX_UNACKNOWLEDGED_AGE));
    }

    /** Until when somebody who has not received what was written at {@code written} is waited for. */
    public Instant waitsUntil(Instant written) {
        return written.plus(settings.duration(AuditFeedSettings.MAX_UNACKNOWLEDGED_AGE));
    }

    /**
     * How many active legal holds cover some of the time from {@code from} on and before {@code to}, whatever else they ask
     * of a record.
     *
     * @throws AuditPurgeRefused when the legal holds cannot be read
     */
    public int legalHoldsOn(Instant from, Instant to) {
        return (int) legalHolds().stream()
                .filter(hold -> hold.from() == null || hold.from().isBefore(to))
                .filter(hold -> hold.to() == null || !hold.to().isBefore(from))
                .count();
    }

    /** Whether a plugin that may hold records back is installed, a disabled one included. It is not asked. */
    public boolean pluginsMayHold() {
        return !holders().isEmpty();
    }

    private List<Holder> holders() {
        return jdbc.query(
                """
                SELECT id, status FROM plugin_install
                WHERE status <> ? AND coalesce((descriptor->'audit'->>'retentionHold')::boolean, false)
                    AND NOT EXISTS (SELECT 1 FROM audit_hand_over h WHERE h.plugin_id = id AND h.done_at IS NOT NULL)
                ORDER BY id""",
                (rs, i) -> new Holder(rs.getString(1), PluginInstallStatus.fromDbValue(rs.getString(2))),
                PluginInstallStatus.UNINSTALLED.dbValue());
    }

    private List<AuditHold> legalHolds() {
        try {
            return legalHolds.active();
        } catch (DataAccessException e) {
            throw new AuditPurgeRefused("The legal holds could not be read, so nothing was purged", e);
        }
    }

    /** How many records older than {@code cutoff} stay because a hold of {@code plan} covers them. */
    public HeldRecords.Count heldBack(Plan plan, Instant cutoff) {
        return heldRecords.count(plan.holds(), cutoff);
    }

    /**
     * Runs {@code batch}, which deletes records, in a transaction in which no legal hold can be placed or released, and no
     * feature can begin to follow the trail ({@link AuditFollowers}). Keep it short: both wait for it, and are refused
     * after some seconds.
     *
     * @param asked what {@link #plan} answered; {@code batch} gets it with the floor and the legal holds there are now
     */
    public <T> T purging(Plan asked, Function<Plan, T> batch) {
        return transactions.execute(_ -> {
            legalHolds.lock();
            jdbc.query("SELECT only_row FROM audit_feed_state FOR UPDATE", _ -> {});
            return batch.apply(asked.with(floor(), legalHolds()));
        });
    }

    /** A plugin that is installed and declares a retention hold. */
    private record Holder(String pluginId, PluginInstallStatus status) {}

    private List<AuditHold> holdsOf(Holder holder) {
        String pluginId = holder.pluginId();
        if (holder.status() == PluginInstallStatus.DISABLED) {
            throw new AuditPurgeRefused(
                    "Plugin \"%s\" may hold audit records back and is disabled, so nothing was purged. Enable it, or uninstall it to end its holds"
                            .formatted(pluginId));
        }
        Attached<AuditRetentionHold> hold = receivers.hold(pluginId);
        if (hold == null) {
            throw new AuditPurgeRefused(
                    "Plugin \"%s\" holds audit records back but is not running on this replica, so nothing was purged"
                            .formatted(pluginId));
        }
        List<AuditHold> answer;
        try {
            answer = calls.call(
                    "hold:" + pluginId,
                    hold.handle(),
                    hold.bean()::holds,
                    settings.duration(AuditFeedSettings.TIMEOUT));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuditPurgeRefused(
                    "Interrupted while asking plugin \"%s\" what to hold back".formatted(pluginId), e);
        } catch (Exception e) {
            throw new AuditPurgeRefused(
                    "Plugin \"%s\" could not say what to hold back, so nothing was purged: %s"
                            .formatted(pluginId, SecretRedactor.redact(String.valueOf(e.getMessage()))),
                    e);
        }
        if (answer == null || answer.size() > MAX_HOLDS) {
            throw new AuditPurgeRefused("Plugin \"%s\" named %s holds, more than the %d allowed, so nothing was purged"
                    .formatted(pluginId, answer == null ? "no list of" : answer.size(), MAX_HOLDS));
        }
        return answer;
    }

    private AuditPosition floor() {
        return jdbc
                .query(
                        // Named with its table: a bare pos_txid is the text in the select list, which puts 10 before 9.
                        "SELECT pos_txid::text, pos_seq FROM audit_receiver r ORDER BY r.pos_txid, r.pos_seq LIMIT 1",
                        (rs, i) -> new AuditPosition(Long.parseLong(rs.getString(1)), rs.getLong(2)))
                .stream()
                .findFirst()
                .orElse(null);
    }

    /**
     * Records that {@code purged} was removed: a gap for every receiver that had not acknowledged
     * some of it, and the time the trail is complete from. Joins the purge's transaction, so a
     * record is never gone without its gap. It also tells the database that this release respects legal
     * holds, without which the update of {@code audit_feed_state} is refused while there is one.
     */
    @Transactional
    public void recordPurged(List<Purged> purged) {
        if (purged.isEmpty()) {
            return;
        }
        jdbc.query("SELECT set_config('rahdar.legal_holds', 'respected', true)", _ -> {});
        Instant newest =
                purged.stream().map(Purged::ts).max(Comparator.naturalOrder()).orElseThrow();
        jdbc.update(
                "UPDATE audit_feed_state SET retained_from = greatest(coalesce(retained_from, ?), ?)",
                Timestamp.from(newest),
                Timestamp.from(newest));
        // The lock waits for a feature that is storing what it has read of these records (AuditFollowers): a record it
        // has
        // taken is no gap.
        jdbc.query("SELECT plugin_id, pos_txid::text, pos_seq FROM audit_receiver ORDER BY plugin_id FOR SHARE", rs -> {
            AuditPosition cursor = new AuditPosition(Long.parseLong(rs.getString(2)), rs.getLong(3));
            List<Purged> behind = purged.stream()
                    .filter(p -> p.position().compareTo(cursor) > 0)
                    .toList();
            // A part of a feature gets these records from the feature, which has them.
            if (!behind.isEmpty() && !AuditFollowers.isPart(rs.getString(1))) {
                addGap(rs.getString(1), behind);
            }
        });
    }

    /** A new row for every call: a row is never changed once a delivery may have read it, so no count is lost to an acknowledgement. */
    private void addGap(String pluginId, List<Purged> behind) {
        jdbc.update(
                "INSERT INTO audit_receiver_gap (count, first_ts, last_ts, plugin_id) VALUES (?, ?, ?, ?)",
                behind.size(),
                Timestamp.from(behind.stream()
                        .map(Purged::ts)
                        .min(Comparator.naturalOrder())
                        .orElseThrow()),
                Timestamp.from(behind.stream()
                        .map(Purged::ts)
                        .max(Comparator.naturalOrder())
                        .orElseThrow()),
                pluginId);
    }
}
