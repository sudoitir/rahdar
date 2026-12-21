package io.github.sudoitir.rahdar.kernel.approval.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.approval.OperationOrigin;
import io.github.sudoitir.rahdar.kernel.approval.OperationState;
import io.github.sudoitir.rahdar.kernel.approval.Operations;
import io.github.sudoitir.rahdar.kernel.approval.web.HeldOperationViews.HeldDisplayRowView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The wire shapes of the operations API. */
public final class OperationViews {

    private OperationViews() {}

    public record OperationView(
            @Schema(requiredMode = REQUIRED) UUID id,

            @Schema(requiredMode = REQUIRED, description = "The operation type, such as subscription.purge.")
            String type,

            @Schema(requiredMode = REQUIRED) String summary,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Where it stands. PARTIAL: part was done and part failed. OUTCOME_UNKNOWN: it may or"
                            + " may not have taken effect.")
            OperationState state,

            @Schema(requiredMode = REQUIRED, description = "Where it was asked for.")
            OperationOrigin origin,

            @Schema(nullable = true) String username,
            @Schema(nullable = true) String tokenName,
            @Schema(nullable = true) UUID clusterId,
            @Schema(requiredMode = REQUIRED) Instant askedAt,
            @Schema(nullable = true) Instant endedAt,

            @Schema(nullable = true, description = "How many things it changed; null when that is not known.")
            Long affected,

            @Schema(nullable = true) String error,

            @Schema(requiredMode = REQUIRED, description = "Whether it was held for approval first.")
            boolean held) {

        static OperationView of(Operations.Summary s) {
            return new OperationView(
                    s.id(),
                    s.type(),
                    s.summary(),
                    s.state(),
                    s.origin(),
                    s.username(),
                    s.tokenName(),
                    s.clusterId(),
                    s.askedAt(),
                    s.endedAt(),
                    s.affected(),
                    s.error(),
                    s.held());
        }
    }

    public record OperationPageView(
            @Schema(requiredMode = REQUIRED) List<OperationView> data,
            @Schema(requiredMode = REQUIRED) int pageSize,
            @Schema(requiredMode = REQUIRED) boolean hasNext,

            @Schema(nullable = true, description = "Pass as cursor for the next page; null at the end.")
            UUID next) {

        static OperationPageView of(Operations.Page page, int size) {
            return new OperationPageView(
                    page.items().stream().map(OperationView::of).toList(), size, page.next() != null, page.next());
        }
    }

    public record OperationStepView(
            @Schema(requiredMode = REQUIRED, description = "The id of the audit event.")
            long id,

            @Schema(requiredMode = REQUIRED) Instant at,
            @Schema(requiredMode = REQUIRED) String action,
            @Schema(nullable = true) String targetType,
            @Schema(nullable = true) String targetName,
            @Schema(nullable = true) UUID clusterId,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"PENDING", "SUCCESS", "FAILURE", "REFUSED", "IN_DOUBT"})
            String outcome,

            @Schema(nullable = true) Long affected,
            @Schema(nullable = true) String error) {

        static OperationStepView of(Operations.Step s) {
            return new OperationStepView(
                    s.id(),
                    s.at(),
                    s.action(),
                    s.targetType(),
                    s.targetName(),
                    s.clusterId(),
                    s.outcome(),
                    s.affected(),
                    s.error());
        }
    }

    public record OperationDetailView(
            @Schema(requiredMode = REQUIRED) OperationView operation,
            @Schema(requiredMode = REQUIRED) int typeVersion,

            @Schema(requiredMode = REQUIRED, description = "What it changes, row by row.")
            List<HeldDisplayRowView> display,

            @Schema(nullable = true, description = "The policy that let it through, as id@version.")
            String policy,

            @Schema(nullable = true) String approver,

            @Schema(requiredMode = REQUIRED, description = "Whether approvals were switched off for an emergency.")
            boolean bypassed,

            @Schema(requiredMode = REQUIRED, description = "The audit events it wrote, oldest first, at most 200.")
            List<OperationStepView> steps,

            @Schema(requiredMode = REQUIRED) boolean mine) {

        static OperationDetailView of(Operations.Detail d) {
            boolean decided = d.approval() != null;
            return new OperationDetailView(
                    OperationView.of(d.operation()),
                    d.typeVersion(),
                    d.display().stream().map(HeldDisplayRowView::of).toList(),
                    decided ? d.approval().get("policy") : null,
                    decided ? d.approval().get("approver") : null,
                    decided && d.approval().containsKey("bypass"),
                    d.steps().stream().map(OperationStepView::of).toList(),
                    d.mine());
        }
    }
}
