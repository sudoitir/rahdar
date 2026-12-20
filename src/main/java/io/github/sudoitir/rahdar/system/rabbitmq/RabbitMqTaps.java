package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.operation.Operation;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
import io.github.sudoitir.rahdar.platform.broker.RahdarNames;
import io.github.sudoitir.rahdar.platform.broker.WholeClusterOperations;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Captures a RabbitMQ queue into a stream bound the way the queue is (ADR-0273).
 *
 * <p>A tap is one stream in the queue's virtual host, and one binding from each exchange that routes to the queue
 * to the stream, with the same routing key and arguments, so a message published through an exchange reaches the
 * stream as well as the queue. Nothing is taken from the queue: the stream is read as a log, from an offset Rahdar
 * stores. A message published to the default exchange straight to the queue does not pass an exchange binding, so
 * it cannot be copied, and the capture says so.
 *
 * <p>The cluster is read as one, so the tap is installed once for the cluster, not once per node. Everything is
 * named by the queue's path ({@code vhost/name}); the stream, named for the instance, the queue and the
 * subscription, lives in the queue's virtual host.
 */
@Component
@RequiredArgsConstructor
class RabbitMqTaps implements MessageTaps {

    /** What a capture on this system cannot copy. */
    static final String DEFAULT_EXCHANGE = "DEFAULT_EXCHANGE";

    private static final String KIND_SEPARATOR = "/";
    private static final Set<String> DEFAULT_EXCHANGES = Set.of("", "amq.default");

    private final BrokerGateway gateway;
    private final BrokerConnections connections;
    private final WholeClusterOperations operations;

    @Override
    public String system() {
        return RabbitMqModule.SYSTEM;
    }

    @Override
    public Reading reading() {
        return Reading.STREAM;
    }

    @Override
    public boolean clusterWide() {
        return true;
    }

    @Override
    public boolean drainsOverNodeUrl() {
        return false;
    }

    @Override
    public String dataProtocol() {
        return "AMQP";
    }

    @Override
    public boolean restrictsToBrokerRole() {
        return false;
    }

    @Override
    public List<String> blindSpots() {
        return List.of(DEFAULT_EXCHANGE);
    }

    // ---- names -----------------------------------------------------------

    /** The stream of the tap {@code tapName}: in the queue's virtual host, as a path. */
    @Override
    public String holdingQueue(String tapName) {
        Parts parts = Parts.of(tapName);
        String stream =
                RahdarNames.CAPTURE_PREFIX + parts.instance() + '.' + parts.queue() + '.' + parts.subscription();
        return path(ResourceId.of(RabbitMqIds.STREAM, parts.vhost(), stream));
    }

    @Override
    public ResourceId holdingLog(String holdingQueue) {
        return RabbitMqIds.parse(RabbitMqIds.STREAM + KIND_SEPARATOR + holdingQueue, RabbitMqIds.STREAM);
    }

    /** A tap's name taken apart: {@code rahdar.capture.<instance>.<vhost>/<queue>.<subscription>}. */
    private record Parts(String instance, String vhost, String queue, String subscription) {

        static Parts of(String tapName) {
            String rest = tapName.substring(RahdarNames.CAPTURE_PREFIX.length());
            int firstDot = rest.indexOf('.');
            int lastDot = rest.lastIndexOf('.');
            ResourceId queue = queueId(rest.substring(firstDot + 1, lastDot));
            return new Parts(
                    rest.substring(0, firstDot),
                    queue.path().segments().get(0),
                    queue.name(),
                    rest.substring(lastDot + 1));
        }
    }

    private static ResourceId queueId(String path) {
        return RabbitMqIds.parse(RabbitMqIds.QUORUM_QUEUE + KIND_SEPARATOR + path, RabbitMqIds.QUORUM_QUEUE);
    }

    /** The text after the kind in a resource id: the form the scrape names a queue by. */
    private static String path(ResourceId id) {
        return id.format().substring(id.kind().value().length() + 1);
    }

    // ---- reads -----------------------------------------------------------

    @Override
    public Optional<TapSource> source(UUID clusterId, UUID nodeId, String queue) {
        ResourceId id = queueId(queue);
        return find(gateway.cluster(clusterId), id.path().segments().get(0), id.name())
                .map(r -> new TapSource(queue, queue, null));
    }

