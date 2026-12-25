package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyFacts;
import io.github.sudoitir.rahdar.kernel.approval.policy.RequestPolicies;
import io.github.sudoitir.rahdar.kernel.approval.policy.UngatedReplicas;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.Armed;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.AttachedProvider;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.ApproverPool;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Vote;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.kernel.security.SessionAuthentication;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * What the console asks about held operations, for the current user (ADR-0180): their own requests, the ones they may
 * decide, one request in full, a decision, a cancellation, and whether the gate is armed. A request is visible to its
 * requester, to whoever may decide it or decided it, and to those who read the audit of its scope (the cluster's
 * readers, or user administrators for an installation-wide one); to anyone else it does not exist.
 */
@Component
public class Approvals {

    /** How many held requests a "decidable by me" listing looks through. */
    static final int DECIDABLE_SCAN = 500;

    private final HeldStore store;
    private final RequestApprovers approvers;
    private final ApprovalProviderRegistry providers;
    private final PermissionResolver permissions;
    private final Seals seals;
    private final Decisions decisions;
    private final Executions executions;
    private final BreakGlass breakGlass;
    private final SessionAuthentication sessions;
    private final ApproverPools pool;
    private final RequestPolicies policies;
    private final UngatedReplicas ungated;
    private final ScopeHierarchy clusters;
    private final ApproverHeadcount headcount;
    private final PolicyHindsight hindsight;
    private final OperationSight sight;

    Approvals(
            HeldStore store,
            RequestApprovers approvers,
            ApprovalProviderRegistry providers,
            PermissionResolver permissions,
            Seals seals,
            Decisions decisions,
            Executions executions,
            BreakGlass breakGlass,
            SessionAuthentication sessions,
            ApproverPools pool,
            RequestPolicies policies,
            UngatedReplicas ungated,
            ScopeHierarchy clusters,
            ApproverHeadcount headcount,
            PolicyHindsight hindsight,
            OperationSight sight) {
        this.store = store;
        this.approvers = approvers;
        this.providers = providers;
        this.permissions = permissions;
        this.seals = seals;
        this.decisions = decisions;
        this.executions = executions;
        this.breakGlass = breakGlass;
        this.sessions = sessions;
        this.pool = pool;
        this.policies = policies;
        this.ungated = ungated;
        this.clusters = clusters;
        this.headcount = headcount;
        this.hindsight = hindsight;
        this.sight = sight;
    }

    /** Which requests a listing shows. */
    public enum Scope {
        /** The current user's own requests; with an API token, those made with it. */
        MINE,
        /** Held requests the current user may decide now. */
        DECIDABLE
    }

    /**
     * One request as its page shows it.
     *
     * @param version what a decision must echo, with {@code view.paramsHash()}
     * @param link the request's page in the console
     * @param clusterName the name of its cluster, or null when it acts on none or the cluster is gone
     * @param environmentName the same of its environment
     * @param approvers who may approve it now, while it waits; null when that is not known
     * @param hindsight what a change of a policy would have meant lately, while it waits; null for any other change
     * @param policy what Rahdar's own policies ask of it; null when a plugin held it, or when they cannot be read
     * @param alsoActsOn the clusters it acts on besides its own, while it is open
     * @param noApprover why it would wait in vain, for its requester: nobody else could approve it now. Null otherwise
     * @param decideRefusal why the current user may not decide it, or null when they may
     * @param mfaVerified whether the current user's session verified a second factor, which a policy may need
     * @param requesterLacksPermission whether its requester could no longer run it; null when unknown or ended
     */
    public record Detail(
            HeldOperationView view,
            String tokenName,
            int version,
            String approverHint,
            String clusterName,
            String environmentName,
            Approvers approvers,
            Hindsight hindsight,
            PolicyFacts policy,
            List<OtherCluster> alsoActsOn,
            String noApprover,
            String link,
            List<HeldEvent> events,
            boolean mine,
            boolean canDecide,
            String decideRefusal,
            boolean canCancel,
            boolean mfaVerified,
            Boolean requesterLacksPermission) {}

    /** Who may approve a request: some of them by name, and whether there are more. Names and nothing else. */
    public record Approvers(List<String> usernames, boolean more) {}

    /**
     * How many of the changes people asked for lately a policy covers, before and after a change of it.
     *
     * @param since from when on changes were counted
     * @param heldBefore null for a new policy
     * @param held null for a policy that is deleted
     * @param untold how many are left out of {@code changes}, as their kind, size or clusters were not recorded
     * @param examples some of those the change makes a difference to
     */
    public record Hindsight(
            Instant since, int changes, Integer heldBefore, Integer held, int untold, List<Example> examples) {}

    public record Example(UUID id, String summary, Instant at) {}

    /** A cluster a request also acts on. Both are null for one the reader may neither see nor approve on. */
    public record OtherCluster(UUID clusterId, String name) {}

    /**
     * A page of requests, newest first, and the id to pass as {@code before} for the next; null at the end.
     *
     * @param approvers who may approve those that wait, by the id of the request, when that was asked for. One whose
     *     approvers cannot be told is left out
     */
    public record Page(List<HeldOperationView> items, UUID next, Map<UUID, Approvers> approvers) {

