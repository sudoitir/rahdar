package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.gate.GateScope;
import io.github.sudoitir.rahdar.kernel.gate.GateTicket;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperationRegistry;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** What is kept of a way back, by the size and the values of its input. */
class WaysBackTest {

    private static final UUID OPERATION = UUID.randomUUID();

    record Limits(Map<String, Double> set) {}

    record Text(String text) {}

    private final PublishedOperationRegistry published = mock(PublishedOperationRegistry.class);
    private final OperationStore store = mock(OperationStore.class);
    private final WaysBack ways = new WaysBack(published, store);

    @Test
    void aLimitWithADecimalIsKept() {
        when(published.typeOf(Limits.class)).thenReturn("limits.change");

        Map<String, Object> kept = offered(new Limits(Map.of("producer_byte_rate", 1048576.0)));

        assertThat(kept).containsEntry("type", "limits.change").containsEntry("note", null);
    }

    @Test
    void oneThatNoOperationMayCarrySaysSo() {
        Map<String, Object> kept = offered(new Text("x".repeat(65 * 1024)));

        assertThat(kept).containsEntry("type", null).containsEntry("note", WaysBack.TOO_LARGE);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> offered(Record input) {
        ScopedValue.where(GateScope.COVERED, new GateTicket(null, "limits.change", null, OPERATION))
                .run(() -> ways.offer("limits.change", input, null));
        ArgumentCaptor<Map<String, Object>> kept = ArgumentCaptor.forClass(Map.class);
        verify(store).wayBack(eq(OPERATION), kept.capture());
        return kept.getValue();
    }
}
