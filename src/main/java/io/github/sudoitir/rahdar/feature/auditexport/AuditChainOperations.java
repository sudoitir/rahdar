package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.AuditChain.AuditChainStopParams;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Turning the audit chain off, for the gate. The audit trail shows how approvals were used, and the chain that nobody
 * changed the trail. So it is {@code GATE_INTEGRITY}: a second person is asked as soon as there is any approval policy.
 */
@Configuration(proxyBeanMethods = false)
class AuditChainOperations {

    @Bean
    GatedOperation<AuditChainStopParams> auditChainStopOperation(AuditChain chain) {
        return new OperationDeclaration<>(
                AuditChain.STOP,
                AuditChainStopParams.class,
                _ -> Set.of(Trait.GATE_INTEGRITY),
                _ -> OperationScope.GLOBAL,
                _ -> "Turn the audit chain off",
                p -> List.of(DisplayRow.of("On since", p.startedAt())),
                _ -> new Effect(
                        1,
                        "audit chains",
                        chain.stateNow(),
                        "Audit records are no longer added to the chain. Those that retention removes while it is off can"
                                + " never be proven."),
                chain::replay);
    }
}
