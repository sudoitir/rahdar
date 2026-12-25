package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.FlowSampler;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What flow reads from one ActiveMQ Classic broker: who writes to and reads from each queue and topic. A writer sends
 * to a queue itself, with no address before it, so its row names the queue as destination and subscription both. A
 * writer that names its destination in each message is not in the broker's list. A network connector moves messages between brokers and is no application, so its clients are left out where the broker
 * at its other end is one of the same cluster.
 */
@Component
@RequiredArgsConstructor
class ActiveMqFlowSampler implements FlowSampler {

    static final String PRODUCERS_NOTE =
            "ActiveMQ lists only the producers bound to one destination: those that name it"
                    + " in each message, as most connection pools do, are not shown.";

    /** The broker answers with its whole list each time, so a page is large. */
    private static final int PAGE = 5000;

    /** How the name of a temporary queue or topic begins; one lasts as long as the connection that made it. */
    private static final String TEMPORARY = "ID:";

    private static final String QUEUE_PREFIX = "queue://";
    private static final String TOPIC_PREFIX = "topic://";

    private final BrokerGateway gateway;
    private final ClusterDirectory directory;

    /** What one listing found, and whether the cap cut it short. */
    private record Found(List<Resource> items, boolean truncated) {}

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    /** The broker counts what a consumer took and not what a producer sent. */
    @Override
    public boolean memberCounters() {
        return false;
    }

    @Override
    public String producersNote() {
        return PRODUCERS_NOTE;
    }

    @Override
    public boolean wildcardAddresses() {
        return true;
    }

    @Override
    public FlowSample sample(UUID clusterId, UUID nodeId, int rowCap) {
        ClusterConnection connection = gateway.cluster(clusterId);
        try {
            Found producers = readAll(connection, nodeId, ActiveMqKinds.PRODUCER, rowCap);
            Found consumers = readAll(connection, nodeId, ActiveMqKinds.CONSUMER, rowCap);
            Map<String, Resource> connections = new HashMap<>();
            if (!producers.items().isEmpty() || !consumers.items().isEmpty()) {
                readAll(connection, nodeId, ActiveMqKinds.CONNECTION, rowCap)
                        .items()
                        .forEach(c -> connections.put(c.id().name(), c));
            }
            List<String> brokers = directory.nodes(clusterId).stream()
                    .map(n -> n.getNativeNodeId() == null ? n.getName() : n.getNativeNodeId())
                    .toList();
            List<FlowMember> writing = members(producers, connections, brokers, true);
            List<FlowMember> reading = members(consumers, connections, brokers, false);
            return new FlowSample(
                    writing,
                    writing.size() + (producers.truncated() ? 1L : 0),
                    reading,
                    reading.size() + (consumers.truncated() ? 1L : 0),
                    List.of(),
                    null,
                    null);
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    private static List<FlowMember> members(
            Found found, Map<String, Resource> connections, List<String> brokers, boolean writing) {
        List<FlowMember> out = new ArrayList<>();
        for (Resource row : found.items()) {
            members(row, connections, writing).stream()
                    .filter(m -> !betweenBrokers(m.clientId(), brokers))
                    .forEach(out::add);
        }
        return out;
    }

    /**
     * Empty for a client without a destination of its own, such as one that answers on temporary queues; several for
     * a composite destination ({@code orders,topic://events}), which is one row for all it names.
     */
    private static List<FlowMember> members(Resource row, Map<String, Resource> connections, boolean writing) {
        Attributes a = row.attributes();
        Optional<ResourceId> destination = a.get(StandardAttributes.DESTINATION);
        if (destination.isEmpty()) {
            return List.of();
        }
        Attributes via = a.get(StandardAttributes.PARENT)
                .map(ResourceId::name)
                .map(connections::get)
                .map(Resource::attributes)
                .orElse(Attributes.empty());
        String clientId = via.get(StandardAttributes.CLIENT_ID)
                .or(() -> a.raw(ActiveMqKinds.CLIENT_ID).map(String::valueOf))
                .orElse(null);
        String id = String.join("/", row.id().path().segments());
        List<FlowMember> out = new ArrayList<>();
        for (String part : destination.get().name().split(",")) {
            boolean queue = part.startsWith(QUEUE_PREFIX)
                    || !part.startsWith(TOPIC_PREFIX)
                            && destination.get().kind().equals(ActiveMqKinds.QUEUE);
            String name = part.replaceFirst("^(queue|topic)://", "").trim();
            if (!name.isEmpty() && !name.startsWith(TEMPORARY)) {
                out.add(member(id + "/" + name, a, via, clientId, name, queue, writing));
            }
        }
        return out;
    }

    private static FlowMember member(
            String id, Attributes a, Attributes via, String clientId, String name, boolean queue, boolean writing) {
        return new FlowMember(
                id,
                clientId,
                a.get(StandardAttributes.PRINCIPAL)
                        .or(() -> via.get(StandardAttributes.PRINCIPAL))
                        .orElse(null),
                via.get(StandardAttributes.REMOTE_ADDRESS).orElse(null),
                via.get(StandardAttributes.PROTOCOL).orElse(null),
                queue && !writing ? null : name,
                queue ? name : durable(a, name, clientId),
                0,
                0);
    }

    /** The durable subscription a topic's consumer reads, by the path its listing gives it; null for one that is not. */
    private static String durable(Attributes consumer, String topic, String clientId) {
        String name = consumer.raw(ActiveMqKinds.SUBSCRIPTION_NAME)
                .map(String::valueOf)
                .orElse(null);
        if (name == null || clientId == null) {
            return null;
        }
        KindId kind = ActiveMqKinds.DURABLE_SUBSCRIPTION;
        return new ResourceId(kind, ResourcePath.of(topic, clientId, name))
                .format()
                .substring(kind.value().length() + 1);
    }

    /**
     * Whether a network connector between two brokers of this cluster gave the client id:
     * {@code <connector>_<broker>_inbound_<broker>} on the broker that sends, {@code <connector>_<broker>_outbound} on
     * the one that receives.
     */
    private static boolean betweenBrokers(String clientId, List<String> brokers) {
        return clientId != null
                && brokers.stream()
                        .anyMatch(b ->
                                clientId.contains("_" + b + "_inbound_") || clientId.endsWith("_" + b + "_outbound"));
    }

    private static Found readAll(ClusterConnection connection, UUID nodeId, KindId kind, int cap) {
        List<Resource> items = new ArrayList<>();
        Optional<String> next = Optional.empty();
        do {
            ResourceQuery query = ResourceQuery.of(kind)
                    .in(Scope.node(BrokerGateway.idOf(nodeId)))
                    .limit(Math.min(PAGE, cap));
            ResourcePage page = connection
                    .resources()
                    .read(next.map(query::continueFrom).orElse(query))
                    .orThrow();
            items.addAll(page.items());
            next = page.continueToken();
        } while (next.isPresent() && items.size() < cap);
        boolean over = items.size() > cap;
        return new Found(over ? items.subList(0, cap) : items, over || next.isPresent());
    }
}
