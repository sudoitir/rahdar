package io.github.sudoitir.rahdar.kernel.lifecycle.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.lifecycle.AuditHoldRelease;
import io.github.sudoitir.rahdar.kernel.lifecycle.AuditHoldRelease.Preview;
import io.github.sudoitir.rahdar.kernel.lifecycle.AuditHoldRelease.Retention;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What the retention of the audit trail means for legal holds: when it deletes, and what a release lets it delete. */
@RestController
@RequestMapping("/legal-holds")
@RequiredArgsConstructor
public class AuditHoldReleaseController {

    private final AuditHoldRelease release;

    @GetMapping("/retention")
    public AuditRetentionView retention() {
        return AuditRetentionView.of(release.retention());
    }

    /** What becomes of the records of a hold when it is released. It stops counting after a few seconds and says so. */
    @GetMapping("/{id}/release-preview")
    public ReleasePreviewView preview(@PathVariable UUID id) {
        return ReleasePreviewView.of(release.preview(id));
    }

    public record AuditRetentionView(
            @Schema(requiredMode = REQUIRED, description = "How long audit records are kept: 90d, 72h or forever.")
            String retention,

            @Schema(
                    nullable = true,
                    description =
                            "Records older than this are past it: now, or in a release preview when the next purge runs. Null when all are kept.")
            Instant cutoff,

            @Schema(nullable = true, description = "When old records are deleted next; null when it is not known.")
            Instant nextPurgeAt,

            @Schema(nullable = true) Instant lastPurgeAt,

            @Schema(nullable = true, description = "Why the last purge failed; null when it did not.")
            String lastPurgeError) {

        static AuditRetentionView of(Retention retention) {
            PurgeStatus.Last last = retention.lastPurge();
            return new AuditRetentionView(
                    retention.retention(),
                    retention.cutoff(),
                    retention.nextPurgeAt(),
                    last == null ? null : last.at(),
                    last == null ? null : last.error());
        }
    }

    public record ReleasedMonthView(
            @Schema(requiredMode = REQUIRED, description = "A month in UTC.", example = "2026-03")
            String month,

            @Schema(requiredMode = REQUIRED, description = "Past the retention: the next purge deletes them.")
            long due,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Past the retention, but a receiver of the audit trail has not taken them yet, so they stay a while longer.")
            long undelivered,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Deleted once they reach the retention, or never when all are kept.")
            long later,

            @Schema(requiredMode = REQUIRED, description = "Another hold covers them too, so they stay.")
            long kept) {}

    public record ReleasePreviewView(
            @Schema(requiredMode = REQUIRED) AuditRetentionView retention,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The months with a record, oldest first; empty when purgeRefused says why.")
            List<ReleasedMonthView> months,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Not all could be counted, so there are at least this many, and months may be missing.")
            boolean atLeast,

            @Schema(
                    nullable = true,
                    description =
                            "Why no audit record can be deleted at the moment, so that what else holds them is not known.")
            String purgeRefused) {

        static ReleasePreviewView of(Preview preview) {
            HeldRecords.Release found = preview.release();
            return new ReleasePreviewView(
                    AuditRetentionView.of(preview.retention()),
                    found == null
                            ? List.of()
                            : found.months().stream()
                                    .map(month -> new ReleasedMonthView(
                                            month.month().toString(),
                                            month.due(),
                                            month.undelivered(),
                                            month.later(),
                                            month.kept()))
                                    .toList(),
                    found != null && found.atLeast(),
                    preview.purgeRefused());
        }
    }
}
