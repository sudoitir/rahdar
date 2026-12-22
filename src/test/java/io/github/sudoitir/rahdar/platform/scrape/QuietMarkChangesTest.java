package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarkChanges.QuietMarksChanged;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;

/** Every replica hears of a change to the marks once, the one that made it included. */
class QuietMarkChangesTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final QuietMarksChanged CHANGED = new QuietMarksChanged(CLUSTER);

    private final RahdarBus bus = mock(RahdarBus.class);
    private final ApplicationEventPublisher here = mock(ApplicationEventPublisher.class);
    private final ApplicationEventPublisher there = mock(ApplicationEventPublisher.class);
    private final QuietMarkChanges writer = new QuietMarkChanges(here, bus);
    private final QuietMarkChanges other = new QuietMarkChanges(there, bus);

    @Test
    void theWriterHearsItAtOnceAndNotAgainFromTheBusAndTheOthersHearItFromTheBus() {
        writer.announce(CLUSTER);
        verify(here).publishEvent(CHANGED);

        ArgumentCaptor<ReplicaSignal> sent = ArgumentCaptor.forClass(ReplicaSignal.class);
        verify(bus).publish(sent.capture());
        writer.onSignal(sent.getValue());
        other.onSignal(sent.getValue());

        verifyNoMoreInteractions(here);
        verify(there).publishEvent(CHANGED);
    }

    @Test
    void aBusThatCannotBeReachedDoesNotFailTheChange() {
        doThrow(new DataAccessResourceFailureException("no database")).when(bus).publish(any());

        assertThatCode(() -> writer.announce(CLUSTER)).doesNotThrowAnyException();
        verify(here).publishEvent(CHANGED);
    }
}
