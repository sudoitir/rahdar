package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver.RoleGrant;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalNoticeRoutes.Described;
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
     * @param holdsNow whether the plugin holds anything now; true when it cannot say in time
     * @param given permissions that roles got when the policies were handed over
     * @param grants permissions that roles still get at that moment, because they got the plugin's since the hand-over
     * @param takenBack permissions that roles got and lose at that moment, because they lost the plugin's
     * @param openRequests what the plugin held and nobody finished, which is cancelled
     * @param handedOverAt when the plugin last handed over since it decides, or {@code null} when it did not. What it
     *     changed after that is not known
     * @param noticeRoutes the channels that are told about requests from then on, because the plugin did it until now; those
     *     it handed over and those that were made here
     * @param follows stands for all of this but the open requests, word for word; {@link #requireReady} compares it
     */
    record Outlook(
            String pluginId,
            boolean holdsNow,
            List<TakingOver> policies,
            List<NotTaken> notTaken,
            List<RoleGrant> given,
            List<RoleGrant> grants,
            List<RoleGrant> takenBack,
            List<HeldOperationView> openRequests,
            List<Obstacle> obstacles,
            Instant handedOverAt,
            String handedOverBy,
            List<Described> noticeRoutes,
            String follows) {

        /**
         * Whether something that is held now would or could run unheld, which has to be confirmed. Policies that were here
         * before the plugin decided say nothing about what the plugin holds.
         */
        public boolean needsConfirmation() {
            return !notTaken.isEmpty() || (holdsNow && (policies.isEmpty() || handedOverAt == null));
        }
    }

    /** What follows when these plugins are removed; empty when none of them is the enabled provider. */
    Optional<Outlook> outlook(Set<String> leaving);

    /**
     * That the removal was checked, for the check inside the transaction.
     *
     * @param follows {@link Outlook#follows} as whoever asked saw it, or {@code null} when it is not about approvals
     * @param holdsNow asked before the transaction, because a plugin may take its time to answer
     */
    record Clearance(String follows, boolean acceptUnheld, boolean holdsNow) {}

    /** {@link Outlook#follows} now, for a request to carry; {@code null} when it is not about approvals or cannot be told. */
    String follows(Set<String> leaving);

    /**
     * Refuses the removal of these plugins when what follows is not what was seen, when the policies that take over could
     * not work, and when changes would run unheld and {@code acceptUnheld} is not set. Break-glass passes by everything but
     * the last, and that too when it cannot be told.
     *
     * @param seen {@link #follows} when it was asked for
     * @throws ConflictException saying what is in the way
     */
    Clearance requireReady(Set<String> leaving, boolean acceptUnheld, String seen);

    /**
     * {@link #requireReady} for one plugin, inside the transaction that removes it and before its first write. Nothing it
     * looked at can change until that transaction ends. With break-glass it looks at nothing.
     */
    void requireReadyNow(String pluginId, Clearance clearance);
}
