package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Policy;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Version;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Approval policies as a file: what an export writes and an import reads. {@code docs/approval-policies-file.md} describes
 * it for whoever writes one by hand. A change that an earlier release could misread raises {@link #FORMAT_VERSION}.
 */
public record ApprovalPolicyFile(
        @Schema(
                requiredMode = REQUIRED,
                allowableValues = {ApprovalPolicyFile.FORMAT})
        String format,

        @Schema(requiredMode = REQUIRED, description = "The version of the format: 1.")
        Integer formatVersion,

        @Schema(description = "When it was exported. Not read by an import.")
        Instant exportedAt,

        @Schema(requiredMode = REQUIRED) List<FilePolicy> policies,

        @Schema(
                nullable = true,
                description =
                        "Reserved for which channels are told about requests. An import does not read it yet and says how many"
                                + " entries it passed over.")
        List<Map<String, Object>> notificationRoutes) {

    public static final String FORMAT = "approval-policies";
    public static final int FORMAT_VERSION = 1;

    @Schema(name = "ApprovalPolicyFilePolicy")
    public record FilePolicy(
            @Schema(requiredMode = REQUIRED, description = "The id the policy keeps.")
            UUID id,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Every version, in any order. The one with the highest number is the policy.")
            List<FileVersion> versions) {}

    @Schema(name = "ApprovalPolicyFileVersion")
    public record FileVersion(
            @Schema(requiredMode = REQUIRED, description = "From 1.")
            Integer version,

            @Schema(description = "Whether this version is the policy's deletion. False when absent.")
            Boolean deleted,

            @Schema(requiredMode = REQUIRED) Instant changedAt,

            @Schema(nullable = true, description = "The account that wrote it, if this installation knows it.")
            UUID changedById,

            @Schema(requiredMode = REQUIRED, description = "The user name of whoever wrote it.")
            String changedBy,

            @Schema(requiredMode = REQUIRED, description = "What it says; for a deletion, what it said until then.")
            ApprovalPolicyRequest policy) {}

    static ApprovalPolicyFile of(List<PolicyVersion> versions, Instant now) {
        Map<UUID, List<FileVersion>> byPolicy = new LinkedHashMap<>();
        versions.forEach(version -> byPolicy
                .computeIfAbsent(version.policyId(), _ -> new ArrayList<>())
                .add(fileVersion(version)));
        return new ApprovalPolicyFile(
                FORMAT,
                FORMAT_VERSION,
                now,
                byPolicy.entrySet().stream()
                        .map(policy -> new FilePolicy(policy.getKey(), List.copyOf(policy.getValue())))
                        .toList(),
                null);
    }

    private static FileVersion fileVersion(PolicyVersion version) {
        PolicyDraft policy = version.policy();
        return new FileVersion(
                version.version(),
                version.deleted(),
                version.createdAt(),
                version.createdBy(),
                version.createdByUsername(),
                new ApprovalPolicyRequest(
                        policy.name(),
                        policy.types(),
                        policy.traits(),
                        policy.environmentIds(),
                        policy.clusterIds(),
                        policy.minCount(),
                        policy.ttlSeconds(),
                        policy.tolerancePct(),
                        policy.mfaRequired()));
    }

    /** The policies in it, if it is a file of this format. What one of them says is checked later. */
    List<Policy> read() {
        if (!FORMAT.equals(format) || formatVersion == null) {
            throw new IllegalArgumentException(
                    "This is not a file of approval policies: format must be \"" + FORMAT + "\", with a formatVersion.");
        }
        if (formatVersion != FORMAT_VERSION) {
            throw new IllegalArgumentException("This release reads formatVersion " + FORMAT_VERSION + ", and the file has "
                    + formatVersion + ".");
        }
        if (policies == null) {
            throw new IllegalArgumentException("The file has no policies.");
        }
        return policies.stream()
                .map(policy -> policy == null
                        ? new Policy(null, List.of())
                        : new Policy(
                                policy.id(),
                                policy.versions() == null
                                        ? List.of()
                                        : policy.versions().stream()
                                                .filter(Objects::nonNull)
                                                .map(ApprovalPolicyFile::version)
                                                .toList()))
                .toList();
    }

    private static Version version(FileVersion v) {
        if (v.policy() == null) {
            throw new IllegalArgumentException("Every version needs a policy, which is what it says.");
        }
        PolicyDraft says = v.policy().toDraft();
        return new Version(
                v.version() == null ? 0 : v.version(),
                Boolean.TRUE.equals(v.deleted()),
                v.changedAt(),
                v.changedById(),
                v.changedBy(),
                says.name(),
                says.types(),
                says.traits(),
                says.environmentIds(),
                says.clusterIds(),
                says.minCount(),
                says.ttlSeconds(),
                says.tolerancePct(),
                says.mfaRequired());
    }

    int routes() {
        return notificationRoutes == null ? 0 : notificationRoutes.size();
    }
}
