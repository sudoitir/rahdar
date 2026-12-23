package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry.Replica;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The live replicas whose release does not know legal holds. The first hold waits until there is none, because one could
 * be in the middle of dropping a month. One that joins later is refused by the database when it purges the audit trail
 * (trigger {@code tg_audit_feed_state_legal_holds}), so no held record is lost, but nothing old is deleted by it either.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class HoldlessReplicas {

    private final ReplicaRegistry replicas;
    private final LegalHoldStore holds;

    List<Replica> live() {
        return replicas.without(ReplicaRegistry.LEGAL_HOLDS);
    }

    /** The {@code legal-hold-older-replicas} job. */
    void report() {
        if (holds.countActive() == 0) {
            return;
        }
        for (Replica replica : live()) {
            log.warn(
                    "legal-holds older-replica id={} host={} version={}: it does not know legal holds, so the database"
                            + " refuses its purges of the audit trail; upgrade or stop it",
                    replica.id(),
                    replica.host(),
                    replica.version());
        }
    }
}