        public Page(List<HeldOperationView> items, UUID next) {
            this(items, next, Map.of());
        }
    }

    /**
     * Whether the gate is armed and by whom, whether its provider runs on this instance, and whether break-glass is
     * on, for the console's banner.
     *
     * @param ungatedReplicas how many live instances run a release that does not know the policies that decide, and so
     *     runs changes without approval; 0 while a plugin decides
     * @param policyApprovers while nothing decides, how many people could approve what a first policy would hold,
     *     counted as creating it counts them; null otherwise, when {@code approvers} says who may
     */
    public record Status(
            boolean armed,
            String providerId,
            boolean attached,
            boolean breakGlass,
            boolean enforcing,
            int approvers,
            boolean quorate,
            int ungatedReplicas,
            Integer policyApprovers) {}

    public Page list(Scope scope, Collection<HeldState> states, UUID before, int limit) {
        return list(scope, states, before, limit, false);
    }

    /** @param named whether to say who may approve each request that waits, which costs a little for each */
    public Page list(Scope scope, Collection<HeldState> states, UUID before, int limit, boolean named) {
        RahdarPrincipal me = principal();
        List<HeldRow> rows;
        if (scope == Scope.MINE) {
            rows = store.requestedBy(me.userId(), OperationReaders.tokenOf(me), states, before, limit + 1);
        } else if (OperationReaders.tokenOf(me) != null) {
            // Only a person decides, so a token is not told what its owner may.
            return new Page(List.of(), null);
        } else {
            Optional<AttachedProvider> provider = providers.armedProviderId().flatMap(providers::attached);
            if (provider.isEmpty()) {
                return new Page(List.of(), null);
            }
            rows = new ArrayList<>();
            for (HeldRow row :
                    store.list(Set.of(HeldState.HELD), null, provider.get().id(), null, before, DECIDABLE_SCAN)) {
                if (refusal(me, row, provider.get()).isEmpty()) {
                    rows.add(row);
                    if (rows.size() > limit) {
                        break;
                    }
                }
            }
        }
        boolean more = rows.size() > limit;
        List<HeldRow> page = more ? rows.subList(0, limit) : rows;
        return new Page(
                page.stream().map(seals::view).toList(),
                more ? page.getLast().id() : null,
                named ? approversOf(page) : Map.of());
    }

    private Map<UUID, Approvers> approversOf(List<HeldRow> rows) {
        Map<UUID, Approvers> found = new HashMap<>();
        for (HeldRow row : rows) {
            if (row.state() == HeldState.HELD) {
                decidingOn(row)
                        .flatMap(provider -> approversOf(row, provider))
                        .ifPresent(who -> found.put(row.id(), who));
            }
        }
        return found;
    }

    private Optional<Approvers> approversOf(HeldRow row, AttachedProvider provider) {
        return approvers.named(row, provider).map(who -> new Approvers(who.usernames(), who.more()));
    }

    public Detail get(UUID id) {
        RahdarPrincipal me = principal();
        HeldRow row = visible(me, id);
        return detail(me, row);
    }

    /**
     * Records the current user's vote. Unlike reading, deciding does not first ask whether the request is visible: a
     * vote from someone who may not decide it is a refused decision, and every refused decision is audited.
     */
    public Detail decide(UUID id, Vote vote, String reason, String paramsHash, int version) {
        RahdarPrincipal me = principal();
        return detail(me, decisions.decide(id, vote, reason, paramsHash, version));
    }

    public Detail cancel(UUID id) {
        RahdarPrincipal me = principal();
        visible(me, id);
        return detail(me, decisions.cancel(id));
    }

    /** When nobody can tell which provider decides, this still answers: the gate is closed, and break-glass must be seen. */
    public Status status() {
        Optional<Armed> armed;
        try {
            armed = providers.armed();
        } catch (ApprovalUnavailableException _) {
            int approvers = providers
                    .attached(BuiltInApprovalProvider.ID)
                    .map(AttachedProvider::approverPermission)
                    .map(pool::holding)
                    .orElse(0);
            return new Status(
                    true, null, false, breakGlass.active(), true, approvers, approvers >= ApproverPool.QUORUM, 0, null);
        }
        int approvers = armed.map(Armed::approverPermission).map(pool::holding).orElse(0);
        return new Status(
                armed.isPresent(),
                armed.map(Armed::id).orElse(null),
                armed.map(Armed::id).flatMap(providers::attached).isPresent(),
                breakGlass.active(),
                armed.map(providers::enforcing).orElse(false),
                approvers,
                approvers >= ApproverPool.QUORUM,
                armed.filter(Armed::builtIn).isPresent() ? ungated.live().size() : 0,
                armed.isPresent() ? null : headcount.holding(ApprovalPermissions.DECIDE));
    }

