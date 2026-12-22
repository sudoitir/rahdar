package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * The operations that only take access away or lift a block, which someone needs at once when something is wrong
 * (ADR-0283). They are recorded like every other one, and nobody is asked about them: no approval provider holds or
 * denies one, and one that does not answer does not block it.
 *
 * <p>The list is fixed here. Neither an operation nor a plugin can put itself on it, and Rahdar does not start when an
 * operation on it could weaken the gate.
 */
@Component
@RequiredArgsConstructor
public class EmergencyBrakes implements SmartInitializingSingleton {

    /** The types that are never held. */
    public static final Set<String> TYPES =
            Set.of("cluster.reset-write-evidence", "token.revoke-any", "user.session.end", "user.session.end-all");

    private final GatedOperationRegistry operations;

    static boolean covers(GatedOperation<?> operation) {
        return TYPES.contains(operation.type());
    }

    @Override
    public void afterSingletonsInstantiated() {
        TYPES.forEach(type -> operations.forType(type).ifPresent(EmergencyBrakes::requireHarmless));
    }

    /** The traits are asked for without parameters, so that they cannot depend on what a request says. */
    static void requireHarmless(GatedOperation<?> operation) {
        Set<Trait> traits;
        try {
            traits = operation.traits(null);
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                    "Operation \"%s\" is never held, so its traits must not depend on its parameters"
                            .formatted(operation.type()),
                    e);
        }
        if (traits.contains(Trait.GATE_INTEGRITY)) {
            throw new IllegalStateException(
                    "Operation \"%s\" is never held, so it must not be able to weaken the approval gate"
                            .formatted(operation.type()));
        }
    }
}
