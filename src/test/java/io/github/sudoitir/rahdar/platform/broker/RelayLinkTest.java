package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.messaging.DeduplicationWindow;
import io.github.sudoitir.openbroker.messaging.OutboundMessage;
import io.github.sudoitir.openbroker.messaging.Receiver;
import io.github.sudoitir.openbroker.messaging.Sender;
import java.io.IOException;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * What the relay hands a target of either system: a message id is the source system's own and is never carried to
 * the target, and a duplicate-detection id is set only where the target deduplicates.
 */
class RelayLinkTest {

    private static final String CLASSIC_ID = "ID:946012c5c34e-35519-1:1:1:1:1";

    private final Receiver receiver = mock(Receiver.class);
    private final Sender sender = mock(Sender.class);

    private RelayLink link(Optional<DeduplicationWindow> targetWindow, boolean sameSystem) {
        return RelayLinks.ofOneMessage(CLASSIC_ID, receiver, sender, targetWindow, sameSystem);
    }

    private OutboundMessage relayedOneClassicMessage(Optional<DeduplicationWindow> targetWindow, boolean sameSystem)
            throws IOException {
        RelayLink link = link(targetWindow, sameSystem);

        link.relay(10, new RelayLink.Hooks() {});

        ArgumentCaptor<OutboundMessage> sent = ArgumentCaptor.forClass(OutboundMessage.class);
        verify(sender).send(sent.capture());
        return sent.getValue();
    }

    @Test
    void aSourceMessageIdOfAnotherSystemIsNotCarriedToTheTarget() throws IOException {
        OutboundMessage out = relayedOneClassicMessage(
                Optional.of(new DeduplicationWindow(OptionalLong.of(100), Optional.empty(), false)), false);

        assertThat(out.headers().id()).isEmpty();
        assertThat(out.headers().deduplicationId()).isPresent();
    }

    @Test
    void aFailureSaysWhichSideFailed() {
        BrokerException away = mock(BrokerException.class);
        doThrow(away).when(sender).commit();
        assertThatThrownBy(() -> link(Optional.empty(), false).relay(10, new RelayLink.Hooks() {}))
                .isInstanceOfSatisfying(
                        RelayFailedException.class,
                        e -> assertThat(e.side()).isEqualTo(RelayFailedException.Side.TARGET));

        doNothing().when(sender).commit();
        doThrow(away).when(receiver).commit();
        assertThatThrownBy(() -> link(Optional.empty(), false).relay(10, new RelayLink.Hooks() {}))
                .isInstanceOfSatisfying(
                        RelayFailedException.class,
                        e -> assertThat(e.side()).isEqualTo(RelayFailedException.Side.SOURCE));
    }

    @Test
    void aTargetThatDoesNotDeduplicateGetsNoDeduplicationId() throws IOException {
        OutboundMessage out = relayedOneClassicMessage(Optional.empty(), false);

        assertThat(out.headers().deduplicationId()).isEmpty();
        assertThat(out.headers().id()).isEmpty();
    }

    @Test
    void aSourceMessageIdIsCarriedWhenBothEndsAreOneSystem() throws IOException {
        OutboundMessage out = relayedOneClassicMessage(Optional.empty(), true);

        assertThat(out.headers().id()).contains(CLASSIC_ID);
    }
}
