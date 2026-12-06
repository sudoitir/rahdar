package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.stream.StreamTickets;
import io.github.sudoitir.rahdar.kernel.stream.UserStreamHub;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A tail counts toward the caller's open streams, and gives the slot back when it stops. */
class LogTailsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String PAYLOAD =
            "{\"log\":\"kafka.topic/orders\",\"subscription\":false,\"next\":{\"0\":0},\"filter\":null}";

    private final StreamTickets tickets = mock(StreamTickets.class);
    private final LogTail.Sink sink = new LogTail.Sink() {
        @Override
        public void send(String frame, Object payload) {}

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void complete() {}
    };
    private LogTails tails;

    @BeforeEach
    void setUp() {
        SystemExtensions extensions = mock(SystemExtensions.class);
        LogBounds bounds = mock(LogBounds.class);
        when(bounds.of(any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(new LogBounds.Bounds(0, 0));
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(bounds);
        ContentPolicy policy = mock(ContentPolicy.class);
        when(policy.context(any(), anyString(), anyString())).thenReturn(new GovernContext(CLUSTER, "orders", true));
        ActorResolver actors = mock(ActorResolver.class);
        when(actors.resolve()).thenReturn(mock(Actor.class));
        when(tickets.currentOwner()).thenReturn("alice");
        when(tickets.redeem(any(), any(), anyString(), any()))
                .thenAnswer(call -> Optional.of(new StreamTickets.Ticket(LogTails.KIND, PAYLOAD)));
        tails = new LogTails(
                mock(ClusterAccessGuard.class),
                extensions,
                mock(LogFilterScan.class),
                mock(FilterGovernance.class),
                new MessagePredicate(),
                policy,
                mock(BrokerMessages.class),
                new MessageProperties(5000, Duration.ofSeconds(30)),
                tickets,
                actors,
                mock(ClearViewAudit.class));
    }

    @AfterEach
    void stop() {
        tails.closePolls();
    }

    @Test
    void aUserMayFollowAtMostTheStreamCapAndAStoppedTailGivesItsSlotBack() {
        List<LogTails.Running> running = new ArrayList<>();
        for (int i = 0; i < UserStreamHub.MAX_STREAMS_PER_USER; i++) {
            running.add(tails.open(CLUSTER, UUID.randomUUID(), sink).orElseThrow());
        }

        assertThatThrownBy(() -> tails.open(CLUSTER, UUID.randomUUID(), sink))
                .isInstanceOf(TooManyTailsException.class)
                .hasMessageContaining(String.valueOf(UserStreamHub.MAX_STREAMS_PER_USER));
        assertThat(LogTails.problemFor(new TooManyTailsException(5)).getStatus())
                .isEqualTo(429);

        running.getFirst().stop();
        running.getFirst().stop();

        assertThat(tails.open(CLUSTER, UUID.randomUUID(), sink)).isPresent();
        assertThatThrownBy(() -> tails.open(CLUSTER, UUID.randomUUID(), sink))
                .isInstanceOf(TooManyTailsException.class);
    }

    @Test
    void anotherUsersTailsAreCountedApart() {
        for (int i = 0; i < UserStreamHub.MAX_STREAMS_PER_USER; i++) {
            tails.open(CLUSTER, UUID.randomUUID(), sink).orElseThrow();
        }
        when(tickets.currentOwner()).thenReturn("bob");

        assertThat(tails.open(CLUSTER, UUID.randomUUID(), sink)).isPresent();
    }
}
