package io.github.sudoitir.rahdar.kernel.audit.internal;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Records an administrator's change. Inside a transaction its outcome waits for the commit, so a change that a check
 * refuses at the last moment is recorded as failed; {@link AuditService#begin} sees to the rollback.
 */
@Component
@RequiredArgsConstructor
class AdministrationAuditRecorder implements AdministrationAudit {

    private final AuditService audit;
    private final ActorResolver actors;

    @Override
    public void changed(String action, String targetType, String targetName, Map<String, ?> params) {
        AuditEvent event = audit.begin(actors.resolve(), action, targetType, targetName, null, null, params, false);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_COMMITTED) {
                        audit.succeed(event, 1);
                    }
                }
            });
        } else {
            audit.succeed(event, 1);
        }
    }
}