    private Detail detail(RahdarPrincipal me, HeldRow row) {
        boolean mine = OperationReaders.owns(me, row.requesterId(), row.tokenId());
        String outcome = sight.outcome(me, row);
        String refusal;
        String noApprover = null;
        Approvers named = null;
        if (row.state() != HeldState.HELD) {
            refusal = "It is no longer waiting for a decision.";
        } else {
            Optional<AttachedProvider> deciding = decidingOn(row);
            if (mine) {
                noApprover = deciding.flatMap(provider -> approvers.nobodyCan(row, provider))
                        .orElse(null);
            }
            named = deciding.flatMap(provider -> approversOf(row, provider)).orElse(null);
            refusal = deciding.map(provider -> refusal(me, row, provider))
                    .orElse(Optional.of("The provider that held it does not decide requests here now."))
                    .orElse(null);
        }
        return new Detail(
                told(seals.view(row), outcome),
                row.tokenName(),
                row.version(),
                row.approverHint(),
                row.clusterId() == null ? null : clusters.clusterName(row.clusterId()),
                row.environmentId() == null ? null : clusters.environmentName(row.environmentId()),
                named,
                hindsight.of(me, row).orElse(null),
                policies.of(row.providerId(), row.policy()).orElse(null),
                alsoActsOn(me, row),
                noApprover,
                row.link(),
                store.timeline(row.id()).stream()
                        .map(event -> told(event, row.outcomeDetail(), outcome))
                        .toList(),
                mine,
                refusal == null,
                refusal,
                mine && (row.state() == HeldState.HELD || row.state() == HeldState.APPROVED),
                sessions.current().map(facts -> facts.mfaVerifiedAt() != null).orElse(false),
                executions.requesterLacksPermission(row).orElse(null));
    }

    private static HeldOperationView told(HeldOperationView view, String outcome) {
        return Objects.equals(view.outcomeDetail(), outcome)
                ? view
                : new HeldOperationView(
                        view.id(),
                        view.type(),
                        view.typeVersion(),
                        view.state(),
                        view.mode(),
                        view.traits(),
                        view.scope(),
                        view.summary(),
                        view.display(),
                        view.params(),
                        view.paramsHash(),
                        view.effect(),
                        view.policy(),
                        view.requester(),
                        view.approverId(),
                        view.approverUsername(),
                        view.decisionReason(),
                        outcome,
                        view.requestedAt(),
                        view.expiresAt(),
                        view.decidedAt(),
                        view.finishedAt());
    }

    /** The timeline repeats how the request ended. */
    private static HeldEvent told(HeldEvent event, String recorded, String outcome) {
        return event.detail() == null || !event.detail().equals(recorded)
                ? event
                : new HeldEvent(
                        event.cursor(),
                        event.heldId(),
                        event.kind(),
                        event.actorId(),
                        event.actorUsername(),
                        outcome,
                        event.at());
    }

    private List<OtherCluster> alsoActsOn(RahdarPrincipal me, HeldRow row) {
        String approving = providers
                .attached(row.providerId())
                .map(AttachedProvider::approverPermission)
                .orElse(null);
        return approvers.others(row).orElse(List.of()).stream()
                .filter(Objects::nonNull)
                .map(id ->
                        permissions.canSeeCluster(me, id) || (approving != null && permissions.can(me, id, approving))
                                ? new OtherCluster(id, clusters.clusterName(id))
                                : new OtherCluster(null, null))
                .toList();
    }

    /** The provider that can decide the request here now; when that cannot be told, the request is still shown. */
    private Optional<AttachedProvider> decidingOn(HeldRow row) {
        try {
            return providers.armedProviderId().filter(row.providerId()::equals).flatMap(providers::attached);
        } catch (ApprovalUnavailableException _) {
            return Optional.empty();
        }
    }

    private Optional<String> refusal(RahdarPrincipal me, HeldRow row, AttachedProvider provider) {
        return approvers.refusal(me.userId(), me.getUsername(), row, provider, null);
    }

    /** Fails as not found unless {@code me} may read the request. */
    void requireVisible(RahdarPrincipal me, UUID id) {
        visible(me, id);
    }

    private HeldRow visible(RahdarPrincipal me, UUID id) {
        HeldRow row = store.get(id).orElseThrow(() -> new NotFoundException("Held operation", id));
        if (OperationReaders.owns(me, row.requesterId(), row.tokenId()) || readsScope(me, row)) {
            return row;
        }
        // Only a person approves, so an API token reads nothing by its owner's say over requests.
        if (OperationReaders.tokenOf(me) != null) {
            throw new NotFoundException("Held operation", id);
        }
        if (me.userId().equals(row.approverId())) {
            return row;
        }
        Optional<AttachedProvider> provider = providers.attached(row.providerId());
        if (provider.isPresent() && refusal(me, row, provider.get()).isEmpty()) {
            return row;
        }
        throw new NotFoundException("Held operation", id);
    }

    private boolean readsScope(RahdarPrincipal me, HeldRow row) {
        return row.clusterId() == null
                ? permissions.can(me, null, Permissions.USER_ADMIN)
                : permissions.can(me, row.clusterId(), Permissions.CLUSTER_READ);
    }

    static RahdarPrincipal principal() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof RahdarPrincipal principal) || principal.userId() == null) {
            throw new AccessDeniedException("Sign in to see held requests.");
        }
        return principal;
    }
}
