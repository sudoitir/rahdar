package io.github.sudoitir.rahdar.system.artemis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BulkResult;
import io.github.sudoitir.rahdar.platform.broker.ChangeInDoubtException;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator.QueueLocation;
import io.github.sudoitir.rahdar.support.Unanswered;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Expiring messages by their text ids and by filter acts on the queue of the node asked, and only on it. */
class ArtemisExpiryTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
    private static final UUID NODE = UUID.fromString("00000000-0000-0000-0000-0000000000e2");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-0000000000e3");

    private final ArtemisNodes nodes = mock(ArtemisNodes.class);
    private final MessageOperations ops = mock(MessageOperations.class);
    private final QueueLocator locator = mock(QueueLocator.class);
    private final ArtemisNode client = mock(ArtemisNode.class);
    private final ArtemisExpiry expiry = new ArtemisExpiry(nodes, ops, locator);

    private String mbean() {
        return MBeanNames.queue("broker", "orders.address", "orders", "ANYCAST");
    }

    private void located() {
        when(nodes.on(CLUSTER, NODE)).thenReturn(client);
        when(client.resolveBrokerObjectName()).thenReturn("broker");
        when(locator.locate(CLUSTER, "orders"))
                .thenReturn(List.of(
                        new QueueLocation(OTHER, "orders", "elsewhere", "MULTICAST", 1L),
                        new QueueLocation(NODE, "orders", "orders.address", "ANYCAST", 5L)));
    }

    @Test
    void messagesAreExpiredByTheirNumbersOnTheQueueOfTheNodeAsked() {
        located();
        when(ops.expireByIds(client, mbean(), List.of(7L, 9L))).thenReturn(new BulkResult(2, List.of(), null));

        BulkResult result = expiry.byIds(CLUSTER, NODE, "orders", List.of("7", " 9 "));

        assertThat(expiry.system()).isEqualTo("artemis");
        assertThat(result.affected()).isEqualTo(2);
    }

    @Test
    void anIdThatIsNotANumberIsRefusedBeforeAnythingIsExpired() {
        located();

        assertThatThrownBy(() -> expiry.byIds(CLUSTER, NODE, "orders", List.of("7", "ID:abc")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ID:abc");
        verify(ops, never()).expireByIds(any(), any(), any());
    }

    @Test
    void aFilterIsPassedAsGivenAndABlankOneAsEmpty() {
        located();
        when(ops.expireByFilter(client, mbean(), "region = 'eu'")).thenReturn(4L);
        when(ops.expireByFilter(client, mbean(), "")).thenReturn(9L);

        assertThat(expiry.byFilter(CLUSTER, NODE, "orders", "region = 'eu'")).isEqualTo(4);
        assertThat(expiry.byFilter(CLUSTER, NODE, "orders", null)).isEqualTo(9);
    }

    @Test
    void aQueueThatIsNotOnTheNodeIsNotFound() {
        when(nodes.on(CLUSTER, NODE)).thenReturn(client);
        when(locator.locate(eq(CLUSTER), eq("orders")))
                .thenReturn(List.of(new QueueLocation(OTHER, "orders", "a", "ANYCAST", 1L)));

        assertThatThrownBy(() -> expiry.byFilter(CLUSTER, NODE, "orders", "x = 1"))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void anExpiryTheBrokerDidNotConfirmIsInDoubt() {
        located();
        when(ops.expireByIds(any(), any(), any()))
                .thenThrow(BrokerFailures.translate(Unanswered.timeout(Dispatch.IN_DOUBT)));

        assertThatThrownBy(() -> expiry.byIds(CLUSTER, NODE, "orders", List.of("7")))
                .isInstanceOf(ChangeInDoubtException.class);
    }
}
