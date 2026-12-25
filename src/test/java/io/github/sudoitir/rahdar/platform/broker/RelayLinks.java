package io.github.sudoitir.rahdar.platform.broker;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.DeduplicationWindow;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.Receiver;
import io.github.sudoitir.openbroker.messaging.Sender;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.platform.broker.RelayedMessages.Provenance;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** The real relay, on faked transports. */
public final class RelayLinks {

    private RelayLinks() {}

    /** A relay of one message, whose commit the target answers with an error of these words. */
    public static RelayLink refusedByTheTarget(String words) {
        BrokerException refusal = mock(BrokerException.class);
        when(refusal.getMessage()).thenReturn(words);
        Sender sender = mock(Sender.class);
        doThrow(refusal).when(sender).commit();
        return ofOneMessage("ID:1", mock(Receiver.class), sender, Optional.empty(), false);
    }

    static RelayLink ofOneMessage(
            String id,
            Receiver receiver,
            Sender sender,
            Optional<DeduplicationWindow> targetWindow,
            boolean sameSystem) {
        Message source = new Message(
                new MessageRef(ResourceId.of("activemq.queue", "q"), Shard.node(NodeId.of("n")), "7"),
                MessageHeaders.builder().id(id).build(),
                Map.of(),
                MessageBody.of(Blob.of(new byte[] {1})),
                Set.of(),
                Map.of());
        when(receiver.receive(anyInt(), any(Duration.class))).thenReturn(List.of(source), List.of());
        when(sender.deduplication()).thenReturn(targetWindow);
        return new RelayLink(
                () -> receiver,
                sender,
                new RelayLink.Route(
                        "q",
                        true,
                        null,
                        Optional.empty(),
                        "t",
                        new Provenance(UUID.randomUUID(), UUID.randomUUID(), "node-1", "q", true)),
                sameSystem);
    }
}
