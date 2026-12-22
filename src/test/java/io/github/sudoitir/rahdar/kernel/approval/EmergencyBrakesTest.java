package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What is never held is a fixed list, and nothing on it can weaken the gate. */
class EmergencyBrakesTest {

    private static final String TYPE = "user.session.end";

    @SuppressWarnings("unchecked")
    private static GatedOperation<Record> operation(String type) {
        GatedOperation<Record> operation = mock(GatedOperation.class);
        when(operation.type()).thenReturn(type);
        return operation;
    }

    private static void boot(GatedOperation<?> operation) {
        GatedOperationRegistry registry = mock(GatedOperationRegistry.class);
        when(registry.forType(any())).thenReturn(Optional.empty());
        when(registry.forType(TYPE)).thenReturn(Optional.of(operation));
        new EmergencyBrakes(registry).afterSingletonsInstantiated();
    }

    @Test
    void theBootFailsWhenAnOperationThatIsNeverHeldCouldWeakenTheGate() {
        GatedOperation<Record> operation = operation(TYPE);
        when(operation.traits(any())).thenReturn(Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY));

        assertThatThrownBy(() -> boot(operation))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(TYPE)
                .hasMessageContaining("weaken the approval gate");
    }

    @Test
    void theBootFailsWhenItsTraitsDependOnTheRequest() {
        GatedOperation<Record> operation = operation(TYPE);
        when(operation.traits(any()))
                .thenAnswer(call -> Set.of(call.getArgument(0).toString()));

        assertThatThrownBy(() -> boot(operation))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not depend on its parameters");
    }

    @Test
    void theBootSucceedsForAHarmlessOne() {
        GatedOperation<Record> operation = operation(TYPE);
        when(operation.traits(any())).thenReturn(Set.of(Trait.ACCESS_CONTROL));

        boot(operation);

        assertThat(EmergencyBrakes.covers(operation)).isTrue();
    }

    @Test
    void aPluginCannotBeOnTheList() {
        assertThat(EmergencyBrakes.TYPES).noneMatch(type -> type.contains(":"));
        assertThat(EmergencyBrakes.covers(operation("acme:" + TYPE))).isFalse();
    }
}
