package io.github.sudoitir.rahdar.feature.transfer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.PropertyValue;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings;
import io.github.sudoitir.rahdar.feature.messages.FilterGovernance;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunRepository;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerRelay;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.LogLink;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** The collaborators of {@link LogTransferService} as mocks, set up for a Kafka cluster that answers everything. */
final class LogTransferFixture {

    static final String TOPIC = "kafka.topic/orders";
    static final String COPY = "kafka.topic/orders-copy";

    final UUID source = UUID.randomUUID();
    final UUID target = UUID.randomUUID();
    final TransferRunRepository runs = mock(TransferRunRepository.class);
    final LogCursors cursors = mock(LogCursors.class);
    final LogCopyRunner runner = mock(LogCopyRunner.class);
    final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    final ClusterKinds kinds = mock(ClusterKinds.class);
    final ClusterEnvironmentIndex clusters = mock(ClusterEnvironmentIndex.class);
    final SystemExtensions extensions = mock(SystemExtensions.class);
    final BrokerMessages messages = mock(BrokerMessages.class);
    final BrokerRelay relay = mock(BrokerRelay.class);
    final DeadLetterMappings mappings = mock(DeadLetterMappings.class);
    final DeadLetterConventions conventions = mock(DeadLetterConventions.class);
    final FilterGovernance governance = mock(FilterGovernance.class);
    final OperationGate gate = mock(OperationGate.class);
    final OperatorHandoff handoff = mock(OperatorHandoff.class);
    final ActorResolver actors = mock(ActorResolver.class);
    final SettingsService settings = mock(SettingsService.class);
    final ReplicaRegistry replicas = mock(ReplicaRegistry.class);
    final LogBounds bounds = mock(LogBounds.class);
    final LogLink link = mock(LogLink.class);
    final DeadLetterOrigins origins = mock(DeadLetterOrigins.class);
    final JsonMapper json = JsonMapper.builder().build();
    final Actor actor = new Actor("alice", null, null, UUID.randomUUID(), null);
    final LogTransferService service = new LogTransferService(
            runs,
            cursors,
            runner,
            access,
            kinds,
            clusters,
            extensions,
            messages,
            relay,
            mappings,
            governance,
            gate,
            handoff,
            actors,
            settings,
            replicas,
            json,
            conventions);

    LogTransferFixture() {
        when(kinds.partitioned(any(), any())).thenReturn(true);
        when(kinds.systemId(any())).thenReturn("kafka");
        when(kinds.systemName(any())).thenReturn("Kafka");
        when(governance.clearAccess(any(), any())).thenReturn(true);
        when(actors.resolve()).thenReturn(actor);
        when(runs.save(any())).thenAnswer(call -> call.getArgument(0));
        when(extensions.require(any(), eq(LogBounds.class))).thenReturn(bounds);
        when(extensions.forCluster(any(), eq(LogBounds.class))).thenReturn(Optional.of(bounds));
        when(relay.logLink(any(), any(), any())).thenReturn(link);
        when(clusters.labelOf(any())).thenReturn("a-cluster");
        when(settings.intValue(BrokerSettings.BULK_CAP)).thenReturn(1_000_000);
        when(mappings.mappingOf(any(), any())).thenReturn(Optional.empty());
        when(conventions.nameOrigin(any(), any())).thenReturn(Optional.empty());
        when(origins.originTopic(any())).thenAnswer(call -> {
            Map<String, byte[]> headers = call.getArgument(0);
            return Optional.ofNullable(headers.get("origin")).map(String::new);
        });
    }

    /** The partitions of a topic as {@code start..end} pairs, in partition order. */
    static TreeMap<Integer, Bounds> ends(long... startEnd) {
        TreeMap<Integer, Bounds> out = new TreeMap<>();
        for (int i = 0; i < startEnd.length; i += 2) {
            out.put(i / 2, new Bounds(startEnd[i], startEnd[i + 1]));
        }
        return out;
    }

    void sourceHas(TreeMap<Integer, Bounds> partitions) {
        when(bounds.partitions(source, ResourceId.parse(TOPIC))).thenReturn(partitions);
    }

    void targetHas(String topic, TreeMap<Integer, Bounds> partitions) {
        when(bounds.partitions(target, ResourceId.parse(topic))).thenReturn(partitions);
    }

    void withOrigins() {
        when(extensions.forCluster(any(), eq(DeadLetterOrigins.class))).thenReturn(Optional.of(origins));
    }

    Operator operator() {
        return new Operator(mock(RahdarPrincipal.class), actor, null);
    }

    static Message record(long offset, String origin) {
        Map<String, PropertyValue> properties =
                origin == null ? Map.of() : Map.of("origin", new PropertyValue.OfBytes(Blob.utf8(origin)));
        return new Message(
                new MessageRef(ResourceId.parse(TOPIC), Shard.partition(PartitionId.of("0")), String.valueOf(offset)),
                MessageHeaders.builder().build(),
                properties,
                MessageBody.of(new byte[] {1}),
                Set.of(),
                Map.of());
    }
}
