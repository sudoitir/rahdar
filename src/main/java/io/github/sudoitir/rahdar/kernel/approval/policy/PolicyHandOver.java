package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalProblems;
import io.github.sudoitir.rahdar.kernel.approval.policy.HandOverStore.HandOver;
import io.github.sudoitir.rahdar.kernel.approval.policy.HandOverStore.LeftOut;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyTransfer.Offer;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Policies;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.Result;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RouteResult;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.SwitchObstacle;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes.Described;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.Armed;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Takes the policies of the plugin that decides now, and the notification routes that come with them, from the plugin
 * itself or from a file, and keeps them until it is disabled (ADR-0301). It is audited and not gated: it changes nothing
 * about what is held, and a provider that denies everything would deny it too. What it leads to is held for a second
 * person, and that request shows each policy.
 */
@Component
@RequiredArgsConstructor
class PolicyHandOver {

    static final String STAGE = "STAGE_APPROVAL_POLICIES";
    static final String WITHDRAW = "WITHDRAW_APPROVAL_POLICIES";

    private static final String TARGET_TYPE = "PLUGIN";

    private final HandOverStore store;
    private final ApprovalPolicyStore policies;
    private final PolicyValidator validator;
    private final HandOverGrants grants;
    private final HandedOverRoutes routes;
    private final PolicySwitch policySwitch;
    private final ApprovalProviderRegistry providers;
    private final ApproverHeadcount approvers;
    private final AuditService audit;
    private final AuditedChange changes;
    private final ActorResolver actors;
    private final Clock clock;

    /** Where the policies come from, for the audit log. */
    enum Source {
        PLUGIN,
        FILE
    }

    /** Everything one hand-over would change, worked out before anything is written. */
    private record Work(
            Armed plugin,
            String managePermission,
            PolicyTransfer.Plan plan,
            HandOverGrants.Change grants,
            Optional<HandOver> before,
            List<LeftOut> leftOut,
            boolean leaveOutInvalid,
            List<RouteResult> noticeRoutes) {

        boolean refused() {
            return !leaveOutInvalid && !plan.leftOut().isEmpty();
        }

        /** The first hand-over always changes something: that there was one is what the switch asks for. */
        boolean changesNothing() {
            return before.isPresent()
                    && plan.added().isEmpty()
                    && grants.isEmpty()
                    && !HandedOverRoutes.change(noticeRoutes)
                    && before.map(HandOver::managePermission).equals(Optional.ofNullable(managePermission))
                    && leftOut.equals(before.get().leftOut());
        }
    }

    /** With what is in the way of the switch, from where whoever disables the plugin gets it too. */
    private Result result(Work work, boolean stored) {
        PolicySwitch.Standing standing = policySwitch.standing(work.plugin());
        return new Result(
                stored,
                work.plan().results(),
                work.grants().give(),
                standing.given(),
                work.noticeRoutes(),
                standing.obstacles().stream()
                        .map(obstacle ->
                                new SwitchObstacle(obstacle.type().slug(), obstacle.detail()))
                        .toList());
    }

    Result preview(String pluginId, Policies offered) {
        return result(work(pluginId, offered), false);
    }

    Result stage(String pluginId, Policies offered, Source source) {
        Work first = work(pluginId, offered);
        if (first.refused()) {
            return result(first, false);
        }
        if (first.changesNothing()) {
            return result(first, true);
        }
        AuditEvent event = audit.begin(actor(), STAGE, TARGET_TYPE, pluginId, null, null, params(first, source), false);
        Work done = changes.run(
                event,
                () -> {
                    approvers.holdStill();
                    Work now = work(pluginId, offered);
                    if (now.refused()) {
                        throw refusal(now.plan());
                    }
                    write(now, offered);
                    return now;
                },
                work -> work.plan().added().size());
        // Once it is stored: a read that fails here must not undo it.
        return result(done, true);
    }

    /** Whether {@link #stage} would change what a role holds, giving or taking. */
    boolean changesRoles(String pluginId, Policies offered) {
        return work(pluginId, offered).grants().changesRoles();
    }

    /** Whether {@link #withdraw} would take a permission from a role. */
    boolean withdrawingChangesRoles() {
        return !store.grants().isEmpty();
    }

    /** Forgets what waits, and takes back what the roles got for it. Whether there was anything. */
    boolean withdraw(String pluginId) {
        Optional<HandOver> waiting = store.current();
        if (waiting.isEmpty()) {
            return false;
        }
        AuditEvent event =
                audit.begin(actor(), WITHDRAW, TARGET_TYPE, pluginId, null, null, withdrawn(waiting.get()), false);
        changes.run(event, () -> {
            approvers.holdStill();
            requireDeciding(pluginId);
            grants.takeBack(store.grants());
            routes.withdraw(pluginId);
            store.clear();
            return true;
        });
        return true;
    }

