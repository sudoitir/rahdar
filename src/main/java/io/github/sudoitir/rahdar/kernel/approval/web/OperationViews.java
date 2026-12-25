package io.github.sudoitir.rahdar.kernel.approval.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.approval.OperationOrigin;
import io.github.sudoitir.rahdar.kernel.approval.OperationState;
import io.github.sudoitir.rahdar.kernel.approval.OperationTypes;
import io.github.sudoitir.rahdar.kernel.approval.Operations;
import io.github.sudoitir.rahdar.kernel.approval.web.HeldOperationViews.HeldDisplayRowView;
import io.github.sudoitir.rahdar.kernel.approval.web.HeldOperationViews.HeldEffectView;
import io.github.sudoitir.rahdar.kernel.approval.web.HeldOperationViews.HeldPolicyView;
import io.github.sudoitir.rahdar.kernel.gate.GatePreview;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

    /** How to put back what an operation changed: preview and run {@code type} with {@code input}. */
    public record OperationWayBackView(
            @Schema(nullable = true, description = "Null when nothing can be put back.")
            String type,

            @Schema(nullable = true, description = "The input as that type takes it.")
            Map<String, Object> input,

            @Schema(nullable = true, description = "What is not put back, or why nothing can be.")
            String note) {

        static OperationWayBackView of(Operations.WayBack w) {
            return w == null ? null : new OperationWayBackView(w.type(), w.input(), w.note());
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

            @Schema(nullable = true, description = "Absent when the operation does not say.")
            OperationWayBackView wayBack,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The audit events it wrote that the caller may read, oldest first, at most 200.")
            List<OperationStepView> steps,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many more it wrote where the caller has no access. They are not in steps.")
            int stepsElsewhere,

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
                    OperationWayBackView.of(d.wayBack()),
                    d.steps().stream().map(OperationStepView::of).toList(),
                    d.stepsElsewhere(),
                    d.mine());
        }
    }

    public record OperationTypeView(
            @Schema(requiredMode = REQUIRED, description = "Its name in the address, such as kafka.topic.delete.")
            String type,

            @Schema(requiredMode = REQUIRED) String description,

            @Schema(requiredMode = REQUIRED, description = "Whether what it changes can usually be put back.")
            boolean reversible,

            @Schema(requiredMode = REQUIRED, description = "The JSON Schema of the input it takes.")
            Map<String, Object> input) {

        static OperationTypeView of(OperationTypes.Published p) {
            return new OperationTypeView(p.type(), p.description(), p.reversible(), p.input());
        }
    }

    public record OperationPreviewRequest(
            @Schema(requiredMode = REQUIRED, description = "What the type takes; see its input schema.")
            Map<String, Object> input) {}

    public record OperationRunRequest(
            @Schema(requiredMode = REQUIRED, description = "The same input as was previewed.")
            Map<String, Object> input,

            @Schema(requiredMode = REQUIRED, description = "The preview's etag.")
            String etag,

            @Schema(
                    description =
                            "Refuse when it would now change more than this, such as the count the preview showed,"
                                    + " or when that is not known. Once a request is held for approval, its policy"
                                    + " bounds it instead.")
            Long atMost) {}

    public record OperationPlanView(
            @Schema(requiredMode = REQUIRED) String type,
            @Schema(requiredMode = REQUIRED) int typeVersion,
            @Schema(requiredMode = REQUIRED) String summary,

            @Schema(requiredMode = REQUIRED, description = "What would change, row by row.")
            List<HeldDisplayRowView> display,

            @Schema(requiredMode = REQUIRED, description = "What kind of change it is, such as DESTRUCTIVE.")
            List<Trait> traits,

            @Schema(requiredMode = REQUIRED) HeldEffectView effect,

            @Schema(requiredMode = REQUIRED, description = "Whether what it changes can usually be put back.")
            boolean reversible,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "RUN: it runs at once. HOLD: a second person must approve it. DENY: it is refused.")
            GatePreview.Outcome outcome,

            @Schema(nullable = true) HeldPolicyView policy,

            @Schema(nullable = true, description = "Why it would be refused.")
            String reason,

            @Schema(requiredMode = REQUIRED, description = "Pins what this shows. Send it to run the operation.")
            String etag,

            @Schema(
                    nullable = true,
                    description = "How many open requests it cancels, because it deletes the last approval policy. Null"
                            + " for every other change.")
            Integer cancelsRequests) {

        static OperationPlanView of(OperationTypes.Plan p) {
            return new OperationPlanView(
                    p.type(),
                    p.version(),
                    p.summary(),
                    p.display().stream().map(HeldDisplayRowView::of).toList(),
                    p.traits().stream().sorted().toList(),
                    HeldEffectView.of(p.effect()),
                    p.reversible(),
                    p.decision().outcome(),
                    HeldPolicyView.of(p.decision().policy()),
                    p.decision().reason(),
                    p.etag(),
                    p.cancelsRequests());
        }
    }
}
