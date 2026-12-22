package io.github.sudoitir.rahdar.kernel.gate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A request that is held was made, decided or ended. Published inside the transaction that did it, whoever decides, so a
 * listener that writes in the same transaction is undone with it and needs no cursor (ADR-0302). A listener must not fail
 * for a reason of its own: it would undo the decision.
 *
 * <p>For modules of the product. A plugin reads {@link HeldOperations#eventsAfter}.
 *
 * @param kind what happened: {@code REQUESTED}, {@code APPROVED}, {@code REJECTED} or how it ended
 * @param providerId who held it: a plugin's id or {@link BuiltInApprovalProvider#ID}
 * @param summary one line without secrets, which can name a cluster and what is on it
 * @param scope where it acts, as it was when it was made; the cluster may be gone
 * @param alsoOn the other clusters it acts on, or {@code null} when that is not known. Whoever may not learn of one of them
 *     must not be shown the summary either
 * @param link the request's page in the console
 */
public record HeldRequestChanged(
        UUID heldId,
        HeldEvent.Kind kind,
        String providerId,
        String summary,
        String requestedBy,
        OperationScope scope,
        List<UUID> alsoOn,
        Instant expiresAt,
        String link) {

    public HeldRequestChanged {
        alsoOn = alsoOn == null ? null : List.copyOf(alsoOn);
    }
}
