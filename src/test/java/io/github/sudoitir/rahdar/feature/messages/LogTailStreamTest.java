package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailTicketView;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.stream.StreamTickets;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Following a RabbitMQ stream: one partition 0 from the end, and the end stated as an estimate when it is one. */
class LogTailStreamTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final ResourceId STREAM = ResourceId.of("rabbitmq.stream", "%2F", "events");

    private final StreamTickets tickets = mock(StreamTickets.class);
    private final LogBounds bounds = mock(LogBounds.class);
    private LogTails tails;

    private LogTails tails(LogBounds.Bounds streamBounds) {
        SystemExtensions extensions = mock(SystemExtensions.class);
        when(bounds.of(any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(streamBounds);
        // A stream is one log: the default listing is partition 0 alone.
        when(bounds.partitions(any(), any())).thenCallRealMethod();
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(bounds);
        when(tickets.currentOwner()).thenReturn("alice");
        when(tickets.issue(any(), anyString(), anyString(), anyString())).thenReturn(UUID.randomUUID());
        tails = new LogTails(
                mock(ClusterAccessGuard.class),
                extensions,
                mock(LogFilterScan.class),
                mock(FilterGovernance.class),
                new MessagePredicate(),
                mock(ContentPolicy.class),
                mock(BrokerMessages.class),
                new MessageProperties(5000, Duration.ofSeconds(30)),
                tickets,
                mock(ActorResolver.class),
                mock(ClearViewAudit.class));
        return tails;
    }

    @AfterEach
    void stop() {
        if (tails != null) {
            tails.closePolls();
        }
    }

    @Test
    void aStreamIsFollowedFromItsEndAsPartitionZero() {
        LogTailTicketView view =
                tails(new LogBounds.Bounds(10, 42)).prepare(CLUSTER, STREAM, ResourceClass.SUBSCRIPTION, null, null);

        assertThat(view.partitions()).containsExactly(0);
        assertThat(view.endEstimated()).isFalse();
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(tickets).issue(any(), anyString(), payload.capture(), anyString());
        assertThat(payload.getValue()).contains("\"next\":{\"0\":42}").contains("\"subscription\":true");
    }

    @Test
    void anEndTheStreamDidNotReportIsStatedAsAnEstimate() {
        LogTailTicketView view =
                tails(new LogBounds.Bounds(10, 42, true)).prepare(CLUSTER, STREAM, ResourceClass.SUBSCRIPTION, 0, null);

        assertThat(view.endEstimated()).isTrue();
    }

    @Test
    void aStreamHasNoOtherPartition() {
        LogTails t = tails(new LogBounds.Bounds(0, 0));

        assertThatThrownBy(() -> t.prepare(CLUSTER, STREAM, ResourceClass.SUBSCRIPTION, 3, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no partition 3");
    }
}