    /** Whose hand-over is forgotten and what was in it, which is written down nowhere else afterwards. */
    private Map<String, Object> withdrawn(HandOver handOver) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("stagedBy", handOver.stagedBy());
        params.put("stagedAt", handOver.stagedAt().toString());
        params.put(
                "policies",
                PolicyTransfer.newest(store.versions()).values().stream()
                        .map(version -> version.policy().name() + " (" + version.version() + ")")
                        .toList());
        params.put(
                "revoked",
                grants.described(store.grants()).stream()
                        .map(PolicyHandOver::granted)
                        .toList());
        params.put(
                "noticeRoutes",
                routes.startingWithout(handOver.pluginId()).stream()
                        .filter(Described::waits)
                        .map(route -> route.channel() + ": " + route.says())
                        .toList());
        return params;
    }

    static ConflictException refusal(PolicyTransfer.Plan plan) {
        return new ConflictException(
                ApprovalProblems.APPROVAL_HAND_OVER_REFUSED,
                "Nothing was stored, because not every policy can be taken. " + plan.problems());
    }

    private Work work(String pluginId, Policies offered) {
        Armed plugin = requireDeciding(pluginId);
        Optional<HandOver> before = store.current();
        if (before.filter(handOver -> !handOver.pluginId().equals(pluginId)).isPresent()) {
            throw new ConflictException(
                    ApprovalProblems.APPROVAL_HAND_OVER_REFUSED,
                    "What the plugin \"" + before.get().pluginId() + "\" handed over still waits to take effect. Try"
                            + " again in a minute.");
        }
        String manage = offered.managePermission() == null
                ? before.map(HandOver::managePermission).orElse(null)
                : requireOwn(plugin, offered.managePermission());
        List<Offer> offers =
                PolicyTransfer.read(offered.policies(), offered.operationTypes(), validator, clock.instant());
        List<PolicyVersion> staged = store.versions();
        List<PolicyVersion> here = new ArrayList<>(policies.all());
        here.addAll(staged);
        PolicyTransfer.Plan plan = PolicyTransfer.plan(offers, here, validator);
        PolicyTransfer.requireWithinLimits(
                Stream.concat(staged.stream(), plan.added().stream())
                        .map(PolicyVersion::policyId)
                        .distinct()
                        .count(),
                (long) staged.size() + plan.added().size());
        return new Work(
                plugin,
                manage,
                plan,
                grants.plan(plugin.approverPermission(), manage),
                before,
                leftOut(before, offers, plan),
                offered.leaveOutInvalid(),
                routes.plan(pluginId, offered.noticeRoutes()));
    }

    /** The plugin's policies in force that are not here, from this call and from earlier ones it says nothing about. */
    private static List<LeftOut> leftOut(Optional<HandOver> before, List<Offer> offers, PolicyTransfer.Plan plan) {
        Set<UUID> offered =
                offers.stream().map(Offer::id).filter(Objects::nonNull).collect(Collectors.toSet());
        // One that cannot be read might be in force; one whose newest version is a deletion holds nothing.
        Set<UUID> holdNothing = offers.stream()
                .filter(offer -> !offer.versions().isEmpty() && !offer.inForce())
                .map(Offer::id)
                .collect(Collectors.toSet());
        return Stream.concat(
                        before.stream()
                                .flatMap(handOver -> handOver.leftOut().stream())
                                .filter(left -> left.id() == null || !offered.contains(left.id())),
                        plan.leftOut().stream()
                                .filter(result -> !holdNothing.contains(result.id()))
                                .map(result -> new LeftOut(result.id(), result.name(), result.reason())))
                .distinct()
                .toList();
    }

    private void write(Work work, Policies offered) {
        work.plan().added().forEach(store::add);
        grants.apply(work.grants());
        routes.take(work.plugin().id(), offered.noticeRoutes(), actor().username());
        store.save(new HandOver(
                clock.instant().truncatedTo(ChronoUnit.MICROS),
                work.plugin().id(),
                actor().username(),
                work.plugin().approverPermission(),
                work.managePermission(),
                work.leftOut()));
    }

    /** Only the plugin that decides now has something to hand over, and only while it does. */
    private Armed requireDeciding(String pluginId) {
        return providers
                .armed()
                .filter(armed -> !armed.builtIn() && armed.id().equals(pluginId))
                .orElseThrow(() -> new ConflictException(
                        ApprovalProblems.APPROVAL_HAND_OVER_REFUSED,
                        "The plugin \"" + pluginId
                                + "\" is not the enabled approval provider, so it has nothing to hand" + " over."));
    }

    /**
     * The permission whose holders get to manage policies. Any other one, such as one of the product's own, would give that
     * to people who never had it.
     */
    private String requireOwn(Armed plugin, String permission) {
        if (!permission.startsWith(plugin.id() + ":")
                || permission.equals(plugin.approverPermission())
                || !providers.declaresGlobalPermission(plugin.id(), permission)) {
            throw new IllegalArgumentException("managePermission must be a permission that the plugin \"" + plugin.id()
                    + "\" declares for the whole installation, and not the one of its approvers.");
        }
        return permission;
    }

    private static Map<String, Object> params(Work work, Source source) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("source", source.name().toLowerCase(Locale.ROOT));
        params.put("policies", work.plan().results().size());
        params.put("versions", work.plan().added().size());
        params.put(
                "leftOut",
                work.plan().leftOut().stream()
                        .map(result -> String.valueOf(result.name() == null ? result.id() : result.name()))
                        .toList());
        params.put(
                "granted",
                work.grants().give().stream().map(PolicyHandOver::granted).toList());
        params.put("revoked", work.grants().takeBack().size());
        params.put(
                "noticeRoutes",
                work.noticeRoutes().stream()
                        .map(route -> (route.channel() == null ? route.channelId() : route.channel()) + ": "
                                + route.outcome())
                        .toList());
        return params;
    }

    static String granted(RoleGrant grant) {
        return grant.role() + ": " + grant.permission();
    }

    /** A plugin's own job has nobody signed in. */
    private Actor actor() {
        Actor actor = actors.resolve();
        return actor.userId() == null ? actors.system() : actor;
    }
}
