package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The dead-letter view lists the shared queue always, and the per-origin queues the broker holds. */
class ActiveMqDeadLetterDestinationsTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
    private static final UUID NODE = UUID.fromString("00000000-0000-0000-0000-0000000000d2");

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final ClusterConnection connection = mock(ClusterConnection.class);
    private final Resources resources = mock(Resources.class);
    private final ActiveMqDeadLetterDestinations destinations = new ActiveMqDeadLetterDestinations(gateway);

    private static Resource queue(String name) {
        Resource resource = mock(Resource.class);
        when(resource.id()).thenReturn(new ResourceId(ActiveMqKinds.QUEUE, ResourcePath.of(name)));
        return resource;
    }

    private static Partial<ResourcePage> page(Optional<String> next, String... names) {
        List<Resource> items = Arrays.stream(names)
                .map(ActiveMqDeadLetterDestinationsTest::queue)
                .toList();
        return Partial.complete(new ResourcePage(items, next), List.of());
    }

    private void cluster() {
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.resources()).thenReturn(resources);
    }

    @Test
    void theSharedQueueIsAlwaysADeadLetterDestinationAndIndividualOnesFollowAcrossPages() {
        cluster();
        Partial<ResourcePage> first = page(Optional.of("next"), "ActiveMQ.DLQ", "ActiveMQ.DLQ.Queue.orders");
        Partial<ResourcePage> second =
                page(Optional.empty(), "ActiveMQ.DLQ.Queue.billing", "ActiveMQ.DLQ.Topic.events");
        when(resources.read(any(ResourceQuery.class))).thenReturn(first, second);

        Optional<Map<String, String>> found = destinations.defaults(CLUSTER, NODE);

        assertThat(destinations.system()).isEqualTo("activemq");
        assertThat(found)
                .hasValueSatisfying(kinds -> assertThat(kinds)
                        .containsOnly(
                                Map.entry("ActiveMQ.DLQ", "dead-letter"),
                                Map.entry("ActiveMQ.DLQ.Queue.orders", "dead-letter"),
                                Map.entry("ActiveMQ.DLQ.Queue.billing", "dead-letter")));
    }

    @Test
    void aBrokerWithNoIndividualQueuesStillHasTheSharedOne() {
        cluster();
        when(resources.read(any(ResourceQuery.class))).thenReturn(page(Optional.empty()));

        assertThat(destinations.defaults(CLUSTER, NODE))
                .hasValueSatisfying(kinds -> assertThat(kinds).containsOnlyKeys("ActiveMQ.DLQ"));
    }

    @Test
    void aBrokerThatCannotBeReadIsUnreadNotEmpty() {
        cluster();
        when(resources.read(any(ResourceQuery.class)))
                .thenThrow(new BrokerException(
                        Status.UNAVAILABLE, ErrorInfo.of(ErrorReasons.UNREACHABLE), Dispatch.NOT_SENT, null, "down"));

        assertThat(destinations.defaults(CLUSTER, NODE)).isEmpty();
    }

    @Test
    void theNamesAreQueuesWithNoDestinationAboveThem() {
        assertThat(destinations.resourceClass()).isEqualTo(ResourceClass.SUBSCRIPTION);
    }
}
