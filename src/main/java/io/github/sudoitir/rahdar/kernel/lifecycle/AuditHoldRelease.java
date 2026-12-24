package io.github.sudoitir.rahdar.kernel.lifecycle;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedProblems;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditPurgeRefused;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard.Plan;
import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.jobs.JobStatus;
import io.github.sudoitir.rahdar.kernel.jobs.JobStatuses;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * What the retention does to the audit trail, for whoever answers for legal holds (ADR-0305). They need not be able to
 * read the policy of every store, so it asks for the permission of the holds.
 */
@Service
@RequiredArgsConstructor
public class AuditHoldRelease {

    /**
     * @param retention as an operator set it: {@code 90d}, {@code forever}
     * @param cutoff records older than this are past it: now, or in a {@link Preview} when the next purge runs; null when
     *     everything is kept
     * @param nextPurgeAt null when it is not known on this instance
     * @param lastPurge null before the first one
     */
    public record Retention(String retention, Instant cutoff, Instant nextPurgeAt, PurgeStatus.Last lastPurge) {}

    /**
     * What becomes of the records of a hold when it ends.
     *
     * @param release null when {@code purgeRefused} says why nothing can be deleted, and so what else holds them is unknown
     */
    public record Preview(Retention retention, HeldRecords.Release release, String purgeRefused) {}

    private static final String MAY_HOLD =
            "@perm.can(T(io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedPermissions).HOLD)";

    private static final HeavyRequests.Endpoint PREVIEW =
            new HeavyRequests.Endpoint("legal hold release previews", 2, Duration.ofSeconds(10), Integer.MAX_VALUE);

    private final LegalHolds holds;
    private final AuditRetentionGuard guard;
    private final HeldRecords records;
    private final LifecycleRegistry registry;
    private final PurgeStatus status;
    private final JobStatuses jobs;
    private final HeavyRequests heavy;
    private final ActorResolver actors;
    private final Clock clock;

    @PreAuthorize(MAY_HOLD)
    public Retention retention() {
        Instant now = clock.instant();
        return retention(now, nextPurge(now));
    }

    /** Null when it is not known, and while it is overdue or runs: the time that has passed says nothing about the next. */
    private Instant nextPurge(Instant now) {
        return jobs.all().stream()
                .filter(job -> job.id().equals(LifecycleJobs.HOUSEKEEPING))
                .map(JobStatus::nextRun)
                .filter(Objects::nonNull)
                .filter(at -> !at.isBefore(now))
                .findFirst()
                .orElse(null);
    }

    private Retention retention(Instant at, Instant nextPurge) {
        String store = AuditStore.ID;
        return new Retention(
                registry.retentionValue(store),
                registry.retention(store).map(at::minus).orElse(null),
                nextPurge,
                status.all().get(store));
    }

    /**
     * What releasing this hold would let the next purge delete, counted with the age that records have when it runs. It
     * changes nothing.
     */
    @PreAuthorize(MAY_HOLD)
    public Preview preview(UUID holdId) {
        LegalHold hold = holds.get(holdId);
        if (!hold.active()) {
            throw new ConflictException(AuditFeedProblems.LEGAL_HOLD_RELEASED, "This legal hold was released already.");
        }
        Instant now = clock.instant();
        Instant nextPurge = nextPurge(now);
        Instant purge = nextPurge == null ? now : nextPurge;
        Retention retention = retention(purge, nextPurge);
        Plan plan;
        try {
            plan = guard.plan();
        } catch (AuditPurgeRefused e) {
            return new Preview(retention, null, e.getMessage());
        }
        Plan others = new Plan(
                plan.floor(),
                plan.maxAgeCutoff().plus(Duration.between(now, purge)),
                plan.pluginHolds(),
                without(plan, hold.records()));
        return new Preview(
                retention,
                heavy.run(
                        PREVIEW,
                        actors.resolve().displayName(),
                        _ -> records.afterRelease(hold.records(), others, retention.cutoff())),
                null);
    }

    /** Only one goes: another hold that covers exactly the same keeps the records. */
    private static List<AuditHold> without(Plan plan, AuditHold released) {
        List<AuditHold> left = new ArrayList<>(plan.legalHolds());
        left.remove(released);
        return left;
    }
}
