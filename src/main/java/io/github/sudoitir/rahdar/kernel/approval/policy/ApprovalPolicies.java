package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions;
import io.github.sudoitir.rahdar.kernel.approval.ApprovalProblems;
import io.github.sudoitir.rahdar.kernel.approval.HeldMaintenance;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.Cursor;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.Armed;
import io.github.sudoitir.rahdar.kernel.gate.ApproverPool;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationQueries;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry.Replica;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.SecondFactors;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Rahdar's own approval policies: which changes need a second person (ADR-0297). Every change of them could weaken the
 * gate, so once there is a policy it waits for a second person itself. It is checked when it is asked for, and again
 * under the lock that access changes take, so that no two changes together can leave too few people to approve.
 *
 * <p>The first policy turns approvals on and deleting the last one turns them off. Both are part of what is asked for,
 * so a change that would do either only because of what happened in the meantime is refused.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ApprovalPolicies {

    static final String CREATE = "approval-policy.create";
    static final String UPDATE = "approval-policy.update";
    static final String DELETE = "approval-policy.delete";

    static final String TURNED_OFF =
            "The last approval policy was deleted, so this request was cancelled. Make the change"
                    + " again if it is still needed.";
    static final String LEFT_OVER =
            "Approvals were off and were turned on again, so this earlier request was cancelled. Make the change again.";

    static final Set<Trait> TRAITS = Set.of(Trait.GATE_INTEGRITY, Trait.ACCESS_CONTROL);

    private static final String TARGET_TYPE = "APPROVAL_POLICY";
    private static final String MAY_MANAGE =
            "@perm.can(T(io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions).MANAGE)";

    private final ApprovalPolicyStore store;
    private final PolicyValidator validator;
    private final OperationGate gate;
    private final ApprovalProviderRegistry providers;
    private final UngatedReplicas ungated;
    private final ApproverHeadcount approvers;
    private final HeldMaintenance requests;
    private final HeldOperationQueries open;
    private final AuditService audit;
    private final AuditedChange changes;
    private final ActorResolver actors;

    /** Absent while password sign-in is switched off; then nobody can prove one here. */
    private final Optional<SecondFactors> factors;

    /** @param first whether there is no policy yet, so that this one turns approvals on */
    public record PolicyCreateParams(PolicyDraft policy, boolean first) {}

    /** @param baseVersion the version whoever asked was looking at */
    public record PolicyUpdateParams(UUID policyId, int baseVersion, PolicyDraft before, PolicyDraft policy) {}

    /** @param last whether there is no other policy, so that approvals are turned off */
    public record PolicyDeleteParams(UUID policyId, int baseVersion, PolicyDraft before, boolean last) {}

    /** What a change is pinned to. */
    private record Standing(UUID policyId, Integer version, boolean only) {}

    // ---- reading -------------------------------------------------------------------------------------

    /** The policies in force, by name. {@code after} is the id of the last one of the page before. */
    @PreAuthorize(MAY_MANAGE)
    public CursorPage<PolicyVersion> list(UUID after, int size) {
        List<PolicyVersion> all = store.current();
        int from = 0;
        if (after != null) {
            from = 1 + all.stream().map(PolicyVersion::policyId).toList().indexOf(after);
            if (from == 0) {
                throw new IllegalArgumentException("cursor names a policy that is gone; start from the first page.");
            }
        }
        int to = Math.min(from + size, all.size());
        List<PolicyVersion> page = all.subList(from, to);
        return CursorPage.of(
                page, size, to < all.size() ? page.getLast().policyId().toString() : null);
    }

    @PreAuthorize(MAY_MANAGE)
    public PolicyVersion get(UUID policyId) {
        return require(policyId);
    }

    /** Every version of a policy, newest first, also of one that was deleted. */
    @PreAuthorize(MAY_MANAGE)
    public CursorPage<PolicyVersion> versions(UUID policyId, Cursor before, int size) {
        int olderThan = before == null ? Integer.MAX_VALUE : Math.clamp(before.major(), 0, Integer.MAX_VALUE);
        List<PolicyVersion> found = store.versions(policyId, olderThan, size + 1);
        if (found.isEmpty() && before == null) {
            throw notFound(policyId);
        }
        if (found.size() <= size) {
            return CursorPage.of(found, size, null);
        }
        List<PolicyVersion> page = found.subList(0, size);
        return CursorPage.of(page, size, new Cursor(page.getLast().version(), 0).encode());
    }

    /** The changes of policies that wait for a second person, newest first. */
    @PreAuthorize(MAY_MANAGE)
    public List<HeldOperationView> pending() {
        return Stream.of(CREATE, UPDATE, DELETE)
                .flatMap(type -> open.openByType(type).stream())
                .sorted(Comparator.comparing(HeldOperationView::requestedAt).reversed())
                .toList();
    }

    // ---- asking for a change -------------------------------------------------------------------------

    @PreAuthorize(MAY_MANAGE)
    public PolicyVersion create(PolicyDraft policy) {
        return gatedCreate(planCreate(policy));
    }

    @PreAuthorize(MAY_MANAGE)
    public PolicyVersion update(UUID policyId, int baseVersion, PolicyDraft policy) {
        return gatedUpdate(planUpdate(policyId, baseVersion, policy));
    }

    @PreAuthorize(MAY_MANAGE)
    public void delete(UUID policyId, int baseVersion) {
        gatedDelete(planDelete(policyId, baseVersion));
    }

    /** What {@link #create} would do. */
    @PreAuthorize(MAY_MANAGE)
    public PolicyCreateParams planCreate(PolicyDraft policy) {
        List<PolicyVersion> current = store.current();
        requireCreatable(policy, current);
        return new PolicyCreateParams(policy, current.isEmpty());
    }

    /** What {@link #update} would do. */
    @PreAuthorize(MAY_MANAGE)
    public PolicyUpdateParams planUpdate(UUID policyId, int baseVersion, PolicyDraft policy) {
        PolicyDraft before = requireSeen(policyId, baseVersion).policy();
        requireChangeable(policyId, before, policy);
        return new PolicyUpdateParams(policyId, baseVersion, before, policy);
    }

    /** What {@link #delete} would do. */
    @PreAuthorize(MAY_MANAGE)
    public PolicyDeleteParams planDelete(UUID policyId, int baseVersion) {
        PolicyDraft before = requireSeen(policyId, baseVersion).policy();
        return new PolicyDeleteParams(policyId, baseVersion, before, isOnly(policyId));
    }

    // ---- for the gate --------------------------------------------------------------------------------

    @PreAuthorize(MAY_MANAGE)
    public String stateNow(PolicyCreateParams p) {
        return SeenState.key(new Standing(null, null, !store.any()));
    }

    @PreAuthorize(MAY_MANAGE)
    public String stateNow(PolicyUpdateParams p) {
        return SeenState.key(new Standing(p.policyId(), versionNow(p.policyId()), false));
    }

    @PreAuthorize(MAY_MANAGE)
    public String stateNow(PolicyDeleteParams p) {
        return SeenState.key(new Standing(p.policyId(), versionNow(p.policyId()), isOnly(p.policyId())));
    }

    /** Runs an approved change as its requester. */
    @PreAuthorize(MAY_MANAGE)
    public void replay(PolicyCreateParams p) {
        gatedCreate(p);
    }

    /** Runs an approved change as its requester. */
    @PreAuthorize(MAY_MANAGE)
    public void replay(PolicyUpdateParams p) {
        gatedUpdate(p);
    }

    /** Runs an approved change as its requester. */
    @PreAuthorize(MAY_MANAGE)
    public void replay(PolicyDeleteParams p) {
        gatedDelete(p);
    }

    // ---- the changes ---------------------------------------------------------------------------------

    @Gated(CREATE)
    private PolicyVersion gatedCreate(PolicyCreateParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("CREATE_APPROVAL_POLICY", p.policy(), Map.of("first", p.first()));
            return changes.run(event, () -> {
                approvers.holdStill();
                List<PolicyVersion> current = store.current();
                // The gate let the first one through because nothing was held. Another first one may have come before
                // it.
                SeenState.requireSame(new Standing(null, null, p.first()), new Standing(null, null, current.isEmpty()));
                requireCreatable(p.policy(), current);
                if (p.first()) {
                    // One that was being held while the last policy was deleted could otherwise repeat its change now.
                    requests.cancelBuiltIn(LEFT_OVER);
                    log.info("approval-policies on: the first policy was created");
                }
                return add(Ids.v7(), 1, false, p.policy());
            });
        });
    }

    @Gated(UPDATE)
    private PolicyVersion gatedUpdate(PolicyUpdateParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin(
                    "UPDATE_APPROVAL_POLICY",
                    p.policy(),
                    Map.of("policyId", p.policyId().toString(), "version", p.baseVersion() + 1));
            return changes.run(event, () -> {
                approvers.holdStill();
                PolicyVersion now = requireSeen(p.policyId(), p.baseVersion());
                requireChangeable(p.policyId(), now.policy(), p.policy());
                return add(p.policyId(), p.baseVersion() + 1, false, p.policy());
            });
        });
    }

    @Gated(DELETE)
    private void gatedDelete(PolicyDeleteParams p) {
        gate.run(Operation.of(p), () -> {
            AuditEvent event = begin(
                    "DELETE_APPROVAL_POLICY",
                    p.before(),
                    Map.of("policyId", p.policyId().toString(), "last", p.last()));
            return changes.run(event, () -> {
                approvers.holdStill();
                PolicyVersion now = requireSeen(p.policyId(), p.baseVersion());
                SeenState.requireSame(
                        new Standing(p.policyId(), p.baseVersion(), p.last()),
                        new Standing(p.policyId(), now.version(), isOnly(p.policyId())));
                PolicyVersion deleted = add(p.policyId(), p.baseVersion() + 1, true, now.policy());
                if (p.last()) {
                    int cancelled = requests.cancelBuiltIn(TURNED_OFF);
                    log.warn("approval-policies off: the last policy was deleted, cancelled={}", cancelled);
                }
                return deleted;
            });
        });
    }

    // ---- what has to hold ----------------------------------------------------------------------------

    private void requireCreatable(PolicyDraft policy, List<PolicyVersion> current) {
        providers.armed().filter(armed -> !armed.builtIn()).map(Armed::id).ifPresent(plugin -> {
            throw new ConflictException(
                    ApprovalProblems.APPROVAL_PROVIDER_DECIDES,
                    "The plugin \"" + plugin + "\" decides which changes need approval, so a policy created here would"
                            + " hold nothing. Change its policies, or disable it first.");
        });
        validator.require(policy, current, null);
        requireQuorum();
        requireSecondFactors(policy);
        if (current.isEmpty()) {
            List<Replica> older = ungated.live();
            if (!older.isEmpty()) {
                throw new ConflictException(
                        ApprovalProblems.APPROVAL_RELEASES_DIFFER,
                        "An older release still runs (" + releases(older) + ") and would run changes without approval."
                                + " Finish the upgrade, then create the policy.");
            }
        }
    }

    private void requireChangeable(UUID policyId, PolicyDraft before, PolicyDraft policy) {
        List<PolicyVersion> others = store.current().stream()
                .filter(other -> !other.policyId().equals(policyId))
                .toList();
        validator.require(policy, others, before);
        requireQuorum();
        requireSecondFactors(policy);
    }

    /** Counted by the permission: the pool of the armed provider is empty until there is a policy. */
    private void requireQuorum() {
        int holding = approvers.holding(ApprovalPermissions.DECIDE);
        if (holding < ApproverPool.QUORUM) {
            throw new ConflictException(
                    ApprovalProblems.APPROVER_QUORUM,
                    "A policy needs at least " + ApproverPool.QUORUM + " people who may approve, and "
                            + (holding == 1 ? "1 person" : holding + " people") + " may. Grant "
                            + ApprovalPermissions.DECIDE + " for the whole installation to more people first.");
        }
    }

    /**
     * A policy that covers changes of policies, or of whatever could weaken the gate, and asks for a second factor could
     * otherwise be neither changed nor deleted. The vote accepts only a factor proved to this installation.
     */
    private void requireSecondFactors(PolicyDraft policy) {
        if (!policy.mfaRequired() || !coversTheGate(policy)) {
            return;
        }
        long able = approvers.holders(ApprovalPermissions.DECIDE).stream()
                .filter(id -> factors.map(factor -> factor.canProve(id)).orElse(false))
                .count();
        if (able < ApproverPool.QUORUM) {
            throw new PolicyInvalidException(List.of(new PolicyViolation(
                    "mfaRequired",
                    "This policy also covers changes that could weaken approvals, such as deleting it, so at least "
                            + ApproverPool.QUORUM + " people who may approve need a second factor here, and " + able
                            + (able == 1 ? " has" : " have")
                            + " one. An account that uses single sign-on cannot have one.")));
        }
    }

    private static boolean coversTheGate(PolicyDraft policy) {
        PolicyVersion version = new PolicyVersion(null, 1, false, null, null, null, policy);
        return policy.traits().contains(Trait.GATE_INTEGRITY)
                || Stream.of(CREATE, UPDATE, DELETE)
                        .anyMatch(type -> PolicyMatcher.matches(
                                version,
                                type,
                                TRAITS,
                                List.of(OperationScope.GLOBAL),
                                new Effect(1, PolicyOperations.UNIT, "", null)));
    }

    private static String releases(List<Replica> replicas) {
        return replicas.stream()
                .map(replica -> replica.version() + " on " + replica.host())
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));
    }

    /** The policy, if it is still at the version whoever asked was looking at. */
    private PolicyVersion requireSeen(UUID policyId, int baseVersion) {
        PolicyVersion now = require(policyId);
        SeenState.requireSame(new Standing(policyId, baseVersion, false), new Standing(policyId, now.version(), false));
        return now;
    }

    private PolicyVersion require(UUID policyId) {
        return store.current(policyId).orElseThrow(() -> notFound(policyId));
    }

    private static NotFoundException notFound(UUID policyId) {
        return new NotFoundException("Approval policy", policyId);
    }

    private Integer versionNow(UUID policyId) {
        return store.current(policyId).map(PolicyVersion::version).orElse(null);
    }

    private boolean isOnly(UUID policyId) {
        return store.current().stream().allMatch(policy -> policy.policyId().equals(policyId));
    }

    private PolicyVersion add(UUID policyId, int version, boolean deleted, PolicyDraft policy) {
        Actor actor = actors.resolve();
        return store.add(policyId, version, deleted, policy, actor.userId(), actor.username());
    }

    private AuditEvent begin(String action, PolicyDraft policy, Map<String, Object> more) {
        Map<String, Object> params = new LinkedHashMap<>(more);
        params.put("types", policy.types());
        params.put("traits", policy.traits().stream().map(Enum::name).toList());
        params.put("environments", policy.environmentIds().size());
        params.put("clusters", policy.clusterIds().size());
        params.put("minCount", policy.minCount());
        params.put("ttlSeconds", policy.ttlSeconds());
        params.put("tolerancePct", policy.tolerancePct());
        params.put("mfaRequired", policy.mfaRequired());
        return audit.begin(actors.resolve(), action, TARGET_TYPE, policy.name(), null, null, params, false);
    }
}
