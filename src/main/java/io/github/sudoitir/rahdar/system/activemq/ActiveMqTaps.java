package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.operation.Operation;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
import io.github.sudoitir.rahdar.platform.broker.RahdarNames;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Captures an ActiveMQ Classic queue through the broker's own mirror (ADR-0274).
 *
 * <p>A broker with {@code useMirroredQueues} publishes every message sent to a queue to the topic
 * {@code VirtualTopic.Mirror.<queue>}, and its virtual topic delivers a topic message to every queue named
 * {@code Consumer.<name>.VirtualTopic.Mirror.<queue>}. A tap is such a queue: Rahdar's own consumer queue on the
 * mirror, drained like any queue, with the application consuming the original undisturbed. Classic has no bound a
 * queue keeps by dropping the oldest, so the tap refuses a holding queue that would block a producer when it fills,
 * and removes one that passes its ring size, saying that capture lost messages from then.
 *
 * <p>The broker does not report who may read a queue, so the snippet carries the authorization entry that restricts
 * the holding queues to Rahdar's account.
 */
@Component
@RequiredArgsConstructor
class ActiveMqTaps implements MessageTaps {

    private static final String MIRROR = "VirtualTopic.Mirror.";
    private static final String MIRROR_SEGMENT = ".VirtualTopic.Mirror.";
    private static final int PAGE = 200;

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public boolean restrictsToBrokerRole() {
        return false;
    }

    @Override
    public String dataProtocol() {
        return "OpenWire";
    }

    // ---- names -----------------------------------------------------------

    /** {@code Consumer.rahdar-<instance>-<subscription>.VirtualTopic.Mirror.<queue>} for the tap {@code tapName}. */
    @Override
    public String holdingQueue(String tapName) {
        String rest = tapName.substring(RahdarNames.CAPTURE_PREFIX.length());
        int firstDot = rest.indexOf('.');
        int lastDot = rest.lastIndexOf('.');
        return RahdarNames.CLASSIC_CAPTURE_PREFIX
                + rest.substring(0, firstDot)
                + '-'
                + rest.substring(lastDot + 1)
                + MIRROR_SEGMENT
                + rest.substring(firstDot + 1, lastDot);
    }

    /** The tap a holding queue belongs to, or null when the name is not one Rahdar made. */
    static String tapOf(String holdingQueue) {
        if (!holdingQueue.startsWith(RahdarNames.CLASSIC_CAPTURE_PREFIX)) {
            return null;
        }
        int mirror = holdingQueue.indexOf(MIRROR_SEGMENT);
        if (mirror < 0) {
            return null;
        }
        String token = holdingQueue.substring(RahdarNames.CLASSIC_CAPTURE_PREFIX.length(), mirror);
        int dash = token.indexOf('-');
        if (dash <= 0 || token.length() - dash - 1 != 36) {
            return null;
        }
        return RahdarNames.CAPTURE_PREFIX
                + token.substring(0, dash)
                + '.'
                + holdingQueue.substring(mirror + MIRROR_SEGMENT.length())
                + '.'
                + token.substring(dash + 1);
    }

    private static ResourceId queue(String name) {
        return ResourceId.of(ActiveMqKinds.QUEUE.value(), name);
    }

    private static Scope scope(UUID nodeId) {
        return Scope.node(BrokerGateway.idOf(nodeId));
    }

    // ---- reads -----------------------------------------------------------

    @Override
    public Optional<TapSource> source(UUID clusterId, UUID nodeId, String queue) {
        return exists(gateway.cluster(clusterId), ActiveMqKinds.QUEUE, queue, nodeId)
                ? Optional.of(new TapSource(queue, queue, null))
                : Optional.empty();
    }

    private static boolean exists(ClusterConnection connection, KindId kind, String name, UUID nodeId) {
        return list(connection, kind, name, nodeId).stream()
                .anyMatch(r -> r.id().name().equals(name));
    }

