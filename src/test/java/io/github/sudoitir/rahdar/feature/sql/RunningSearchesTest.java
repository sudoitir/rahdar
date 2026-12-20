package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** A stop reaches the search wherever it runs: this replica at once, another by the replica bus. */
class RunningSearchesTest {

    private final RahdarBus bus = mock(RahdarBus.class);
    private final RunningSearches running = new RunningSearches(bus);

    @Test
    void aSearchHeldHereIsStoppedAtOnceAndNothingIsSent() {
        UUID id = UUID.randomUUID();
        Token token = new Token();
        AtomicBoolean told = new AtomicBoolean();
        running.register(id, "ana", token, () -> told.set(true));

        assertThat(running.stopAnywhere(id, "ana")).isTrue();

        assertThat(token.isCancelled()).isTrue();
        assertThat(told).isTrue();
        verify(bus, never()).publish(any());
    }

    @Test
    void aSearchHeldElsewhereIsStoppedBySignalAndTheAnswerIsStillThatItWasSent() {
        UUID id = UUID.randomUUID();

        assertThat(running.stopAnywhere(id, "ana")).isTrue();

        ArgumentCaptor<ReplicaSignal> sent = ArgumentCaptor.forClass(ReplicaSignal.class);
        verify(bus).publish(sent.capture());
        assertThat(sent.getValue().kind()).isEqualTo(RunningSearches.STOP_SIGNAL);

        // The replica that holds the search receives that signal and stops it.
        Token token = new Token();
        running.register(id, "ana", token, () -> {});
        running.onStopSignal(sent.getValue());
        assertThat(token.isCancelled()).isTrue();
    }

    @Test
    void aSignalFromSomeoneElseOrNonsenseStopsNothing() {
        UUID id = UUID.randomUUID();
        Token token = new Token();
        running.register(id, "ana", token, () -> {});

        running.onStopSignal(new ReplicaSignal(RunningSearches.STOP_SIGNAL, id + ":bo"));
        running.onStopSignal(new ReplicaSignal(RunningSearches.STOP_SIGNAL, "not-a-uuid:ana"));
        running.onStopSignal(new ReplicaSignal(RunningSearches.STOP_SIGNAL, "nocolon"));

        assertThat(token.isCancelled()).isFalse();
    }
}
