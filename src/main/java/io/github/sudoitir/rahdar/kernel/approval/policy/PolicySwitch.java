package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions;
import io.github.sudoitir.rahdar.kernel.approval.ApprovalProblems;
import io.github.sudoitir.rahdar.kernel.approval.BreakGlass;
import io.github.sudoitir.rahdar.kernel.approval.policy.HandOverStore.HandOver;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.Armed;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalSwitch;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationQueries;
import io.github.sudoitir.rahdar.kernel.plugin.PluginStatusChanged;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The moment the built-in policies take over from a plugin (ADR-0299). What the plugin handed over becomes part of the
 * policies in the transaction that disables it, so there is one moment at which both change. {@link
 * ApprovalProviderRegistry#armed()} asks for the plugin first and for the policies in a later statement: whoever sees the
 * plugin gone sees the policies that came with it.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PolicySwitch implements ApprovalSwitch {

    private final HandOverStore store;
    private final ApprovalPolicyStore policies;
    private final PolicyValidator validator;
    private final PolicySafeguards safeguards;
    private final HandOverGrants grants;
    private final ApprovalProviderRegistry providers;
    private final HeldOperationQueries requests;
    private final ApproverHeadcount approvers;
    private final BreakGlass breakGlass;
    private final AuditService audit;
    private final AuditedChange changes;

    /** What decides afterwards, and what is wrong with it. */
    private record Afterwards(List<PolicyVersion> policies, List<NotTaken> notTaken, List<Obstacle> obstacles) {}

    @Override
    public Optional<Outlook> outlook(Set<String> leaving) {
        return leavingProvider(leaving).map(plugin -> {
            Optional<HandOver> handOver = handOver(plugin);
            Afterwards afterwards = afterwards(handOver);
            return new Outlook(
                    plugin.id(),
                    providers.enforcing(plugin),
                    afterwards.policies().stream().map(PolicySwitch::takingOver).toList(),
                    afterwards.notTaken(),
                    handOver.map(h -> grants.plan(h.approverPermission(), h.managePermission())
                                    .give())
                            .orElse(List.of()),
                    requests.waitingFor(plugin.id()),
                    afterwards.obstacles(),
                    handOver.map(HandOver::stagedAt).orElse(null),
                    handOver.map(HandOver::stagedBy).orElse(null));
        });
    }

    @Override
    public void requireReady(Set<String> leaving, boolean acceptUnheld) {
        Optional<Armed> plugin;
        try {
            plugin = leavingProvider(leaving);
        } catch (ApprovalUnavailableException e) {
            if (breakGlass.active()) {
                return;
            }
            throw e;
        }
        plugin.ifPresent(leaves -> requireReady(leaves, acceptUnheld));
    }

    @Override
    public void requireReadyNow(String pluginId, boolean acceptUnheld) {
        approvers.holdStill();
        // First, so that whoever got the plugin's permission since the hand-over counts.
        leavingProvider(Set.of(pluginId)).flatMap(this::handOver).ifPresent(this::syncGrants);
        requireReady(Set.of(pluginId), acceptUnheld);
    }

    private void requireReady(Armed plugin, boolean acceptUnheld) {
        Afterwards afterwards = afterwards(handOver(plugin));
        if (!breakGlass.active() && !afterwards.obstacles().isEmpty()) {
            throw new ConflictException(
                    afterwards.obstacles().getFirst().type(),
                    "The plugin \"" + plugin.id() + "\" still decides about approvals. "
                            + afterwards.obstacles().stream()
                                    .map(Obstacle::detail)
                                    .collect(Collectors.joining(" ")));
        }
        if (acceptUnheld) {
            return;
        }
        if (!afterwards.notTaken().isEmpty()) {
            throw unconfirmed("These policies of the plugin \"" + plugin.id() + "\" could not be taken over, so what they"
                    + " hold would run without them: "
                    + afterwards.notTaken().stream()
                            .map(left -> "\"" + (left.name() == null ? left.id() : left.name()) + "\"")
                            .collect(Collectors.joining(", "))
                    + ".");
        }
        if (afterwards.policies().isEmpty() && providers.enforcing(plugin)) {
            throw unconfirmed("Without the plugin \"" + plugin.id() + "\" no change needs a second person any more: it"
                    + " handed no policy over.");
        }
    }

    private static ConflictException unconfirmed(String what) {
        return new ConflictException(
                ApprovalProblems.APPROVAL_UNHELD_UNCONFIRMED, what + " Send acceptUnheld=true to accept that.");
    }

    // ---- what decides afterwards -----------------------------------------------------------------------

    private Optional<Armed> leavingProvider(Set<String> leaving) {
        return providers.armed().filter(armed -> !armed.builtIn() && leaving.contains(armed.id()));
    }

    private Optional<HandOver> handOver(Armed plugin) {
        return store.current().filter(handOver -> handOver.pluginId().equals(plugin.id()));
    }

    private Afterwards afterwards(Optional<HandOver> handOver) {
        Map<UUID, Map<Integer, PolicyVersion>> here = new LinkedHashMap<>();
        Map<UUID, PolicyVersion> newest = new LinkedHashMap<>();
        for (PolicyVersion version : policies.all()) {
            here.computeIfAbsent(version.policyId(), _ -> new LinkedHashMap<>()).put(version.version(), version);
            newest.put(version.policyId(), version);
        }
        List<Obstacle> obstacles = new ArrayList<>();
        List<PolicyVersion> staged = handOver.isPresent() ? store.versions() : List.of();
        for (PolicyVersion version : staged) {
            PolicyVersion known = here.getOrDefault(version.policyId(), Map.of()).get(version.version());
            if (known != null && !PolicyTransfer.sameContent(known, version)) {
                obstacles.add(invalid(
                        version,
                        "it was changed here after it was handed over. Withdraw the hand-over and hand over again."));
            }
            newest.merge(version.policyId(), version, (a, b) -> b.version() > a.version() ? b : a);
        }
        List<PolicyVersion> current = newest.values().stream()
                .filter(version -> !version.deleted())
                .sorted(Comparator.comparing(
                                (PolicyVersion version) -> version.policy().name(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(version -> version.policyId().toString()))
                .toList();
        if (!current.isEmpty()) {
            safeguards.olderRelease().ifPresent(e -> obstacles.add(new Obstacle(e.type(), e.getMessage())));
            if (handOver.filter(this::bringsApprovers).isEmpty()) {
                safeguards.tooFewApprovers().ifPresent(e -> obstacles.add(new Obstacle(e.type(), e.getMessage())));
            }
            check(current, staged, obstacles);
        }
        return new Afterwards(
                current,
                handOver.stream()
                        .flatMap(h -> h.leftOut().stream())
                        .map(left -> new NotTaken(left.id(), left.name(), left.reason()))
                        .toList(),
                List.copyOf(obstacles));
    }

    private void check(List<PolicyVersion> current, List<PolicyVersion> staged, List<Obstacle> obstacles) {
        for (PolicyVersion policy : current) {
            safeguards
                    .secondFactorMissing(policy.policy())
                    .ifPresent(violation -> obstacles.add(invalid(policy, violation.message())));
            if (staged.contains(policy)) {
                List<PolicyVersion> others = current.stream()
                        .filter(other -> !other.policyId().equals(policy.policyId()))
                        .toList();
                // Its types were known when it was handed over. The plugin one of them belongs to may be stopped since.
                validator
                        .validate(policy.policy(), others, policy.policy())
                        .forEach(violation -> obstacles.add(invalid(policy, violation.message())));
            }
        }
    }

    /** Whether roles still get the permission to approve at the switch, so that counting now would say too few. */
    private boolean bringsApprovers(HandOver handOver) {
        return grants.plan(handOver.approverPermission(), handOver.managePermission()).give().stream()
                .anyMatch(grant -> ApprovalPermissions.DECIDE.equals(grant.permission()));
    }

    private void syncGrants(HandOver handOver) {
        grants.apply(grants.plan(handOver.approverPermission(), handOver.managePermission()));
    }

    private static Obstacle invalid(PolicyVersion policy, String why) {
        return new Obstacle(
                ApprovalProblems.APPROVAL_HAND_OVER_REFUSED,
                "The policy \"" + policy.policy().name() + "\" cannot take over: " + why);
    }

    private static TakingOver takingOver(PolicyVersion version) {
        return new TakingOver(
                version.policyId(),
                version.policy().name(),
                version.version(),
                PolicyRows.sentence(version.policy()));
    }

    // ---- the switch ------------------------------------------------------------------------------------

    /** Inside the transaction that disables or uninstalls the plugin: what it handed over decides from its commit on. */
    @EventListener
    void onPluginStatusChanged(PluginStatusChanged changed) {
        if (changed.to().desiredActive()) {
            return;
        }
        store.current()
                .filter(handOver -> handOver.pluginId().equals(changed.pluginId()))
                .ifPresent(handOver -> {
                    approvers.holdStill();
                    takeOver(handOver);
                });
    }

    /**
     * With the {@code approval-ungated-replicas} job: an instance of an older release that disabled the plugin did not
     * know that something waits. Its policies take over here, late.
     */
    public void settle() {
        Optional<HandOver> waiting = store.current().filter(this::isOver);
        if (waiting.isEmpty()) {
            return;
        }
        AuditEvent event = audit.begin(
                Actor.ofSystem(),
                "TAKE_OVER_APPROVAL_POLICIES",
                "PLUGIN",
                waiting.get().pluginId(),
                null,
                null,
                Map.of("late", true),
                false);
        changes.run(
                event,
                () -> {
                    approvers.holdStill();
                    return store.current().filter(this::isOver).map(this::takeOver).orElse(0);
                },
                moved -> moved);
    }

    private boolean isOver(HandOver handOver) {
        return providers
                .armed()
                .filter(armed -> armed.id().equals(handOver.pluginId()))
                .isEmpty();
    }

    /** In the caller's transaction, under the lock of access changes. */
    private int takeOver(HandOver handOver) {
        syncGrants(handOver);
        int moved = store.takeOver();
        store.clear();
        log.warn(
                "approval-policies take over from plugin={} versions={} policies={}",
                handOver.pluginId(),
                moved,
                policies.current().size());
        return moved;
    }
}
