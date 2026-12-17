package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.MessageVerifier.Presence;
import io.github.sudoitir.rahdar.feature.sql.MessageVerifier.Verdict;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsePage;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** "Is this indexed message still on its queue?" is answered from the broker, and never with false certainty. */
class MessageVerifierTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    private static final UUID NODE = UUID.fromString("00000000-0000-0000-0000-0000000000c2");

    private final ClusterDirectory nodes = mock(ClusterDirectory.class);
    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final ClusterAccessGuard guard = mock(ClusterAccessGuard.class);
    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final LogTargets logs = mock(LogTargets.class);
    private final MessageVerifier verifier = new MessageVerifier(nodes, snapshots, guard, messages, logs);

    private void nodeWithQueue() {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(NODE);
        when(node.getName()).thenReturn("primary");
        when(nodes.nodes(CLUSTER)).thenReturn(List.of(node));
        QueueSnapshot queue = mock(QueueSnapshot.class);
        when(queue.queueName()).thenReturn("orders");
        when(snapshots.forNode(NODE)).thenReturn(List.of(queue));
    }

    private static BrowsedMessage message(String id) {
        BrowsedMessage m = mock(BrowsedMessage.class);
        when(m.messageId()).thenReturn(id);
        return m;
    }

    private void browses(List<BrowsedMessage> read) {
        when(messages.browse(eq(CLUSTER), eq(NODE), eq("orders"), eq(1), anyInt(), any()))
                .thenReturn(new BrowsePage(read, (long) read.size()));
    }

    @Test
    void aMessageWhoseTextIdIsOnThePageIsPresent() {
        nodeWithQueue();
        browses(List.of(message("7"), message("42")));

        Verdict verdict = verifier.verify(CLUSTER, NODE, "orders", 42L, 1_700_000_000_000L);

        assertThat(verdict.presence()).isEqualTo(Presence.PRESENT);
        assertThat(verdict.detail()).contains("primary");
        verify(messages).browse(CLUSTER, NODE, "orders", 1, BrokerMessages.PAGE_CAP, "AMQTimestamp = 1700000000000");
    }

    @Test
    void aMessageNotOnAShortPageIsGone() {
        nodeWithQueue();
        browses(List.of(message("7")));

        Verdict verdict = verifier.verify(CLUSTER, NODE, "orders", 42L, 5L);

        assertThat(verdict.presence()).isEqualTo(Presence.GONE);
        assertThat(verdict.detail()).contains("consumed, moved, or expired");
    }

    @Test
    void aMessageNotOnAFullPageIsUnknownNotGone() {
        nodeWithQueue();
        browses(IntStream.range(0, BrokerMessages.PAGE_CAP)
                .mapToObj(i -> message("other-" + i))
                .toList());

        Verdict verdict = verifier.verify(CLUSTER, NODE, "orders", 42L, 5L);

        assertThat(verdict.presence()).isEqualTo(Presence.UNKNOWN);
        assertThat(verdict.detail()).contains("proves nothing");
    }

    @Test
    void withoutATimestampTheQueueIsReadWithNoSelector() {
        nodeWithQueue();
        browses(List.of(message("42")));

        verifier.verify(CLUSTER, NODE, "orders", 42L, 0L);

        verify(messages).browse(CLUSTER, NODE, "orders", 1, BrokerMessages.PAGE_CAP, null);
    }

    @Test
    void aSystemWithNoSelectorsCannotBeAskedAboutOneMessage() {
        when(logs.applies(CLUSTER)).thenReturn(true);

        Verdict verdict = verifier.verify(CLUSTER, NODE, "orders", 42L, 5L);

        assertThat(verdict.presence()).isEqualTo(Presence.UNKNOWN);
        assertThat(verdict.detail()).contains("no selectors");
        verify(messages, never()).browse(any(), any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void aNodeThatLeftTheClusterIsUnknown() {
        when(nodes.nodes(CLUSTER)).thenReturn(List.of());

        Verdict verdict = verifier.verify(CLUSTER, NODE, "orders", 42L, 5L);

        assertThat(verdict.presence()).isEqualTo(Presence.UNKNOWN);
        assertThat(verdict.detail()).contains("no longer part of this cluster");
    }

    @Test
    void aQueueThatLeftTheNodeIsUnknownAndNamesTheQueue() {
        nodeWithQueue();
        when(snapshots.forNode(NODE)).thenReturn(List.of());

        Verdict verdict = verifier.verify(CLUSTER, NODE, "orders", 42L, 5L);

        assertThat(verdict.presence()).isEqualTo(Presence.UNKNOWN);
        assertThat(verdict.detail()).contains("orders").contains("primary");
    }

    @Test
    void aBrokerThatFailsToAnswerIsUnknownWithItsOwnWords() {
        nodeWithQueue();
        when(messages.browse(eq(CLUSTER), eq(NODE), eq("orders"), eq(1), anyInt(), any()))
                .thenThrow(new IllegalStateException("The broker did not answer."));

        Verdict verdict = verifier.verify(CLUSTER, NODE, "orders", 42L, 5L);

        assertThat(verdict.presence()).isEqualTo(Presence.UNKNOWN);
        assertThat(verdict.detail()).isEqualTo("The broker did not answer.");
    }
}
