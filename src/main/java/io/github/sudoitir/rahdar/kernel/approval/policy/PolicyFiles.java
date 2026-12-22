package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalProblems;
import io.github.sudoitir.rahdar.kernel.approval.HeldMaintenance;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyTransfer.Plan;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.NoticeRoute;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Policies;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.PolicyResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Result;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteOutcome;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.Armed;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Approval policies out to a file and in from one, with their ids, versions, authors and times (ADR-0301). While a plugin
 * decides, an import waits like what the plugin hands over itself, for an installation whose plugin cannot do that. With
 * no plugin it is a change of policies like any other: it has to meet what a first policy has to, and once there is a
 * policy it waits for a second person.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PolicyFiles {

    private static final String MAY_MANAGE =
            "@perm.can(T(io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions).MANAGE)";

    private final ApprovalPolicyStore store;
    private final PolicyValidator validator;
    private final PolicyHandOver handOver;
    private final HandedOverRoutes routes;
    private final PolicySafeguards safeguards;
    private final OperationGate gate;
    private final ApprovalProviderRegistry providers;
    private final ApproverHeadcount approvers;
    private final HeldMaintenance requests;
    private final PermissionResolver permissions;
    private final AuditService audit;
    private final AuditedChange changes;
    private final ActorResolver actors;
    private final Clock clock;

    /**
     * @param staged whether the policies wait for the plugin that decides now to be disabled
     * @param stored false for a dry run
     * @param noticeRoutes what happens to each notification route of the file; empty when it says nothing about them
     */
    public record Imported(
            boolean staged,
            boolean stored,
            List<PolicyResult> policies,
            List<RoleGrant> grants,
            List<RouteResult> noticeRoutes) {}

    /**
     * @param versions the versions that are added, oldest first within a policy
     * @param before the newest version of each of these policies that whoever asked was looking at, 0 for a new one
     * @param first whether there is no policy yet, so that these turn approvals on
     * @param noticeRoutes the notification routes that are added, for channels that have none
     */
    public record PolicyImportParams(
            List<PolicyVersion> versions, List<SeenVersion> before, boolean first, List<NoticeRoute> noticeRoutes) {}

    public record SeenVersion(UUID policyId, int version) {}

    /** What an import is pinned to. */
    private record Standing(List<SeenVersion> newest, boolean none) {}

    /**
     * Every version of every policy, the deleted ones included, and every notification route. What a plugin handed over and
     * still waits is not in it.
     */
    @PreAuthorize(MAY_MANAGE)
    public ApprovalPolicyFile export() {
        return ApprovalPolicyFile.of(store.all(), routes.all(), clock.instant());
    }

    /**
     * @param managePermission of the plugin that decides now; its holders get to manage policies here. Not used without one
     * @param leaveOutInvalid take the other policies when one cannot be taken
     */
    @PreAuthorize(MAY_MANAGE)
    public Imported importPolicies(
            ApprovalPolicyFile file,
            Map<String, String> operationTypes,
            String managePermission,
            boolean leaveOutInvalid,
            boolean dryRun) {
        requireNoNull(operationTypes);
        Policies offered = new Policies(
                file.read(), operationTypes, managePermission, leaveOutInvalid, file.readRoutes());
        Optional<String> plugin =
                providers.armed().filter(armed -> !armed.builtIn()).map(Armed::id);
        if (plugin.isPresent()) {
            return stage(plugin.get(), offered, dryRun);
        }
        Plan plan = PolicyTransfer.plan(
                PolicyTransfer.read(offered.policies(), offered.operationTypes(), validator, clock.instant()),
                store.all(),
                validator);
        List<RouteResult> told = routes.plan(null, offered.noticeRoutes());
        boolean refused = !leaveOutInvalid && !plan.leftOut().isEmpty();
        if (dryRun) {
            return new Imported(false, false, plan.results(), List.of(), told);
        }
        if (refused) {
            throw PolicyHandOver.refusal(plan);
        }
        List<NoticeRoute> newRoutes = HandedOverRoutes.added(offered.noticeRoutes(), told);
        if (!newRoutes.isEmpty()) {
            routes.requireMayChange();
        }
        if (!plan.added().isEmpty()) {
            requireUsable(plan);
        }
        if (!plan.added().isEmpty() || !newRoutes.isEmpty()) {
            gatedImport(params(plan, newRoutes));
        }
        return new Imported(false, true, plan.results(), List.of(), told);
    }

    /** Forgets what waits for the plugin that decides now, and takes back what roles got for it. */
    @PreAuthorize(MAY_MANAGE)
    public void withdraw() {
        String plugin = providers
                .armed()
                .filter(armed -> !armed.builtIn())
                .map(Armed::id)
                .orElseThrow(PolicyFiles::nothingWaits);
        if (handOver.withdrawingChangesRoles() && !permissions.can(Permissions.USER_ADMIN)) {
            throw new AccessDeniedException("This takes permissions from roles, which needs " + Permissions.USER_ADMIN);
        }
        if (!handOver.withdraw(plugin)) {
            throw nothingWaits();
        }
    }

    private static void requireNoNull(Map<String, String> operationTypes) {
        if (operationTypes != null
                && operationTypes.entrySet().stream()
                        .anyMatch(entry -> entry.getKey() == null || entry.getValue() == null)) {
            throw new PolicyInvalidException(List.of(new PolicyViolation(
                    "operationTypes", "Every entry needs the type in the file and the type here.")));
        }
    }

    private static NotFoundException nothingWaits() {
        return new NotFoundException("No policies wait to take over from a plugin.");
    }

    /**
     * It changes what roles hold, which is for whoever administers users to do, and what channels are told, which is for
     * whoever manages those.
     */
    private Imported stage(String plugin, Policies offered, boolean dryRun) {
        Result preview = handOver.preview(plugin, offered);
        if (!dryRun) {
            if (HandedOverRoutes.change(preview.noticeRoutes())) {
                routes.requireMayChange();
            }
            if (handOver.changesRoles(plugin, offered) && !permissions.can(Permissions.USER_ADMIN)) {
                throw new AccessDeniedException("This changes what roles hold, which needs " + Permissions.USER_ADMIN);
            }
            Result result = handOver.stage(plugin, offered, PolicyHandOver.Source.FILE);
            if (!result.stored()) {
                throw new ConflictException(
                        ApprovalProblems.APPROVAL_HAND_OVER_REFUSED,
                        "Nothing was stored, because not every policy can be taken. "
                                + new Plan(result.policies(), List.of(), Map.of()).problems());
            }
            return new Imported(true, true, result.policies(), result.grants(), result.noticeRoutes());
        }
        return new Imported(true, false, preview.policies(), preview.grants(), preview.noticeRoutes());
    }

    // ---- without a plugin ------------------------------------------------------------------------------

    @PreAuthorize(MAY_MANAGE)
    public String stateNow(PolicyImportParams p) {
        return SeenState.key(standing(p.versions(), store.all()));
    }

    /** Runs an approved import as its requester. */
    @PreAuthorize(MAY_MANAGE)
    public void replay(PolicyImportParams p) {
        gatedImport(p);
    }

    @Gated(ApprovalPolicies.IMPORT)
    private void gatedImport(PolicyImportParams p) {
        gate.run(Operation.of(p), () -> {
            AuditEvent event = audit.begin(
                    actors.resolve(),
                    "IMPORT_APPROVAL_POLICIES",
                    "APPROVAL_POLICY",
                    null,
                    null,
                    null,
                    Map.of(
                            "policies",
                            p.before().size(),
                            "versions",
                            p.versions().size(),
                            "first",
                            p.first(),
                            "noticeRoutes",
                            p.noticeRoutes().size()),
                    false);
            return changes.run(event, () -> write(p), written -> written);
        });
    }

    private int write(PolicyImportParams p) {
        approvers.holdStill();
        providers.armed().filter(armed -> !armed.builtIn()).map(Armed::id).ifPresent(plugin -> {
            throw new ConflictException(
                    ApprovalProblems.APPROVAL_PROVIDER_DECIDES,
                    "The plugin \"" + plugin
                            + "\" decides now. Import again, and the policies wait until it is disabled.");
        });
        List<PolicyVersion> all = store.all();
        SeenState.requireSame(new Standing(p.before(), p.first()), standing(p.versions(), all));
        Plan plan = PolicyTransfer.plan(PolicyTransfer.again(p.versions()), all, validator);
        if (!plan.leftOut().isEmpty()) {
            throw PolicyHandOver.refusal(plan);
        }
        if (!plan.added().isEmpty()) {
            requireUsable(plan);
        }
        if (p.first()) {
            // One that was being held while the last policy was deleted could otherwise repeat its change now.
            requests.cancelBuiltIn(ApprovalPolicies.LEFT_OVER);
            log.info("approval-policies on: policies were imported");
        }
        plan.added().forEach(store::insert);
        addRoutes(p.noticeRoutes());
        return plan.added().size() + p.noticeRoutes().size();
    }

    /** All of them or nothing at all: what is approved is what each channel is told from now on. */
    private void addRoutes(List<NoticeRoute> added) {
        if (added.isEmpty()) {
            return;
        }
        routes.requireMayChange();
        List<RouteResult> taken = routes.take(null, added, actors.resolve().username());
        if (!taken.stream().allMatch(result -> result.outcome() == RouteOutcome.NEW)) {
            throw new StalePreviewException(
                    "What a notification channel is told was changed in the meantime, so nothing was imported. Look at it"
                            + " again.");
        }
    }

    /** What a policy that is created has to meet, for all of them together. */
    private void requireUsable(Plan plan) {
        if (plan.current().isEmpty()) {
            throw new ConflictException(
                    ApprovalProblems.APPROVAL_HAND_OVER_REFUSED,
                    "No policy would be in force afterwards. To turn approvals off, delete the last policy instead.");
        }
        safeguards.tooFewApprovers().ifPresent(problem -> {
            throw problem;
        });
        List<PolicyViolation> violations = plan.newlyInForce().stream()
                .flatMap(policy -> safeguards.secondFactorMissing(policy.policy()).stream()
                        .map(violation -> new PolicyViolation(
                                violation.field(), "\"" + policy.policy().name() + "\": " + violation.message())))
                .toList();
        if (!violations.isEmpty()) {
            throw new PolicyInvalidException(violations);
        }
        if (!store.any()) {
            safeguards.olderRelease().ifPresent(problem -> {
                throw problem;
            });
        }
    }

    private PolicyImportParams params(Plan plan, List<NoticeRoute> newRoutes) {
        Standing standing = standing(plan.added(), store.all());
        return new PolicyImportParams(plan.added(), standing.newest(), standing.none(), newRoutes);
    }

    private static Standing standing(List<PolicyVersion> versions, List<PolicyVersion> all) {
        Map<UUID, PolicyVersion> newest = PolicyTransfer.newest(all);
        return new Standing(
                versions.stream()
                        .map(PolicyVersion::policyId)
                        .distinct()
                        .map(id -> new SeenVersion(
                                id, newest.containsKey(id) ? newest.get(id).version() : 0))
                        .toList(),
                // Routes alone turn nothing on.
                !versions.isEmpty() && newest.values().stream().allMatch(PolicyVersion::deleted));
    }

    /** What an import changes, policy by policy, for whoever approves it. */
    @PreAuthorize(MAY_MANAGE)
    public List<DisplayRow> rows(PolicyImportParams p) {
        Map<UUID, PolicyVersion> before = PolicyTransfer.newest(store.all());
        List<DisplayRow> rows = new ArrayList<>();
        if (p.first()) {
            rows.add(new DisplayRow("Approvals", "off", "on"));
        }
        PolicyTransfer.newest(p.versions()).forEach((id, version) -> {
            PolicyVersion now = before.get(id);
            boolean decides = now == null || now.version() < version.version();
            rows.add(new DisplayRow(
                    "Policy \"" + version.policy().name() + "\"", said(now), decides ? said(version) : said(now)));
        });
        if (!p.versions().isEmpty()) {
            rows.add(DisplayRow.of(
                    "Versions added, with the authors and times the file names",
                    String.valueOf(p.versions().size())));
        }
        p.noticeRoutes().stream()
                .map(routes::describe)
                .forEach(route -> rows.add(
                        new DisplayRow("Approval requests told to " + route.channel(), null, route.says())));
        return rows;
    }

    private static String said(PolicyVersion version) {
        return version == null || version.deleted() ? null : PolicyRows.sentence(version.policy());
    }
}
