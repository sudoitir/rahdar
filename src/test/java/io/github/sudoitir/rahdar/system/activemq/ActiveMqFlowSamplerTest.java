package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.FlowSampler.FlowMember;
import io.github.sudoitir.rahdar.platform.broker.FlowSampler.FlowSample;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ActiveMqFlowSamplerTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final ActiveMqFlowSampler sampler = new ActiveMqFlowSampler(gateway, directory);
    private final Map<KindId, List<Resource>> held = Map.of(
            ActiveMqKinds.CONNECTION, new ArrayList<>(),
            ActiveMqKinds.CONSUMER, new ArrayList<>(),
            ActiveMqKinds.PRODUCER, new ArrayList<>());

    @BeforeEach
    void cluster() {
        ClusterConnection connection = mock(ClusterConnection.class);
        Resources resources = mock(Resources.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.resources()).thenReturn(resources);
        when(resources.read(any(ResourceQuery.class)))
                .thenAnswer(call -> Partial.complete(
                        new ResourcePage(
                                held.get(((ResourceQuery) call.getArgument(0))
                                        .kind()
                                        .orElseThrow()),
                                Optional.empty()),
                        List.of()));
        ClusterNode broker = mock(ClusterNode.class);
        when(broker.getName()).thenReturn("primary");
        when(broker.getNativeNodeId()).thenReturn("broker-b");
        when(directory.nodes(CLUSTER)).thenReturn(List.of(broker));
    }

    @Test
    void aWriterAndAReaderOfAQueueBothNameTheQueue() {
        client(ActiveMqKinds.PRODUCER, "shop", ActiveMqKinds.QUEUE, "orders", null);
        client(ActiveMqKinds.CONSUMER, "billing", ActiveMqKinds.QUEUE, "orders", null);

        FlowSample sample = sampler.sample(CLUSTER, NODE, 10);

        assertThat(sample.producers())
                .extracting(FlowMember::clientId, FlowMember::destination, FlowMember::subscription)
                .containsExactly(tuple("shop", "orders", "orders"));
        assertThat(sample.consumers())
                .extracting(FlowMember::clientId, FlowMember::destination, FlowMember::subscription)
                .containsExactly(tuple("billing", null, "orders"));
        assertThat(sample.consumers().getFirst().remoteAddress()).isEqualTo("tcp://10.0.0.5:4000");
        assertThat(sample.errorKind()).isNull();
    }

    @Test
    void aTopicsReaderIsNamedByItsDurableSubscriptionWhenItHasOne() {
        client(ActiveMqKinds.CONSUMER, "audit", ActiveMqKinds.TOPIC, "events", "all/of it");
        client(ActiveMqKinds.CONSUMER, "screen", ActiveMqKinds.TOPIC, "events", null);

        assertThat(sampler.sample(CLUSTER, NODE, 10).consumers())
                .extracting(FlowMember::destination, FlowMember::subscription)
                .containsExactly(tuple("events", "events/audit/all%2Fof%20it"), tuple("events", null));
    }

    @Test
    void leavesOutTemporaryQueuesAndTheBrokersOwnConnectorsInsideTheCluster() {
        client(ActiveMqKinds.CONSUMER, "shop", ActiveMqKinds.QUEUE, "ID:host-1-2:1:1", null);
        client(ActiveMqKinds.CONSUMER, "NC_broker-b_inbound_broker-a", ActiveMqKinds.QUEUE, "orders", null);
        client(ActiveMqKinds.PRODUCER, "NC_broker-b_outbound", ActiveMqKinds.QUEUE, "orders", null);
        client(ActiveMqKinds.CONSUMER, "NC_elsewhere_inbound_broker-a", ActiveMqKinds.QUEUE, "orders", null);

        FlowSample sample = sampler.sample(CLUSTER, NODE, 10);

        assertThat(sample.producers()).isEmpty();
        assertThat(sample.consumers())
                .extracting(FlowMember::clientId)
                .containsExactly("NC_elsewhere_inbound_broker-a");
    }

    @Test
    void aCompositeDestinationIsEachOfWhatItNames() {
        client(ActiveMqKinds.CONSUMER, "audit", ActiveMqKinds.QUEUE, "orders,topic://events,queue://payroll", null);

        assertThat(sampler.sample(CLUSTER, NODE, 10).consumers())
                .extracting(FlowMember::destination, FlowMember::subscription)
                .containsExactly(tuple(null, "orders"), tuple("events", null), tuple(null, "payroll"));
    }

    @Test
    void aClientWhoseConnectionIsNotInTheListKeepsItsName() {
        client(ActiveMqKinds.CONSUMER, "billing", ActiveMqKinds.QUEUE, "orders", null);
        held.get(ActiveMqKinds.CONNECTION).clear();

        assertThat(sampler.sample(CLUSTER, NODE, 10).consumers())
                .extracting(FlowMember::clientId)
                .containsExactly("billing");
    }

    @Test
    void saysThatTheCapCutTheRead() {
        client(ActiveMqKinds.CONSUMER, "a", ActiveMqKinds.QUEUE, "orders", null);
        client(ActiveMqKinds.CONSUMER, "b", ActiveMqKinds.QUEUE, "orders", null);

        FlowSample sample = sampler.sample(CLUSTER, NODE, 1);

        assertThat(sample.consumers()).hasSize(1);
        assertThat(sample.consumersTotal()).isEqualTo(2);
    }

    private void client(KindId kind, String clientId, KindId destinationKind, String destination, String durable) {
        String connection = "c-" + clientId;
        held.get(ActiveMqKinds.CONNECTION)
                .add(resource(
                        ActiveMqKinds.CONNECTION,
                        ResourcePath.of(connection),
                        Attributes.builder()
                                .put(StandardAttributes.CLIENT_ID, clientId)
                                .put(StandardAttributes.REMOTE_ADDRESS, "tcp://10.0.0.5:4000")));
        Attributes.Builder row = Attributes.builder()
                .put(StandardAttributes.PARENT, new ResourceId(ActiveMqKinds.CONNECTION, ResourcePath.of(connection)))
                .put(StandardAttributes.DESTINATION, new ResourceId(destinationKind, ResourcePath.of(destination)));
        row.putRaw(ActiveMqKinds.CLIENT_ID, clientId);
        if (durable != null) {
            row.putRaw(ActiveMqKinds.SUBSCRIPTION_NAME, durable);
        }
        held.get(kind).add(resource(kind, ResourcePath.of(clientId, "1"), row));
    }

    private static Resource resource(KindId kind, ResourcePath path, Attributes.Builder attributes) {
        return new Resource(new ResourceId(kind, path), attributes.build(), List.of(), List.of(), Instant.EPOCH);
    }
}