    private static List<Resource> list(ClusterConnection connection, KindId kind, String pattern, UUID nodeId) {
        try {
            List<Resource> found = new ArrayList<>();
            Optional<String> next = Optional.empty();
            do {
                ResourceQuery query =
                        ResourceQuery.of(kind).named(pattern).in(scope(nodeId)).limit(PAGE);
                ResourcePage page = connection
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                found.addAll(page.items());
                next = page.continueToken();
            } while (next.isPresent());
            return found;
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    // ---- install ---------------------------------------------------------

    @Override
    public void install(UUID clusterId, UUID nodeId, TapSpec spec) {
        ClusterConnection connection = gateway.cluster(clusterId);
        String source = spec.destination();
        if (!exists(connection, ActiveMqKinds.TOPIC, MIRROR + source, nodeId)) {
            throw new TapRefusal(
                    "The broker does not mirror " + source + ": the topic " + MIRROR + source + " does not exist."
                            + " Capture reads that topic, so turn on mirroring in the broker's configuration.",
                    settingsSnippet(spec));
        }
        ResourceId holding = queue(spec.queue());
        execute(connection, holding, new Operation.Create(Attributes.empty()), nodeId);
        Boolean flowControl = flowControl(connection, spec.queue(), nodeId);
        if (blocksProducers(flowControl)) {
            execute(connection, holding, new Operation.Delete(false, true), nodeId);
            throw new TapRefusal(
                    "The holding queue " + spec.queue()
                            + " does not report producer flow control off, so when Rahdar falls"
                            + " behind it would block the producers of " + source + ". It was removed again."
                            + " Add the policy entry that turns flow control off for the holding queues.",
                    settingsSnippet(spec));
        }
    }

    /** An unknown setting is refused as well as an on one: a tap must never be able to block the producers it watches. */
    static boolean blocksProducers(Boolean flowControl) {
        return !Boolean.FALSE.equals(flowControl);
    }

    /** Whether the queue blocks its producers when full; null when the broker does not report it. */
    private static Boolean flowControl(ClusterConnection connection, String queue, UUID nodeId) {
        return list(connection, ActiveMqKinds.QUEUE, queue, nodeId).stream()
                .filter(r -> r.id().name().equals(queue))
                .findFirst()
                .flatMap(r -> r.attributes().raw(ActiveMqKinds.PRODUCER_FLOW_CONTROL))
                .map(v -> Boolean.parseBoolean(String.valueOf(v)))
                .orElse(null);
    }

    /**
     * The ring bound, which Classic cannot keep by dropping the oldest: a holding queue deeper than {@code ringSize}
     * is removed, and the loss is reported from then. The next pass creates it again, empty.
     */
    @Override
    public void follow(UUID clusterId, UUID nodeId, TapSpec spec) {
        ClusterConnection connection = gateway.cluster(clusterId);
        OptionalLong depth = list(connection, ActiveMqKinds.QUEUE, spec.queue(), nodeId).stream()
                .filter(r -> r.id().name().equals(spec.queue()))
                .findFirst()
                .flatMap(r -> r.attributes().get(MetricKeys.BACKLOG))
                .map(MetricValue::asLong)
                .map(OptionalLong::of)
                .orElse(OptionalLong.empty());
        if (depth.isPresent() && depth.getAsLong() > spec.ringSize()) {
            execute(connection, queue(spec.queue()), new Operation.Delete(false, true), nodeId);
            throw new TapOverflow("The holding queue passed " + spec.ringSize() + " messages, so it was removed;"
                    + " capture lost messages from " + Instant.now() + ", and how many is not known.");
        }
    }

    @Override
    public void remove(UUID clusterId, UUID nodeId, String name, String queue, boolean disconnectConsumers) {
        execute(gateway.cluster(clusterId), queue(queue), new Operation.Delete(false, true), nodeId);
    }

    @Override
    public void removeSettings(UUID clusterId, UUID nodeId, String match) {
        // The policy entry is the operator's configuration file: Rahdar never edits it.
    }

    @Override
    public List<String> installed(UUID clusterId, UUID nodeId, String prefix) {
        return list(gateway.cluster(clusterId), ActiveMqKinds.QUEUE, RahdarNames.CLASSIC_CAPTURE_PREFIX + "*", nodeId)
                .stream()
                .map(r -> tapOf(r.id().name()))
                .filter(tap -> tap != null && tap.startsWith(prefix))
                .distinct()
                .toList();
    }

    /** What was lost to an overflow is not known, and nothing else is dropped. */
    @Override
    public OptionalLong dropped(UUID clusterId, UUID nodeId, String queue) {
        return OptionalLong.empty();
    }

    @Override
    public List<String> previewObjects(String name, String address, long ringSize) {
        return List.of("queue " + holdingQueue(name) + " (a consumer queue on the mirror of " + address
                + ", removed if it passes " + ringSize + " messages)");
    }

    @Override
    public List<String> previewSharedObjects(String match) {
        return List.of();
    }

    @Override
    public String settingsSnippet(TapSpec spec) {
        String role = spec.brokerRole() == null || spec.brokerRole().isBlank() ? "<rahdar-role>" : spec.brokerRole();
        return """
                <!-- On <broker>: mirror every queue to a topic Rahdar can subscribe to. -->
                <broker useMirroredQueues="true" …>
                <!-- Or, where <destinationInterceptors> is configured explicitly, keep virtual topics and add: -->
                <destinationInterceptors>
                  <virtualDestinationInterceptor>
                    <virtualDestinations><virtualTopic name="VirtualTopic.>" prefix="Consumer.*."/></virtualDestinations>
                  </virtualDestinationInterceptor>
                  <mirroredQueue copyMessage="true" prefix="VirtualTopic.Mirror." postfix=""/>
                </destinationInterceptors>
                <!-- The holding queues never block producers. A wildcard matches a whole name segment, so this entry
                     covers every virtual topic consumer queue on the mirror, Rahdar's holding queues included. -->
                <destinationPolicy><policyMap><policyEntries>
                  <policyEntry queue="Consumer.*.VirtualTopic.Mirror.>" producerFlowControl="false" memoryLimit="64mb"/>
                </policyEntries></policyMap></destinationPolicy>
                <!-- Only Rahdar reads a holding queue: one entry for each, named exactly. -->
                <authorizationEntry queue="%s" read="%s" write="admins" admin="%s"/>
                <!-- The broker does not report who may read the holding queue. Apply the authorization entry shown. -->
                """.formatted(
                        spec.queue() == null
                                ? "Consumer.rahdar-<instance>-<subscription>.VirtualTopic.Mirror.<queue>"
                                : spec.queue(),
                        role,
                        role);
    }

    // ---- operations ------------------------------------------------------

    private static void execute(ClusterConnection connection, ResourceId id, Operation operation, UUID nodeId) {
        BrokerFailures.change(() -> {
            try {
                return connection
                        .operations()
                        .execute(id, operation, scope(nodeId))
                        .orThrow();
            } catch (BrokerException e) {
                if (operation instanceof Operation.Delete && e.status() == Status.NOT_FOUND) {
                    return null;
                }
                throw e;
            }
        });
    }
}
