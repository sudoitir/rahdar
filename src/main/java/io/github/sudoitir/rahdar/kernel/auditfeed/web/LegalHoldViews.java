package io.github.sudoitir.rahdar.kernel.auditfeed.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The wire shapes of the legal holds API. */
public final class LegalHoldViews {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MONTH = "^\\d{4,}-\\d{2}$";

    private LegalHoldViews() {}

    @Schema(
            description =
                    "Which audit records a hold covers: those that match everything that is set. Set at least one.")
    public record LegalHoldRecords(
            @Schema(nullable = true, description = "The earliest time, inclusive.")
            Instant from,

            @Schema(
                    nullable = true,
                    description = "The latest time, inclusive. Without it, future records are held too.")
            Instant to,

            @Schema(nullable = true) UUID clusterId,

            @Schema(
                    nullable = true,
                    description =
                            "Who acted, also with an API token. When no record has this spelling, that of the account is used.")
            String username,

            @Schema(nullable = true) String action,
            @Schema(nullable = true) String targetType,

            @Schema(nullable = true, description = "Exactly as recorded, spaces included.")
            String targetName) {

        AuditHold toHold() {
            return new AuditHold(from, to, clusterId, username, action, targetType, targetName);
        }

        static LegalHoldRecords of(AuditHold hold) {
            return new LegalHoldRecords(
                    hold.from(),
                    hold.to(),
                    hold.clusterId(),
                    hold.username(),
                    hold.action(),
                    hold.targetType(),
                    hold.targetName());
        }
    }

    public record LegalHoldRequest(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "Why, up to 1000 characters. Shown to whoever may place and release holds, and to"
                            + " whoever decides about a release.")
            String reason,

            @Schema(requiredMode = REQUIRED) LegalHoldRecords records) {}

    public record LegalHoldReleaseRequest(
            @Schema(requiredMode = REQUIRED, description = "Why it is released, up to 1000 characters.")
            String reason) {}

    public record LegalHoldView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) boolean active,
            @Schema(requiredMode = REQUIRED) String reason,
            @Schema(requiredMode = REQUIRED) LegalHoldRecords records,

            @Schema(nullable = true, description = "What the cluster was called when the hold was placed.")
            String clusterName,

            @Schema(requiredMode = REQUIRED) String placedBy,
            @Schema(requiredMode = REQUIRED) Instant placedAt,
            @Schema(nullable = true) String releasedBy,
            @Schema(nullable = true) Instant releasedAt,
            @Schema(nullable = true) String releaseReason) {

        static LegalHoldView of(LegalHold hold) {
            LegalHold.Release release = hold.release();
            return new LegalHoldView(
                    hold.id(),
                    hold.active(),
                    hold.reason(),
                    LegalHoldRecords.of(hold.records()),
                    hold.clusterName(),
                    hold.placedByUsername(),
                    hold.placedAt(),
                    release == null ? null : release.releasedByUsername(),
                    release == null ? null : release.releasedAt(),
                    release == null ? null : release.reason());
        }
    }

    public record LegalHoldPage(
            @Schema(requiredMode = REQUIRED) List<LegalHoldView> data,
            @Schema(requiredMode = REQUIRED) int pageSize,
            @Schema(requiredMode = REQUIRED) boolean hasNext,

            @Schema(nullable = true, description = CursorPage.NEXT)
            String next,

            @Schema(requiredMode = REQUIRED, description = "How many holds are active, whatever the page shows.")
            int active,

            @Schema(requiredMode = REQUIRED, description = "How many may be active at once.")
            int maxActive,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many running instances have an older release that does not know legal holds. The"
                            + " first hold cannot be placed until there is none. While a hold is active, they delete"
                            + " nothing from the audit trail.")
            int instancesWithoutHolds) {

        static LegalHoldPage of(CursorPage<LegalHold> page, LegalHolds.Standing standing) {
            return new LegalHoldPage(
                    page.data().stream().map(LegalHoldView::of).toList(),
                    page.pageSize(),
                    page.hasNext(),
                    page.next(),
                    standing.active(),
                    LegalHolds.MAX_ACTIVE,
                    standing.instancesWithoutHolds());
        }
    }

    public record PlacedLegalHoldView(
            @Schema(requiredMode = REQUIRED) LegalHoldView hold,

            @Schema(
                    nullable = true,
                    description = "How many records the hold covers now; null when they could not be counted.")
            HeldRecordsView covers) {

        static PlacedLegalHoldView of(LegalHold hold, HeldRecords.Count covered) {
            return new PlacedLegalHoldView(
                    LegalHoldView.of(hold), covered == null ? null : HeldRecordsView.of(covered));
        }
    }

    /** How many records of one month are meant. */
    public record HeldMonthView(
            @Schema(requiredMode = REQUIRED, description = "A month in UTC.", example = "2026-03", pattern = MONTH)
            String month,

            @Schema(requiredMode = REQUIRED) long rows) {}

    public record LegalHoldPreviewView(
            @Schema(requiredMode = REQUIRED) long rows,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Not all could be counted, so there are at least this many, and months may be missing.")
            boolean atLeast,

            @Schema(requiredMode = REQUIRED, description = "The months with a record, oldest first.")
            List<HeldMonthView> months) {

        static LegalHoldPreviewView of(HeldRecords.ByMonth found) {
            return new LegalHoldPreviewView(
                    found.total().rows(),
                    found.total().atLeast(),
                    found.months().stream()
                            .map(month -> new HeldMonthView(month.month().toString(), month.rows()))
                            .toList());
        }
    }

    /** A release that waits for a second person. */
    public record PendingReleaseView(
            @Schema(requiredMode = REQUIRED, description = "The held operation.")
            UUID requestId,

            @Schema(nullable = true, description = "The hold it would release; null when the request cannot be read.")
            UUID holdId,

            @Schema(requiredMode = REQUIRED) String requestedBy,
            @Schema(requiredMode = REQUIRED) Instant requestedAt,
            @Schema(requiredMode = REQUIRED) Instant expiresAt) {

        static PendingReleaseView of(HeldOperationView request) {
            return new PendingReleaseView(
                    request.id(),
                    holdId(request.params()),
                    request.requester().username(),
                    request.requestedAt(),
                    request.expiresAt());
        }

        private static UUID holdId(String params) {
            try {
                JsonNode id = JSON.readTree(params).get("holdId");
                return id == null || id.isNull() ? null : UUID.fromString(id.asString());
            } catch (JacksonException | IllegalArgumentException _) {
                return null;
            }
        }
    }

    public record HeldRecordsView(
            @Schema(requiredMode = REQUIRED) long rows,

            @Schema(requiredMode = REQUIRED, description = "Not all could be counted, so there are at least this many.")
            boolean atLeast) {

        static HeldRecordsView of(HeldRecords.Count count) {
            return new HeldRecordsView(count.rows(), count.atLeast());
        }
    }
}
