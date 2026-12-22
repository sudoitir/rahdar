package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Policy;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Version;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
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
                        "Which notification channels are told about approval requests. Absent says nothing about them.")
        List<FileRoute> notificationRoutes,

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                nullable = true,
                description =
                        "Written by an approval plugin: its permission whose holders manage its policies. An import uses it when"
                                + " the request names none. An export of the policies here leaves it out.")
        String managePermission) {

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

    /** How much a channel is told. */
    public enum RouteContent {
        SUMMARY,
        MINIMAL
    }

    /** What a channel can be told about, under the names of {@link HeldEvent.Kind}. */
    public enum RouteEvent {
        REQUESTED,
        APPROVED,
        REJECTED,
        CANCELLED,
        EXPIRED,
        SUCCEEDED,
        FAILED,
        REFUSED,
        OUTCOME_UNKNOWN
    }

    @Schema(name = "ApprovalPolicyFileRoute")
    public record FileRoute(
            @Schema(requiredMode = REQUIRED, description = "The id of the notification channel.")
            UUID channelId,

            @Schema(requiredMode = REQUIRED, description = "What it is told about.")
            List<RouteEvent> events,

            @Schema(
                    description =
                            "SUMMARY says what is asked, by whom and where. MINIMAL says only that there is a request and what"
                                    + " became of it. MINIMAL when absent.")
            RouteContent content,

            @Schema(description = "Only about clusters in these environments. Any when absent or empty.")
            List<UUID> environmentIds,

            @Schema(description = "Only about these clusters. Any when absent or empty.")
            List<UUID> clusterIds) {}

    /** @param routes {@code null} to say nothing about them */
    static ApprovalPolicyFile of(List<PolicyVersion> versions, List<NoticeRoute> routes, Instant now) {
        Map<UUID, List<FileVersion>> byPolicy = new LinkedHashMap<>();
        versions.forEach(version -> byPolicy.computeIfAbsent(version.policyId(), _ -> new ArrayList<>())
                .add(fileVersion(version)));
        return new ApprovalPolicyFile(
                FORMAT,
                FORMAT_VERSION,
                now,
                byPolicy.entrySet().stream()
                        .map(policy -> new FilePolicy(policy.getKey(), List.copyOf(policy.getValue())))
                        .toList(),
                routes == null
                        ? null
                        : routes.stream().map(ApprovalPolicyFile::fileRoute).toList(),
                null);
    }

    private static FileRoute fileRoute(NoticeRoute route) {
        return new FileRoute(
                route.channelId(),
                route.events().stream()
                        .map(event -> RouteEvent.valueOf(event.name()))
                        .toList(),
                route.minimal() ? RouteContent.MINIMAL : RouteContent.SUMMARY,
                route.environmentIds(),
                route.clusterIds());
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
            throw new IllegalArgumentException("This is not a file of approval policies: format must be \"" + FORMAT
                    + "\", with a formatVersion.");
        }
        if (formatVersion != FORMAT_VERSION) {
            throw new IllegalArgumentException(
                    "This release reads formatVersion " + FORMAT_VERSION + ", and the file has " + formatVersion + ".");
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

    private static List<HeldEvent.Kind> kinds(List<RouteEvent> events) {
        return events == null
                ? List.of()
                : events.stream()
                        .filter(Objects::nonNull)
                        .map(event -> HeldEvent.Kind.valueOf(event.name()))
                        .toList();
    }

    /** The routes in it, or {@code null} when it says nothing about them. */
    List<NoticeRoute> readRoutes() {
        return notificationRoutes == null
                ? null
                : notificationRoutes.stream()
                        .map(route -> route == null
                                ? new NoticeRoute(null, null, true, null, null)
                                : new NoticeRoute(
                                        route.channelId(),
                                        kinds(route.events()),
                                        route.content() != RouteContent.SUMMARY,
                                        route.environmentIds(),
                                        route.clusterIds()))
                        .toList();
    }
}
