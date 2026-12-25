package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.messaging.Denominator;
import io.github.sudoitir.openbroker.messaging.MessageField;
import io.github.sudoitir.openbroker.messaging.MessageFilter;
import io.github.sudoitir.openbroker.messaging.Messages;
import io.github.sudoitir.openbroker.messaging.Total;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.support.Targets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A count that the broker may have ended before the end of the queue never reaches an operator as exact. */
class BrokerMessagesLongQueueTest {

    private static final int WITHIN = 200;
    private static final String FILTER = "region = 'eu'";

    private final UUID clusterId = UUID.randomUUID();
    private final UUID nodeId = UUID.randomUUID();
    private final ClusterConnection connection = Targets.target().connection();
    private final Messages sdk = mock(Messages.class);
    private final WholeQueueReads whole = mock(WholeQueueReads.class);
    private BrokerMessages messages;

    @BeforeEach
    void setUp() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        when(gateway.cluster(clusterId)).thenReturn(connection);
        when(connection.messages()).thenReturn(sdk);
        when(whole.system()).thenReturn("artemis");
        when(whole.countsWithin(clusterId, nodeId, "orders")).thenReturn(OptionalInt.of(WITHIN));
        messages = new BrokerMessages(gateway, new SystemExtensions(mock(NodeDirectory.class), List.of(whole)));
    }

    private void brokerCounts(long matching, long all) {
        when(sdk.count(any(ResourceId.class), any(Scope.class), any())).thenAnswer(call -> {
            Optional<?> filter = call.getArgument(2);
            return Partial.complete(
                    new Total(
                            filter.isPresent() ? Denominator.MATCHING : Denominator.ALL,
                            Count.exact(filter.isPresent() ? matching : all)),
                    List.of());
        });
    }

    private void theQueueHolds(int matching) {
        when(whole.ids(eq(clusterId), eq(nodeId), eq("orders"), any(MessageFilter.class), anyInt()))
                .thenAnswer(call -> IntStream.range(0, Math.min(matching, call.<Integer>getArgument(4)))
                        .mapToObj(String::valueOf)
                        .collect(Collectors.toSet()));
    }

    @Test
    void aZeroOnALongQueueIsCheckedAgainstTheWholeQueueAndNotAgainstABrowser() {
        brokerCounts(0, 5000);
        theQueueHolds(3);

        assertThat(messages.count(clusterId, nodeId, "orders", FILTER)).isEqualTo(3);
        verify(sdk, never()).browse(any(), any(), any());
    }

    @Test
    void moreThanAreReadIsUnknownAndNotANumber() {
        brokerCounts(10, 50_000);
        theQueueHolds(20_000);

        assertThat(messages.countIfExact(clusterId, nodeId, "orders", FILTER)).isEmpty();
    }

    /** The setting could not be read, or says that the broker looks at nothing. */
    @Test
    void whereTheBrokerStopsIsNotKnownSoItsCountIsNotTaken() {
        when(whole.countsWithin(clusterId, nodeId, "orders")).thenReturn(OptionalInt.empty());
        brokerCounts(900, 1000);
        theQueueHolds(1000);

        assertThat(messages.count(clusterId, nodeId, "orders", FILTER)).isEqualTo(1000);
    }

    @Test
    void aCountAboveWhatALimitedBrokerLooksAtIsTaken() {
        brokerCounts(50_000, 60_000);

        assertThat(messages.count(clusterId, nodeId, "orders", FILTER)).isEqualTo(50_000);
        verify(whole, never()).ids(any(), any(), any(), any(), anyInt());
    }

    @Test
    void aQueueTheBrokerLooksAtWhollyIsNotReadAgain() {
        brokerCounts(0, WITHIN);

        assertThat(messages.count(clusterId, nodeId, "orders", FILTER)).isZero();
        verify(whole, never()).ids(any(), any(), any(), any(), anyInt());
    }

    /** The broker cuts a very long address short, so it can answer with one that is known already. */
    @Test
    void lookingForOriginsEndsWhenTheBrokerNamesOnlyKnownOnes() {
        brokerCounts(0, 5000);
        when(sdk.countBy(any(ResourceId.class), any(Scope.class), any()))
                .thenReturn(Partial.complete(Map.of("a", 200L), List.of()));
        when(whole.originsBeside(eq(clusterId), eq(nodeId), eq("orders"), any()))
                .thenReturn(Set.of("b", "cut, + 9 more"));

        assertThat(messages.countBy(clusterId, nodeId, "orders", MessageField.header("origin")))
                .containsOnlyKeys("a", "b", "cut, + 9 more");
    }
}