    private static Optional<Resource> find(ClusterConnection connection, String vhost, String name) {
        for (String kind : List.of(RabbitMqIds.QUORUM_QUEUE, RabbitMqIds.CLASSIC_QUEUE)) {
            Optional<Resource> found = RabbitMqReads.all(
                            connection,
                            RabbitMqReads.of(RabbitMqIds.kind(kind), Map.of(RabbitMqIds.VHOST_SELECTOR, vhost)))
                    .items()
                    .stream()
                    .filter(r -> r.id().name().equals(name))
                    .findFirst();
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    /** The bindings that route to the queue from an exchange that is not the default one. */
    private static List<Resource> bindingsOf(ClusterConnection connection, String vhost, String destination) {
        return RabbitMqReads.all(
                        connection,
                        RabbitMqReads.of(
                                RabbitMqIds.kind(RabbitMqIds.BINDING), Map.of(RabbitMqIds.VHOST_SELECTOR, vhost)))
                .items()
                .stream()
                .filter(b -> b.id().path().segments().size() >= 3)
                .filter(b -> b.id().path().segments().get(2).equals(destination))
                .filter(b ->
                        !DEFAULT_EXCHANGES.contains(b.id().path().segments().get(1)))
                .toList();
    }

    // ---- install ---------------------------------------------------------

    @Override
    public void install(UUID clusterId, UUID nodeId, TapSpec spec) {
        Parts parts = Parts.of(spec.name());
        ClusterConnection connection = gateway.cluster(clusterId);
        List<Resource> wanted = bindingsOf(connection, parts.vhost(), parts.queue());
        if (wanted.isEmpty()) {
            throw new TapRefusal(
                    "Only default-exchange publishes reach " + parts.queue() + "; capture cannot copy them.", null);
        }
        String stream = holdingLog(spec.queue()).name();
        refuseIfReadable(clusterId, connection, parts.vhost(), stream, spec);
        create(clusterId, holdingLog(spec.queue()), streamAttributes(spec));
        follow(clusterId, nodeId, spec);
    }

    /** The stream's size and age bounds. A stream has no message-count ring, so the ring size is not applied. */
    private static Map<String, Object> streamAttributes(TapSpec spec) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put(RabbitMqIds.DURABLE, true);
        attributes.put(RabbitMqIds.ARGUMENT_PREFIX + "x-queue-type", "stream");
        attributes.put(RabbitMqIds.ARGUMENT_PREFIX + "x-max-length-bytes", spec.maxBytes());
        attributes.put(
                RabbitMqIds.ARGUMENT_PREFIX + "x-max-age",
                Math.max(1, spec.expiry().toSeconds()) + "s");
        return attributes;
    }

    /**
     * A user, other than Rahdar's own, whose read permission matches the stream's name could read the capture: the
     * stream holds a complete copy of the queue's traffic, so it is not created.
     */
    private void refuseIfReadable(
            UUID clusterId, ClusterConnection connection, String vhost, String stream, TapSpec spec) {
        Set<String> own = new LinkedHashSet<>();
        own.add(connections.settingsFor(clusterId).username());
        own.add(connections.coreSettingsFor(clusterId).username());
        for (Resource permission : RabbitMqReads.all(
                        connection,
                        RabbitMqReads.of(
                                RabbitMqIds.kind(RabbitMqIds.PERMISSION), Map.of(RabbitMqIds.VHOST_SELECTOR, vhost)))
                .items()) {
            String user = permission.id().name();
            if (own.contains(user) || !matches(RabbitMqReads.text(permission, RabbitMqIds.READ), stream)) {
                continue;
            }
            throw new TapRefusal(
                    "The read permission of " + user + " on virtual host " + vhost + " matches the capture stream "
                            + stream + ", so " + user + " could read a complete copy of the queue's traffic."
                            + " Capture is refused until that permission excludes the capture streams.",
                    settingsSnippet(spec).replace("<vhost>", vhost).replace("<user>", user));
        }
    }

    private static boolean matches(String regex, String name) {
        try {
            return !regex.isEmpty() && Pattern.compile(regex).matcher(name).find();
        } catch (PatternSyntaxException _) {
            // A pattern Java cannot read may still be one RabbitMQ can: assume it matches, the safe answer.
            return true;
        }
    }

    /** Binds the stream wherever the queue is bound and unbinds it where the queue no longer is. */
    @Override
    public void follow(UUID clusterId, UUID nodeId, TapSpec spec) {
        Parts parts = Parts.of(spec.name());
        ClusterConnection connection = gateway.cluster(clusterId);
        String stream = holdingLog(spec.queue()).name();
        Map<String, Resource> wanted = new LinkedHashMap<>();
        bindingsOf(connection, parts.vhost(), parts.queue()).forEach(b -> wanted.put(bindingKey(b), b));
        Map<String, Resource> present = new LinkedHashMap<>();
        bindingsOf(connection, parts.vhost(), stream).forEach(b -> present.put(bindingKey(b), b));
        for (Map.Entry<String, Resource> entry : wanted.entrySet()) {
            if (!present.containsKey(entry.getKey())) {
                Resource source = entry.getValue();
                Map<String, Object> attributes = new LinkedHashMap<>();
                attributes.put(RabbitMqIds.FILTER, RabbitMqReads.text(source, RabbitMqIds.FILTER));
                RabbitMqReads.members(source, RabbitMqIds.ARGUMENT_PREFIX)
                        .forEach((k, v) -> attributes.put(RabbitMqIds.ARGUMENT_PREFIX + k, v));
                String key = RabbitMqReads.text(source, RabbitMqIds.FILTER);
                create(
                        clusterId,
                        RabbitMqIds.id(
                                RabbitMqIds.BINDING,
                                parts.vhost(),
                                source.id().path().segments().get(1),
                                stream,
                                key.isEmpty() ? "~" : key),
                        attributes);
            }
        }
        for (Map.Entry<String, Resource> entry : present.entrySet()) {
            if (!wanted.containsKey(entry.getKey())) {
                delete(clusterId, entry.getValue().id());
            }
        }
    }

    /** A binding by what it routes: the exchange, the key and the arguments, whichever queue it routes to. */
    private static String bindingKey(Resource binding) {
        return binding.id().path().segments().get(1)
                + '\u0000'
                + RabbitMqReads.text(binding, RabbitMqIds.FILTER)
                + '\u0000'
                + RabbitMqReads.members(binding, RabbitMqIds.ARGUMENT_PREFIX);
    }

    // ---- remove ----------------------------------------------------------

    @Override
    public void remove(UUID clusterId, UUID nodeId, String name, String queue, boolean disconnectConsumers) {
        delete(clusterId, holdingLog(queue));
    }

    @Override
    public void removeSettings(UUID clusterId, UUID nodeId, String match) {
        // A stream has no settings of its own: its bounds are its arguments, and go with it.
    }

    @Override
    public List<String> installed(UUID clusterId, UUID nodeId, String prefix) {
        List<String> names = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Resource stream : RabbitMqReads.all(
                        gateway.cluster(clusterId), RabbitMqReads.of(RabbitMqIds.kind(RabbitMqIds.STREAM), Map.of()))
                .items()) {
            String own = stream.id().name();
            if (!own.startsWith(RahdarNames.CAPTURE_PREFIX)) {
                continue;
            }
            String rest = own.substring(RahdarNames.CAPTURE_PREFIX.length());
            int firstDot = rest.indexOf('.');
            int lastDot = rest.lastIndexOf('.');
            if (firstDot < 0 || lastDot <= firstDot) {
                continue;
            }
            String tap = RahdarNames.CAPTURE_PREFIX
                    + rest.substring(0, firstDot)
                    + '.'
                    + path(ResourceId.of(
                            RabbitMqIds.STREAM,
                            stream.id().path().segments().get(0),
                            rest.substring(firstDot + 1, lastDot)))
                    + rest.substring(lastDot);
            if (tap.startsWith(prefix) && seen.add(tap)) {
                names.add(tap);
            }
        }
        return names;
    }

