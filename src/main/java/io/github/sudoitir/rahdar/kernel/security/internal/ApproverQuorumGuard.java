package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApproverPool;
import io.github.sudoitir.rahdar.kernel.gate.ApproverQuorumException;
import io.github.sudoitir.rahdar.kernel.security.AccessChangeGuard;
import io.github.sudoitir.rahdar.kernel.security.ApproverHeadcount;
import jakarta.persistence.EntityManager;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps an enforcing approval gate from locking itself: an access change that would leave fewer than
 * {@link ApproverPool#QUORUM} approvers, and fewer than there were, is refused before it commits. With one approver
 * every request that is held can only be decided by the person who made it, so nothing could be approved, not even
 * the removal of the policy that holds it.
 *
 * <p>It counts with {@link ApproverHeadcount}, inside the changing transaction. A change that does not lower the count is
 * never refused, so a gate already below quorum can still be repaired. While nothing is held, and no policy waits behind
 * the plugin that decides, nothing is checked.
 *
 * <p>The lock comes before the question whether anything is held. The first policy is created under the same lock, so
 * either it sees that an approver is gone, or this sees the policy.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class ApproverQuorumGuard implements AccessChangeGuard {

    private final ApprovalProviderRegistry providers;
    private final ApproverHeadcount approvers;
    private final EntityManager entities;
    private final PlatformTransactionManager transactions;

    @Override
    public void beforeCommit() {
        approvers.holdStill();
        // When nobody can tell which provider decides, this throws and the change is refused.
        Set<String> permissions = providers.keptApproverPermissions();
        if (permissions.isEmpty()) {
            return;
        }
        // The change's own writes must be in the tables this reads.
        entities.flush();
        permissions.forEach(this::requireQuorum);
    }

    private void requireQuorum(String permission) {
        int after = approvers.holding(permission);
        if (after >= ApproverPool.QUORUM) {
            return;
        }
        // What was committed before this change is what another transaction sees.
        Integer before =
                new TransactionTemplate(transactions, requiresNew()).execute(status -> approvers.holding(permission));
        if (before != null && after < before) {
            log.warn(
                    "approval-gate access change refused: approvers {} -> {}, quorum {}",
                    before,
                    after,
                    ApproverPool.QUORUM);
            throw new ApproverQuorumException("Approvals are on and this would leave " + after + " "
                    + (after == 1 ? "person" : "people") + " who can approve, so a request could only be decided by"
                    + " the person who made it and nothing could be approved. Grant the approver permission to"
                    + " another person first, or remove the approval policies.");
        }
    }

    private static TransactionDefinition requiresNew() {
        DefaultTransactionDefinition definition = new DefaultTransactionDefinition();
        definition.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        definition.setReadOnly(true);
        return definition;
    }
}
