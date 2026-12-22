package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** A policy as a caller writes it. */
public record ApprovalPolicyRequest(
        @Schema(requiredMode = REQUIRED, description = "1 to 100 characters, unlike any other policy's.")
        String name,

        @Schema(
                description =
                        "Exact operation types, or a prefix* that matches some. Any type when empty; a policy needs a"
                                + " type or a trait.")
        List<String> types,

        @Schema(description = "Covers an operation that carries any of these. Any trait when empty.")
        List<Trait> traits,

        @Schema(
                description =
                        "Only on clusters of these environments. Any when empty. A change of the whole installation, such as"
                                + " granting access or changing a role, is on no cluster, so a policy with this does not cover it.")
        List<UUID> environmentIds,

        @Schema(
                description =
                        "Only on these clusters. Any when empty. A change of the whole installation, such as granting access or"
                                + " changing a role, is on no cluster, so a policy with this does not cover it.")
        List<UUID> clusterIds,

        @Schema(
                description =
                        "Only from this many messages or records. 0 when absent. A change that counts something else, such as a"
                                + " bulk run over queues or the deletion of an address, is covered whatever this says, and so"
                                + " is one whose number of messages is not known.")
        Long minCount,

        @Schema(requiredMode = REQUIRED, description = "How long a request waits for its decision: 60 to 2592000.")
        Integer ttlSeconds,

        @Schema(
                description =
                        "How much more than approved the change may affect when it runs, in percent: 0 to 1000. 0 when"
                                + " absent.")
        Integer tolerancePct,

        @Schema(description = "Whether whoever approves must have signed in with a second factor. False when absent.")
        Boolean mfaRequired) {

    public PolicyDraft toDraft() {
        return new PolicyDraft(
                name,
                types,
                traits,
                environmentIds,
                clusterIds,
                minCount == null ? 0 : minCount,
                ttlSeconds == null ? 0 : ttlSeconds,
                tolerancePct == null ? 0 : tolerancePct,
                Boolean.TRUE.equals(mfaRequired));
    }
}
