package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.gate.Effect;
import org.junit.jupiter.api.Test;

/** A held request outlives an upgrade, so what an earlier release stored of its effect still has to read. */
class StoredEffectTest {

    @Test
    void anEffectStoredBeforeItSaidWhetherItsCountIsKnownReadsAsKnown() {
        String stored = "{\"count\":7,\"unit\":\"messages\",\"etag\":\"e\",\"detail\":null}";

        assertThat(HeldStore.JSON.readValue(stored, Effect.class)).isEqualTo(new Effect(7, "messages", "e", null));
    }

    @Test
    void anUnknownCountSurvivesBeingStored() {
        Effect unknown = new Effect(0, "messages", "e", "Not known.", true);

        assertThat(HeldStore.JSON.readValue(HeldStore.JSON.writeValueAsString(unknown), Effect.class))
                .isEqualTo(unknown);
    }
}
