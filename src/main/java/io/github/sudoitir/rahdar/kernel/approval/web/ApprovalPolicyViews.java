package io.github.sudoitir.rahdar.kernel.approval.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.approval.PolicyActivity;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicyFile;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicyRequest;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyFiles;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyVersion;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.HandOverOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteOutcome;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

    public record ApprovalPolicyImportRequest(
            @Schema(requiredMode = REQUIRED) ApprovalPolicyFile file,

            @Schema(
                    description =
                            "What operation types in the file are called here, exact or prefix*, such as the ones a plugin named"
                                    + " after itself. A type that is not listed stays as it is.")
            Map<String, String> operationTypes,

            @Schema(
                    nullable = true,
                    description =
                            "While a plugin decides: its permission whose holders manage policies. They get approval:manage where"
                                    + " they hold it. The one in the file when absent. The plugin's approvers get approval:decide"
                                    + " in any case.")
            String managePermission,

            @Schema(description = "Take the other policies when one cannot be taken. False when absent.")
            Boolean leaveOutInvalid) {}

    public record ApprovalPolicyImportView(
            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Whether the policies wait: a plugin decides now, and they take over when it is disabled.")
            boolean staged,

            @Schema(requiredMode = REQUIRED, description = "False for a dry run.")
            boolean stored,

            @Schema(requiredMode = REQUIRED) List<ImportedPolicyView> policies,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The roles that get a permission because they hold the plugin's.")
            List<ImportedGrantView> grants,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "What happens to each entry of notificationRoutes. One that is left out holds nothing back.")
            List<ImportedRouteView> notificationRoutes) {

        static ApprovalPolicyImportView of(PolicyFiles.Imported imported) {
            return new ApprovalPolicyImportView(
                    imported.staged(),
                    imported.stored(),
                    imported.policies().stream()
                            .map(p -> new ImportedPolicyView(
                                    p.id(), p.name(), p.version(), p.outcome(), p.added(), p.reason()))
                            .toList(),
                    imported.grants().stream()
                            .map(g -> new ImportedGrantView(
                                    g.roleId(), g.role(), g.heldPermission(), g.permission(), g.users()))
                            .toList(),
                    imported.noticeRoutes().stream()
                            .map(r -> new ImportedRouteView(r.channelId(), r.channel(), r.outcome(), r.reason()))
                            .toList());
        }
    }

    public record ImportedPolicyView(
            @Schema(nullable = true) UUID id,
            @Schema(nullable = true) String name,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The version that will decide, or for one left out the newest in the file.")
            int version,

            @Schema(requiredMode = REQUIRED) HandOverOutcome outcome,

            @Schema(requiredMode = REQUIRED, description = "How many versions are new here.")
            int versionsAdded,

            @Schema(nullable = true, description = "Why it is left out.")
            String reason) {}

    public record ImportedGrantView(
            @Schema(requiredMode = REQUIRED) UUID roleId,
            @Schema(requiredMode = REQUIRED) String role,
            @Schema(requiredMode = REQUIRED) String heldPermission,
            @Schema(requiredMode = REQUIRED) String permission,

            @Schema(requiredMode = REQUIRED, description = "How many users are granted the role directly.")
            int users) {}

    public record ImportedRouteView(
            @Schema(nullable = true) UUID channelId,

            @Schema(nullable = true, description = "The channel's name; null when there is no such channel.")
            String channel,

            @Schema(requiredMode = REQUIRED) RouteOutcome outcome,

            @Schema(nullable = true, description = "Why it is left out or not used.")
            String reason) {}

    public record ActivityDayView(
            @Schema(requiredMode = REQUIRED, description = "When the 24 hours start.")
            Instant from,

            @Schema(requiredMode = REQUIRED) int changes,

            @Schema(requiredMode = REQUIRED, description = "How many of them waited, or would have.")
            int held) {

        static List<ActivityDayView> of(List<PolicyActivity.Day> days) {
            return days.stream()
                    .map(day -> new ActivityDayView(day.from(), day.changes(), day.held()))
                    .toList();
        }
    }

    public record ApproverView(
            @Schema(requiredMode = REQUIRED) String username,

            @Schema(
                    nullable = true,
                    description =
                            "The names of the roles that let them approve; null unless the caller may administer users.")
            List<String> roles) {}

    public record HeldByPolicyCountView(
            @Schema(requiredMode = REQUIRED, description = "The id of the policy, or integrity for the built-in rule.")
            String policyId,

            @Schema(requiredMode = REQUIRED) int held) {}

    public record ApprovalActivityView(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "From when on changes are counted: 30 days ago, or later when the records start later"
                            + " or there were more than 5,000 changes.")
            Instant since,

            @Schema(requiredMode = REQUIRED, description = "Whether there were more than the 5,000 that are counted.")
            boolean limited,

            @Schema(requiredMode = REQUIRED, description = "How many changes people asked for since then.")
            int changes,

            @Schema(requiredMode = REQUIRED, description = "How many of them waited for a second person.")
            int held,

            @Schema(requiredMode = REQUIRED) int rejected,
            @Schema(requiredMode = REQUIRED) int expired,

            @Schema(nullable = true, description = "Half of the decisions took at most this long; null without any.")
            Long medianDecisionSeconds,

            @Schema(requiredMode = REQUIRED, description = "Each day since then, the oldest first.")
            List<ActivityDayView> days,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many each policy held; one that held nothing is left out.")
            List<HeldByPolicyCountView> policies,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many requests wait now, also those the caller may not read.")
            int waiting,

            @Schema(nullable = true, description = "When the oldest of them was asked for.")
            Instant oldestWaitingAt,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Up to ten people who can approve for the whole installation, by username. Without a"
                            + " policy, those who could approve what a first one holds.")
            List<ApproverView> approvers,

            @Schema(requiredMode = REQUIRED, description = "Whether there are more than are named.")
            boolean moreApprovers) {

        static ApprovalActivityView of(PolicyActivity.Activity activity) {
            return new ApprovalActivityView(
                    activity.since(),
                    activity.limited(),
                    activity.changes(),
                    activity.held(),
                    activity.rejected(),
                    activity.expired(),
                    activity.medianDecision() == null
                            ? null
                            : activity.medianDecision().toSeconds(),
                    ActivityDayView.of(activity.days()),
                    activity.byPolicy().entrySet().stream()
                            .map(entry -> new HeldByPolicyCountView(entry.getKey(), entry.getValue()))
                            .toList(),
                    activity.waiting(),
                    activity.oldestWaiting(),
                    activity.approvers().stream()
                            .map(person -> new ApproverView(person.username(), person.roles()))
                            .toList(),
                    activity.moreApprovers());
        }
    }

    public record PolicyTrialRequest(
            @Schema(requiredMode = REQUIRED, description = "1 to 10 policies. Only what each covers matters.")
            List<ApprovalPolicyRequest> policies) {}

    public record TriedExampleView(
            @Schema(requiredMode = REQUIRED, description = "The operation.")
            UUID id,

            @Schema(requiredMode = REQUIRED) String summary,
            @Schema(requiredMode = REQUIRED) Instant at,
            @Schema(nullable = true) String username) {}

    public record TriedPolicyView(
            @Schema(requiredMode = REQUIRED) int held,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many changes cannot be told, because their kind, size or clusters were not"
                            + " recorded: those of an earlier release, and the size of those made while nothing decided"
                            + " about changes. They are not in held.")
            int untold,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "How many more would have waited because they change approvals themselves: those wait as"
                                    + " soon as there is a policy, whatever it covers. They are not in held or days.")
            int alwaysHeld,

            @Schema(requiredMode = REQUIRED) List<ActivityDayView> days,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Up to five of those it would have held, the latest first, that the caller may read.")
            List<TriedExampleView> examples) {}

    public record PolicyTrialsView(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "From when on changes are counted: 30 days ago, or later when the records start later"
                            + " or there were more than 5,000 changes.")
            Instant since,

            @Schema(requiredMode = REQUIRED, description = "Whether there were more than the 5,000 that are counted.")
            boolean limited,

            @Schema(requiredMode = REQUIRED, description = "How many changes people asked for since then.")
            int changes,

            @Schema(requiredMode = REQUIRED, description = "What each policy would have held, in the order sent.")
            List<TriedPolicyView> policies) {

        static PolicyTrialsView of(PolicyActivity.Trials trials) {
            return new PolicyTrialsView(
                    trials.since(),
                    trials.limited(),
                    trials.changes(),
                    trials.policies().stream()
                            .map(tried -> new TriedPolicyView(
                                    tried.held(),
                                    tried.untold(),
                                    tried.alwaysHeld(),
                                    ActivityDayView.of(tried.days()),
                                    tried.examples().stream()
                                            .map(e -> new TriedExampleView(e.id(), e.summary(), e.at(), e.username()))
                                            .toList()))
                            .toList());
        }
    }

    /** A change of a policy that waits for a second person. */
    public record PendingPolicyChangeView(
            @Schema(requiredMode = REQUIRED, description = "The held operation.")
            UUID requestId,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {
                        "approval-policy.create",
                        "approval-policy.update",
                        "approval-policy.delete",
                        "approval-policy.import"
                    })
            String type,

            @Schema(nullable = true, description = "The policy it changes; null for a new one and for an import.")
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