    /** The loss is counted by the drain, from the offsets it skips: the broker does not say. */
    @Override
    public OptionalLong dropped(UUID clusterId, UUID nodeId, String queue) {
        return OptionalLong.empty();
    }

    @Override
    public List<String> previewObjects(String name, String address, long ringSize) {
        return List.of(
                "stream " + holdingQueue(name)
                        + " (durable, bounded by size and age; a stream has no message-count ring)",
                "binding from each exchange that routes to " + address
                        + ", with its routing key and arguments, to the stream");
    }

    @Override
    public List<String> previewSharedObjects(String match) {
        return List.of();
    }

    @Override
    public String settingsSnippet(TapSpec spec) {
        return """
                # A user's read permission must not match Rahdar's capture streams. For each user on <vhost> but Rahdar's:
                rabbitmqctl set_permissions -p <vhost> <user> "<configure>" "<write>" "^(?!rahdar\\.capture\\.).*"
                """;
    }

    // ---- operations ------------------------------------------------------

    private void create(UUID clusterId, ResourceId id, Map<String, Object> attributes) {
        try {
            operations.execute(clusterId, id, new Operation.Create(Attributes.of(attributes)), null);
        } catch (BrokerException e) {
            if (e.status() != Status.ALREADY_EXISTS) {
                throw e;
            }
        }
    }

    private void delete(UUID clusterId, ResourceId id) {
        try {
            operations.execute(clusterId, id, new Operation.Delete(false, false), null);
        } catch (BrokerException e) {
            if (e.status() != Status.NOT_FOUND) {
                throw e;
            }
        }
    }
}
