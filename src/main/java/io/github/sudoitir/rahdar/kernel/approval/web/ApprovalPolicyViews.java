package io.github.sudoitir.rahdar.kernel.approval.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicyRequest;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyVersion;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The wire shapes of the approval policies API. */
public final class ApprovalPolicyViews {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ApprovalPolicyViews() {}

    public record ApprovalPolicyView(
            @Schema(requiredMode = REQUIRED) UUID id,

            @Schema(requiredMode = REQUIRED, description = "Send it as baseVersion to change or delete the policy.")
            int version,

            @Schema(requiredMode = REQUIRED, description = "Whether this version is the policy's deletion.")
            boolean deleted,

            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) List<String> types,
            @Schema(requiredMode = REQUIRED) List<Trait> traits,
            @Schema(requiredMode = REQUIRED) List<UUID> environmentIds,
            @Schema(requiredMode = REQUIRED) List<UUID> clusterIds,
            @Schema(requiredMode = REQUIRED) long minCount,
            @Schema(requiredMode = REQUIRED) int ttlSeconds,
            @Schema(requiredMode = REQUIRED) int tolerancePct,
            @Schema(requiredMode = REQUIRED) boolean mfaRequired,
            @Schema(requiredMode = REQUIRED) Instant changedAt,
            @Schema(requiredMode = REQUIRED) String changedBy) {

        static ApprovalPolicyView of(PolicyVersion version) {
            return new ApprovalPolicyView(
                    version.policyId(),
                    version.version(),
                    version.deleted(),
                    version.policy().name(),
                    version.policy().types(),
                    version.policy().traits(),
                    version.policy().environmentIds(),
                    version.policy().clusterIds(),
                    version.policy().minCount(),
                    version.policy().ttlSeconds(),
                    version.policy().tolerancePct(),
                    version.policy().mfaRequired(),
                    version.createdAt(),
                    version.createdByUsername());
        }
    }

    public record ApprovalPolicyUpdateRequest(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "The version you are changing. Refused when there is a newer one.")
            Integer baseVersion,

            @Schema(requiredMode = REQUIRED, description = "What the policy says afterwards, in full.")
            ApprovalPolicyRequest policy) {}

    /** A change of a policy that waits for a second person. */
    public record PendingPolicyChangeView(
            @Schema(requiredMode = REQUIRED, description = "The held operation.")
            UUID requestId,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"approval-policy.create", "approval-policy.update", "approval-policy.delete"})
            String type,

            @Schema(nullable = true, description = "The policy it changes; null for a new one.")
            UUID policyId,

            @Schema(requiredMode = REQUIRED) String summary,
            @Schema(requiredMode = REQUIRED) String requestedBy,
            @Schema(requiredMode = REQUIRED) Instant requestedAt,
            @Schema(requiredMode = REQUIRED) Instant expiresAt) {

        static PendingPolicyChangeView of(HeldOperationView request) {
            return new PendingPolicyChangeView(
                    request.id(),
                    request.type(),
                    policyId(request.params()),
                    request.summary(),
                    request.requester().username(),
                    request.requestedAt(),
                    request.expiresAt());
        }

        private static UUID policyId(String params) {
            try {
                JsonNode id = JSON.readTree(params).get("policyId");
                return id == null || id.isNull() ? null : UUID.fromString(id.asString());
            } catch (JacksonException | IllegalArgumentException _) {
                return null;
            }
        }
    }
}
