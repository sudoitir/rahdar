package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.BrowsePage;
import io.github.sudoitir.openbroker.messaging.BrowseRequest;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessagePart;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.Messages;
import io.github.sudoitir.openbroker.messaging.OutboundMessage;
import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.messaging.PropertyValue;
import io.github.sudoitir.openbroker.messaging.SendReceipt;
import io.github.sudoitir.openbroker.messaging.SendTarget;
import io.github.sudoitir.openbroker.messaging.Total;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Shard;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The log link reads a partition by offset and writes records as they were read, with nothing staged (ADR-0243). */
class BrokerRelayLogTest {

    private static final ResourceId SOURCE = ResourceId.of("kafka.topic", "orders");
    private static final ResourceId TARGET = ResourceId.of("kafka.topic", "orders-copy");

    private final UUID sourceCluster = UUID.randomUUID();
    private final UUID targetCluster = UUID.randomUUID();
    private final ClusterConnection from = mock(ClusterConnection.class);
    private final ClusterConnection to = mock(ClusterConnection.class);
    private final Messages fromMessages = mock(Messages.class);
    private final Messages toMessages = mock(Messages.class);
    private final LogLink link = link();

    private LogLink link() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        when(gateway.cluster(sourceCluster)).thenReturn(from);
        when(gateway.cluster(targetCluster)).thenReturn(to);
        when(from.messages()).thenReturn(fromMessages);
        when(to.messages()).thenReturn(toMessages);
        return new BrokerRelay(gateway).logLink(sourceCluster, SOURCE, targetCluster);
    }

    private static Message record(long offset, Set<MessagePart> truncated) {
        return new Message(
                new MessageRef(SOURCE, Shard.partition(PartitionId.of("2")), String.valueOf(offset)),
                MessageHeaders.builder().key(Blob.of(new byte[] {1, 2})).build(),
                Map.of("trace", new PropertyValue.OfBytes(Blob.of(new byte[] {(byte) 0xff, 0}))),
                MessageBody.of(new byte[] {9}),
                truncated,
                Map.of());
    }

    private void browseReturns(Message... records) {
        when(fromMessages.browse(any(ResourceId.class), any(Scope.class), any(BrowseRequest.class)))
                .thenReturn(new BrowsePage(List.of(records), Optional.empty(), mock(Total.class)));
    }

    @Test
    void aPartitionIsReadFromAnOffsetAndNothingIsStaged() {
        browseReturns(record(40, Set.of()), record(41, Set.of()));

        List<Message> read = link.read(2, 40, 500);

        assertThat(read).hasSize(2);
        ArgumentCaptor<BrowseRequest> request = ArgumentCaptor.forClass(BrowseRequest.class);
        verify(fromMessages).browse(any(ResourceId.class), any(Scope.class), request.capture());
        assertThat(request.getValue().limit()).isEqualTo(500);
        assertThat(request.getValue().position())
                .isEqualTo(new Position.AtOffsets(Map.of(Shard.partition(PartitionId.of("2")), 40L)));
    }

    @Test
    void aRecordThatCameBackCutShortIsRefusedBecauseACopyMustBeExact() {
        browseReturns(record(40, Set.of(MessagePart.BODY)));

        assertThatThrownBy(() -> link.read(2, 40, 10))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("40")
                .hasMessageContaining("not read whole");
    }

    @Test
    void aRecordIsWrittenAsItWasReadToTheTargetTopic() {
        when(toMessages.send(any(SendTarget.class), any(Scope.class), any(OutboundMessage.class)))
                .thenReturn(SendReceipt.accepted());
        Message read = record(40, Set.of());

        link.write(TARGET, 3, read);

        ArgumentCaptor<OutboundMessage> sent = ArgumentCaptor.forClass(OutboundMessage.class);
        ArgumentCaptor<SendTarget> target = ArgumentCaptor.forClass(SendTarget.class);
        verify(toMessages).send(target.capture(), any(Scope.class), sent.capture());
        assertThat(sent.getValue()).isEqualTo(OutboundMessage.copyOf(read));
        assertThat(target.getValue())
                .isEqualTo(new SendTarget.ToDestination(TARGET, Optional.empty(), Optional.of(PartitionId.of("3"))));
    }

    @Test
    void aWriteTheBrokerNeverConfirmedIsInDoubt() {
        when(toMessages.send(any(SendTarget.class), any(Scope.class), any(OutboundMessage.class)))
                .thenThrow(new BrokerException(
                        Status.UNAVAILABLE, ErrorInfo.of(ErrorReasons.UNREACHABLE), Dispatch.IN_DOUBT, null, "lost"));

        assertThatThrownBy(() -> link.write(TARGET, null, record(40, Set.of())))
                .isInstanceOf(SendInDoubtException.class);
    }
}
