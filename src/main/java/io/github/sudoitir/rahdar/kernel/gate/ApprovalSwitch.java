package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * What follows when the plugin that decides about approvals is disabled or uninstalled (ADR-0301): the built-in policies
 * take over, or nothing is held any more. For whatever removes a plugin; not part of the plugin API.
 */
public interface ApprovalSwitch {

    /** A policy that decides afterwards, and what it says in one line. */
    record TakingOver(UUID id, String name, int version, String says) {}

    /** A policy of the plugin that could not be taken, so what it holds is not held for it afterwards. */
    record NotTaken(UUID id, String name, String reason) {}

    /** Why the plugin cannot be removed now. */
    record Obstacle(ProblemType type, String detail) {}

    /**
     * @param holdsNow whether the plugin holds anything now; true when it cannot say
     * @param grants permissions that roles still get at that moment, because they got the plugin's since the hand-over
     * @param openRequests what the plugin held and nobody finished, which is cancelled
     * @param handedOverAt when policies were last handed over, or {@code null} when none wait
     */
    record Outlook(
            String pluginId,
            boolean holdsNow,
            List<TakingOver> policies,
            List<NotTaken> notTaken,
            List<RoleGrant> grants,
            List<HeldOperationView> openRequests,
            List<Obstacle> obstacles,
            Instant handedOverAt,
            String handedOverBy) {

        /** Whether something that is held now would run unheld, which has to be confirmed. */
        public boolean needsConfirmation() {
            return !notTaken.isEmpty() || (policies.isEmpty() && holdsNow);
        }
    }

    /** What follows when these plugins are removed; empty when none of them is the enabled provider. */
    Optional<Outlook> outlook(Set<String> leaving);

    /**
     * Refuses the removal of these plugins when the policies that take over could not work, unless break-glass is on, and
     * when changes would run unheld and {@code acceptUnheld} is not set.
     *
     * @throws ConflictException saying what is in the way
     */
    void requireReady(Set<String> leaving, boolean acceptUnheld);

    /**
     * {@link #requireReady} for one plugin, inside the transaction that removes it and before its first write. Nothing it
     * looked at can change until that transaction ends.
     */
    void requireReadyNow(String pluginId, boolean acceptUnheld);
}
