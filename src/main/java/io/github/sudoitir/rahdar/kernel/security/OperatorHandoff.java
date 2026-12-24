package io.github.sudoitir.rahdar.kernel.security;

import io.github.sudoitir.rahdar.kernel.gate.GateLease;
import io.github.sudoitir.rahdar.kernel.gate.GateLeases;
import io.github.sudoitir.rahdar.kernel.gate.GateScope;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Hands the operator behind a request to work that outlives it, such as a bulk run (ADR-0093). A
 * feature may not touch Spring Security itself, so it captures an {@link Operator} on the request
 * thread and runs each step through {@link #runAs}: there the permission guards see the operator's
 * principal and every audit row names them, with the request's id and source address.
 */
@Component
@RequiredArgsConstructor
public class OperatorHandoff {

    private final ActorResolver actors;
    private final UserAccounts accounts;
    private final PermissionResolver perm;
    /** Absent in a slice without the gate's engine, where no operation can be covered. */
    private final ObjectProvider<GateLeases> leases;

    /**
     * Who started the work: their principal as authenticated, the actor their audit rows carry, and a lease on the
     * approval gate's ticket when the work was captured inside a covered operation (null otherwise), so the items of
     * a bulk run keep the coverage of the operation that started it. The first {@link #runAs} of the operator owns
     * the lease and releases it when it ends; after that the operator carries no coverage.
     */
    public record Operator(RahdarPrincipal principal, Actor actor, GateLease covered) {}

    /** On the request thread. Fails when no one is signed in: there is no one to act for. */
    public Operator capture() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof RahdarPrincipal principal)) {
            throw new IllegalStateException("There is no signed-in operator to act for.");
        }
        GateLeases engine = leases.getIfAvailable();
        GateLease covered = engine != null && GateScope.COVERED.isBound()
                ? engine.retain(GateScope.COVERED.get()).orElse(null)
                : null;
        return new Operator(principal, actors.resolve(), covered);
    }

    /**
     * The user as their account stands now, to act for work that has no request: grants read from the
     * database, not from a session. Empty for a null id, an unknown user or a disabled one.
     */
    public Optional<Operator> forUser(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return accounts.byId(userId).filter(account -> !account.disabled()).map(account -> {
            RahdarPrincipal principal = RahdarPrincipal.live(account.id(), account.username(), false);
            return new Operator(principal, new Actor(account.username(), null, null, account.id()), null);
        });
    }

    /**
     * Run {@code task} on this thread as the operator, leaving the thread as it was afterwards. Under the gate's
     * coverage while the operator's lease is held; the first run owns the lease and releases it when it ends.
     */
    public void runAs(Operator operator, Runnable task) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        RahdarPrincipal principal = operator.principal();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        Runnable body = new DelegatingSecurityContextRunnable(task, context);
        GateLease lease = operator.covered();
        boolean owner = lease != null && lease.enter();
        try {
            if (lease != null && !lease.released()) {
                ScopedValue.where(ActorResolver.ON_BEHALF_OF, operator.actor())
                        .where(GateScope.COVERED, lease.ticket())
                        .run(body);
            } else {
                ScopedValue.where(ActorResolver.ON_BEHALF_OF, operator.actor()).run(body);
            }
        } finally {
            if (owner) {
                lease.release();
            }
        }
    }

    /** Runs work that nobody asked for, such as what a configuration file declares: its audit rows name the system. */
    public void runAsSystem(Runnable task) {
        ScopedValue.where(ActorResolver.ON_BEHALF_OF, actors.system()).run(task);
    }

    /** As {@link #runAs}, returning what {@code task} returns. */
    public <T> T callAs(Operator operator, Supplier<T> task) {
        AtomicReference<T> result = new AtomicReference<>();
        runAs(operator, () -> result.set(task.get()));
        return result.get();
    }

    /**
     * Whether the operator still holds {@code permission}: as they were authenticated, and as their
     * account's access stands now. An operator that carries grants of its own (an API key's) is
     * narrowed by them, so a grant withdrawn from the account while long-running work proceeds is only
     * seen by checking the account as well. A principal with no account is refused.
     */
    public boolean stillHolds(Operator operator, UUID clusterId, String permission) {
        RahdarPrincipal captured = operator.principal();
        if (captured.userId() == null || !perm.can(captured, clusterId, permission)) {
            return false;
        }
        return perm.can(RahdarPrincipal.live(captured.userId(), captured.getUsername(), false), clusterId, permission);
    }

    /**
     * Whether the operator may still see the cluster at all, as authenticated and as their account stands now.
     * A principal with no account is refused.
     */
    public boolean stillSees(Operator operator, UUID clusterId) {
        RahdarPrincipal captured = operator.principal();
        return captured.userId() != null
                && perm.canSeeCluster(captured, clusterId)
                && perm.canSeeCluster(
                        RahdarPrincipal.live(captured.userId(), captured.getUsername(), false), clusterId);
    }

    /**
     * Whether the operator still holds {@code permission} on every name {@code pattern} can match: through a grant
     * that reaches the cluster, or a team's pattern or share that covers the whole pattern. Checked as authenticated
     * and as the account stands now, like {@link #stillHolds(Operator, UUID, String)}.
     */
    public boolean stillHoldsOnAll(
            Operator operator, UUID clusterId, ResourceType kind, String pattern, String permission) {
        RahdarPrincipal captured = operator.principal();
        return captured.userId() != null
                && perm.canOnAll(captured, clusterId, kind, pattern, permission)
                && perm.canOnAll(
                        RahdarPrincipal.live(captured.userId(), captured.getUsername(), false),
                        clusterId,
                        kind,
                        pattern,
                        permission);
    }

    /** {@link #stillHolds(Operator, UUID, String)} for the permission on one queue or address. */
    public boolean stillHolds(Operator operator, UUID clusterId, ResourceRef resource, String permission) {
        RahdarPrincipal captured = operator.principal();
        if (captured.userId() == null || !perm.can(captured, clusterId, resource, permission)) {
            return false;
        }
        return perm.can(
                RahdarPrincipal.live(captured.userId(), captured.getUsername(), false),
                clusterId,
                resource,
                permission);
    }
}
