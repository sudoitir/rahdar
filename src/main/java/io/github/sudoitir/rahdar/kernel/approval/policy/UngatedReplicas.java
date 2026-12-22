package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.approval.ApprovalModule;
import io.github.sudoitir.rahdar.kernel.approval.ApprovalPermissions;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.Armed;
import io.github.sudoitir.rahdar.kernel.inbox.InboxService;
import io.github.sudoitir.rahdar.kernel.inbox.Notice;
import io.github.sudoitir.rahdar.kernel.inbox.Notice.Severity;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry.Replica;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The live replicas whose release does not know the policies. Such a replica runs every change at once, and its sweep
 * cancels what the policies held. The first policy waits until there is none. One that joins later, after a rollback of
 * the deployment for example, cannot be stopped from here, so it is reported: in the log, to whoever manages the
 * policies, and in the gate's status.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class UngatedReplicas {

    private final ReplicaRegistry replicas;
    private final ApprovalProviderRegistry providers;
    private final InboxService inbox;

    /** Which ones this instance has told about; the notice replaces an earlier one of the same replica. */
    private final Set<UUID> told = ConcurrentHashMap.newKeySet();

    public List<Replica> live() {
        return replicas.without(ReplicaRegistry.APPROVAL_POLICIES);
    }

    /** The {@code approval-ungated-replicas} job. */
    public void report() {
        if (providers.armed().filter(Armed::builtIn).isEmpty()) {
            return;
        }
        for (Replica replica : live()) {
            log.warn(
                    "approval-policies ungated-replica id={} host={} version={}: it runs changes without approval and"
                            + " cancels open requests; upgrade or stop it",
                    replica.id(),
                    replica.host(),
                    replica.version());
            if (!told.contains(replica.id())) {
                tell(replica);
                told.add(replica.id());
            }
        }
    }

    private void tell(Replica replica) {
        inbox.postToHolders(
                ApprovalModule.ID,
                new Notice(
                        "approval.ungated-replica",
                        Severity.DANGER,
                        "An older release runs changes without approval",
                        "The instance on " + replica.host() + " runs " + replica.version() + ", which does not know the"
                                + " approval policies. Upgrade or stop it.",
                        null,
                        "ungated-replica:" + replica.id(),
                        Map.of("replica", replica.id().toString(), "version", replica.version()),
                        null),
                ApprovalPermissions.MANAGE,
                null,
                List.of());
    }
}
