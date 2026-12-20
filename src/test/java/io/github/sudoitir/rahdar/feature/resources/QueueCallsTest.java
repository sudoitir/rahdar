package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.openbroker.operation.Operation;
import io.github.sudoitir.openbroker.operation.Operations;
import io.github.sudoitir.rahdar.feature.resources.LifecycleRequests.CreateDestinationRequest;
import io.github.sudoitir.rahdar.feature.resources.LifecycleRequests.CreateSubscriptionRequest;
import io.github.sudoitir.rahdar.platform.broker.BrokerTarget;
import io.github.sudoitir.rahdar.support.Targets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** What a create sends each system: only what its driver accepts, and the same check in a dry run. */
class QueueCallsTest {

    private static Operation.Create sent(BrokerTarget node) {
        ArgumentCaptor<Operation> operation = ArgumentCaptor.forClass(Operation.class);
        verify(node.connection().operations()).execute(any(ResourceId.class), operation.capture(), any(Scope.class));
        return (Operation.Create) operation.getValue();
    }

    @Test
    void aClassicQueueIsCreatedWithItsDurabilityAlone() {
        BrokerTarget node = Targets.classicTarget();
        CreateSubscriptionRequest request =
                new CreateSubscriptionRequest("activemq.queue", "orders", null, Map.of("durable", true));

        QueueCalls.createQueue(node, request);

        assertThat(sent(node).attributes().asMap().keySet()).containsExactly(StandardAttributes.DURABLE.name());
    }

    @Test
    void aClassicTopicIsCreatedWithItsDurabilityAlone() {
        BrokerTarget node = Targets.classicTarget();

        QueueCalls.createAddress(node, new CreateDestinationRequest("activemq.topic", "news", Map.of()));

        assertThat(sent(node).attributes().asMap().keySet()).containsExactly(StandardAttributes.DURABLE.name());
    }

    @Test
    void anArtemisQueueStillCarriesItsAddressAndRoutingType() {
        BrokerTarget node = Targets.target();
        CreateSubscriptionRequest request = LifecycleFixtures.createQueue(
                "orders.addr", "orders", "ANYCAST", true, null, null, null, null, null, null, null);

        QueueCalls.createQueue(node, request);

        assertThat(sent(node).attributes().asMap().keySet())
                .contains(StandardAttributes.DESTINATION.name(), "artemis.routing_type");
    }

    @Test
    void aClassicDryRunAsksTheDriverAndAnArtemisOneDoesNot() {
        BrokerTarget classic = Targets.classicTarget();
        BrokerTarget artemis = Targets.target();
        CreateSubscriptionRequest request = new CreateSubscriptionRequest("activemq.queue", "orders", null, Map.of());

        QueueCalls.previewCreateQueue(classic, request);
        QueueCalls.previewCreateQueue(artemis, request);

        Operations asked = classic.connection().operations();
        verify(asked).preview(any(ResourceId.class), any(Operation.Create.class), any(Scope.class));
        verify(artemis.connection().operations(), never()).preview(any(), any(), eq(artemis.scope()));
    }

    @Test
    void aSubscriptionWithoutADestinationSaysSoWhereOneIsNeeded() {
        CreateSubscriptionRequest request = new CreateSubscriptionRequest("artemis.queue", "q", null, Map.of());

        assertThatThrownBy(request::destinationName).hasMessageContaining("destination is needed");
    }
}
