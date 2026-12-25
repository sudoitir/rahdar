package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.BrowseRequest;
import io.github.sudoitir.openbroker.messaging.BulkOutcome;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageAction;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageField;
import io.github.sudoitir.openbroker.messaging.MessageFilter;
import io.github.sudoitir.openbroker.messaging.MessageHandler;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.OutboundMessage;
import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.messaging.Processor;
import io.github.sudoitir.openbroker.messaging.ProcessorOptions;
import io.github.sudoitir.openbroker.messaging.PropertyValue;
import io.github.sudoitir.openbroker.messaging.Receiver;
import io.github.sudoitir.openbroker.messaging.ReceiverOptions;
import io.github.sudoitir.openbroker.messaging.Selection;
import io.github.sudoitir.openbroker.messaging.SendReceipt;
import io.github.sudoitir.openbroker.messaging.SendTarget;
import io.github.sudoitir.openbroker.messaging.SubscriptionCapabilities;
import io.github.sudoitir.openbroker.messaging.Transport;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.openbroker.operation.Operation;
import io.github.sudoitir.openbroker.operation.Operations;
import io.github.sudoitir.openbroker.operation.Precondition;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The messages of one queue on one node, through the broker SDK. A filter is the system's own: its
 * native dialect, as an operator types it. Every failure is one of Rahdar's broker exceptions.
 */
@Component
public class BrokerMessages {

    /** The most messages one browse returns, whatever is asked for. */
    public static final int PAGE_CAP = 200;

    /** The most body bytes a browse reads of one message; a longer body is marked truncated. */
    public static final long MAX_BODY_BYTES = 1024L * 1024;

    /** The most body bytes one page holds in all; a page that would hold more stops there and says so. */
    public static final long PAGE_BYTE_BUDGET = 8L * 1024 * 1024;

    private static final String RECEIVE_PURPOSE = "receive messages over";

    private final BrokerGateway gateway;
    private final SchemaDecoder decoder;
    /** Asked for at each use, because some extensions are built on this class. */
    private final Supplier<Optional<SystemExtensions>> extensions;

    public BrokerMessages(BrokerGateway gateway) {
        this(gateway, SchemaDecoder.none(), Optional::empty);
    }

    BrokerMessages(BrokerGateway gateway, SystemExtensions extensions) {
        this(gateway, SchemaDecoder.none(), () -> Optional.of(extensions));
    }

    @Autowired
    public BrokerMessages(
            BrokerGateway gateway,
            ObjectProvider<SchemaDecoder> decoders,
            ObjectProvider<SystemExtensions> extensions) {
        this(
                gateway,
                decoders.getIfAvailable(SchemaDecoder::none),
                () -> Optional.ofNullable(extensions.getIfAvailable()));
    }

    private BrokerMessages(
            BrokerGateway gateway, SchemaDecoder decoder, Supplier<Optional<SystemExtensions>> extensions) {
        this.gateway = gateway;
        this.decoder = decoder;
        this.extensions = extensions;
    }

    /** The reads that go to the end of a queue, when the queue's system needs them. */
    private Optional<WholeQueueReads> wholeQueue(ResourceId queue) {
        return extensions.get().flatMap(e -> e.forSystem(queue.kind().system(), WholeQueueReads.class));
    }

    /** One page of a queue on a node, 1-based, with the broker's own count of the queue. */
    public BrowsePage browse(UUID clusterId, UUID nodeId, String queue, int page, int size, String filter) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            NodeId node = BrokerGateway.idOf(nodeId);
            Position at = page <= 1
                    ? Position.earliest()
                    : new Position.AtOffsets(Map.of(Shard.node(node), (long) (page - 1) * size));
            var result = c.messages()
                    .browse(
                            queueId(c, queue),
                            Scope.node(node),
                            new BrowseRequest(at, size, filter(c, filter), MAX_BODY_BYTES));
            Within<BrowsedMessage> kept = within(result.messages(), BrowsedMessages::of);
            BrowseBound bound = BrowseBound.of(result);
            return switch (result.total().count()) {
                case Count.Exact(var e) -> new BrowsePage(kept.items(), e, null, kept.truncated()).withBound(bound);
                case Count.Estimate(var e) -> new BrowsePage(kept.items(), e, null, kept.truncated()).withBound(bound);
                case Count.Unavailable(var u) ->
                    new BrowsePage(kept.items(), null, u, kept.truncated()).withBound(bound);
            };
        });
    }

    /**
     * One page of a partition of a log, read from {@code at} without joining a group or committing anything. A
     * filter is refused with the driver's reason, because a log cannot be filtered where it is kept.
     */
    public LogPage browseLog(UUID clusterId, ResourceId log, int partition, Position at, int size, String filter) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            io.github.sudoitir.openbroker.messaging.BrowsePage result;
            try {
                result = c.messages()
                        .browse(
                                log,
                                Scope.shards(Set.of(Shard.partition(PartitionId.of(String.valueOf(partition))))),
                                new BrowseRequest(at, size, filter(c, filter), MAX_BODY_BYTES));
            } catch (BrokerException e) {
                if (ErrorReasons.NOT_SUPPORTED.equals(e.reason())) {
                    throw new IllegalArgumentException(e.getMessage(), e);
                }
                throw e;
            }
            SchemaDecoder.Sides sides = decoder.open(clusterId, log.name());
            Within<LogPage.LogRecord> kept = within(result.messages(), m -> {
                BrowsedMessages.Key key = BrowsedMessages.keyOf(m);
                BrowsedMessage value = BrowsedMessages.of(m, sides.values());
                BrowsedMessage browsed = m.headers()
                        .key()
                        .map(blob -> value.withDecodedKey(sides.keys().value(MessageBody.of(blob), false)))
                        .orElse(value);
                return new LogPage.LogRecord(
                        browsed,
                        m.body().isTombstone(),
                        key == null ? null : key.text(),
                        key == null ? null : key.encoding(),
                        systemColumns(m));
            });
            Long next = kept.truncated()
                    ? Long.valueOf(
                            result.messages().get(kept.items().size()).ref().position())
                    : afterLast(result);
            return new LogPage(kept.items(), next, kept.truncated());
        });
    }

    /** The stream's retained offsets no longer reach the one asked for: it was truncated past it. */
    public static final class OffsetGone extends RuntimeException {
        OffsetGone(Throwable cause) {
            super("The stream no longer holds the offset asked for.", cause);
        }
    }

    /**
     * The messages of a log from {@code at}, as the SDK returns them, for a drain that keeps its own place.
     *
     * @throws OffsetGone when the log was truncated past an offset asked for
     */
    public List<Message> browseStream(UUID clusterId, ResourceId log, Position at, int size) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            try {
                return c.messages()
                        .browse(log, Scope.whole(), new BrowseRequest(at, size, Optional.empty(), MAX_BODY_BYTES))
                        .messages();
            } catch (BrokerException e) {
                if (e.status() == Status.OUT_OF_RANGE) {
                    throw new OffsetGone(e);
                }
                throw e;
            }
        });
    }

    /** What a system says about a message that no header carries: the columns only that system has. */
    private static Map<String, String> systemColumns(Message m) {
        Map<String, String> ext = new LinkedHashMap<>();
        m.extension("kafka").raw("timestamp_type").ifPresent(v -> ext.put("timestamp_type", String.valueOf(v)));
        m.extension("rabbitmq").raw("exchange").ifPresent(v -> ext.put("exchange", String.valueOf(v)));
        m.extension("rabbitmq").raw("routing_key").ifPresent(v -> ext.put("routing_key", String.valueOf(v)));
        return ext;
    }

    /**
     * Where the next page of a log starts: one past the last message returned, when the driver says more follows.
     * The driver's cursor token is opaque, so it is never parsed; reading forward from the last position also
     * crosses the gaps compaction leaves.
     */
    private static Long afterLast(io.github.sudoitir.openbroker.messaging.BrowsePage result) {
        if (result.next().isEmpty() || result.messages().isEmpty()) {
            return null;
        }
        return Long.parseLong(result.messages().getLast().ref().position()) + 1;
    }

    /** What was kept of a page, and whether the budget stopped it short. */
    private record Within<R>(List<R> items, boolean truncated) {}

    /** Converts messages in order until their bodies add up to {@link #PAGE_BYTE_BUDGET}; the first is always kept. */
    private static <R> Within<R> within(List<Message> messages, Function<Message, R> convert) {
        List<R> out = new ArrayList<>();
        long bytes = 0;
        for (Message m : messages) {
            bytes += Math.min(m.body().size(), MAX_BODY_BYTES);
            if (bytes > PAGE_BYTE_BUDGET && !out.isEmpty()) {
                return new Within<>(List.copyOf(out), true);
            }
            out.add(convert.apply(m));
        }
        return new Within<>(List.copyOf(out), false);
    }

    /**
     * The ids of the queue's messages on the node that match a filter in any dialect the system takes,
     * read a page at a time without their bodies.
     */
    public Set<String> ids(UUID clusterId, UUID nodeId, String queue, MessageFilter filter) {
        return ids(clusterId, nodeId, queue, Optional.of(filter), Integer.MAX_VALUE);
    }

    /** The ids of the first {@code max} messages that match a filter in the system's own dialect. */
    public Set<String> idsMatching(UUID clusterId, UUID nodeId, String queue, String filter, int max) {
        return ids(clusterId, nodeId, queue, translated(() -> filter(gateway.cluster(clusterId), filter)), max);
    }

    /**
     * The ids of the first {@code max} messages of the queue on the node, or of those that match a filter when one is
     * given, read a page at a time without their bodies.
     */
    public Set<String> ids(UUID clusterId, UUID nodeId, String queue, Optional<MessageFilter> filter, int max) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            NodeId node = BrokerGateway.idOf(nodeId);
            ResourceId id = queueId(c, queue);
            Optional<WholeQueueReads> whole = filter.isEmpty() ? Optional.empty() : wholeQueue(id);
            if (whole.isPresent()) {
                return whole.get().ids(clusterId, nodeId, queue, filter.get(), max);
            }
            Set<String> found = new LinkedHashSet<>();
            long offset = 0;
            // One size for every page: a driver may refuse an offset that is not a multiple of it.
            int size = Math.min(PAGE_CAP, max);
            while (found.size() < max) {
                var page = c.messages()
                        .browse(
                                id,
                                Scope.node(node),
                                new BrowseRequest(
                                        new Position.AtOffsets(Map.of(Shard.node(node), offset)), size, filter, 0));
                page.messages().stream()
                        .map(m -> m.ref().position())
                        .takeWhile(_ -> found.size() < max)
                        .forEach(found::add);
                if (page.messages().size() < size) {
                    break;
                }
                offset += size;
            }
            return found;
        });
    }

    static final String IN_DOUBT =
            "The message was sent, but the broker's confirmation never came back: it may or may not"
                    + " be on the broker. Look for it before sending it again, or it may be there twice.";

    /**
     * Sends one message through a node to a destination, which routes it, or straight to a subscription;
     * returns its id, when the system gives one.
     *
     * @throws SendInDoubtException when the broker's confirmation never came back, so the message may or
     *     may not be there
     */
    public Optional<String> sendTo(UUID clusterId, UUID nodeId, ResourceRef target, OutboundMessage message) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            SendReceipt receipt;
            try {
                receipt = c.messages().send(sendTarget(c, target), Scope.node(BrokerGateway.idOf(nodeId)), message);
            } catch (BrokerException e) {
                if (BrokerFailures.unanswered(e)) {
                    throw new SendInDoubtException(IN_DOUBT, e);
                }
                throw e;
            }
            return receipt.messageId();
        });
    }

    /**
     * Sends one message over the whole of a cluster read as one, to the resource of this name.
     *
     * @throws InvalidResourceIdException when a name alone does not say which resource is meant, as in a system that
     *     keeps its queues in virtual hosts
     */
    public Optional<String> sendToCluster(UUID clusterId, ResourceRef target, OutboundMessage message) {
        ResourceClass resourceClass =
                switch (target.type()) {
                    case DESTINATION -> ResourceClass.DESTINATION;
                    case SUBSCRIPTION -> ResourceClass.SUBSCRIPTION;
                };
        ResourceId id = translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            ResourceId named = ResourceIds.of(c, resourceClass, target.name());
            if (ResourceIds.inNamespace(c, named)) {
                throw new InvalidResourceIdException("This system keeps '" + target.name()
                        + "' in a virtual host, and a name alone does not say which one.");
            }
            return named;
        });
        return sendById(clusterId, id, resourceClass, null, message);
    }

    /**
     * Sends one message to a resource of a cluster read as one, by id, over the whole cluster. A routing key goes to
     * a destination only. An exchange that routes the message nowhere is a {@code 409 not-routed} naming the exchange
     * and the key the caller gave.
     *
     * @throws SendInDoubtException when the broker's confirmation never came back
     */
    public Optional<String> sendById(
            UUID clusterId,
            ResourceId target,
            ResourceClass resourceClass,
            String routingKey,
            OutboundMessage message) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            SendTarget to = resourceClass == ResourceClass.SUBSCRIPTION
                    ? SendTarget.subscription(target)
                    : new SendTarget.ToDestination(
                            target, Optional.ofNullable(routingKey), Optional.<PartitionId>empty());
            try {
                return c.messages().send(to, Scope.whole(), message).messageId();
            } catch (BrokerException e) {
                if (BrokerFailures.unanswered(e)) {
                    throw new SendInDoubtException(IN_DOUBT, e);
                }
                if (ErrorReasons.NOT_ROUTED.equals(e.reason())) {
                    throw BrokerFailures.notRouted(target.name(), routingKey == null ? "" : routingKey);
                }
                throw e;
            }
        });
    }

    /** One header of a record to produce: its name and its bytes, and whether the bytes are text. */
    public record RecordHeader(String name, byte[] value, boolean text) {

        @Override
        public boolean equals(Object other) {
            return other instanceof RecordHeader h
                    && text == h.text
                    && Objects.equals(name, h.name)
                    && Arrays.equals(value, h.value);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(name, text) + Arrays.hashCode(value);
        }

        /** Names the header and the size of its value, never the value. */
        @Override
        public String toString() {
            return "RecordHeader[name=" + name + ", bytes=" + (value == null ? 0 : value.length) + ", text=" + text
                    + "]";
        }
    }

    /**
     * Produces one record to a topic: the key and headers as given, a null value as a tombstone, to the partition
     * named or the one the key's hash (or the producer) picks. Returns where it landed when the driver says.
     *
     * @throws SendInDoubtException when the broker's confirmation never came back, so the record may or may not be
     *     there
     */
    public Produced produce(
            UUID clusterId, ResourceId topic, Integer partition, byte[] key, byte[] value, List<RecordHeader> headers) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            MessageHeaders.Builder builder = MessageHeaders.builder();
            if (key != null) {
                builder.key(Blob.of(key));
            }
            Map<String, PropertyValue> properties = new LinkedHashMap<>();
            headers.forEach(h -> properties.put(
                    h.name(),
                    h.text()
                            ? new PropertyValue.OfString(new String(h.value(), StandardCharsets.UTF_8))
                            : new PropertyValue.OfBytes(Blob.of(h.value()))));
            OutboundMessage message = new OutboundMessage(
                    builder.build(),
                    properties,
                    value == null ? MessageBody.tombstone() : MessageBody.of(value),
                    Map.of());
            SendTarget to = new SendTarget.ToDestination(
                    topic,
                    Optional.empty(),
                    partition == null
                            ? Optional.<PartitionId>empty()
                            : Optional.of(PartitionId.of(String.valueOf(partition))));
            SendReceipt receipt;
            try {
                receipt = c.messages().send(to, Scope.whole(), message);
            } catch (BrokerException e) {
                if (BrokerFailures.unanswered(e)) {
                    throw new SendInDoubtException(IN_DOUBT, e);
                }
                throw e;
            }
            return receipt.ref().map(ref -> landed(ref.shard(), ref.position())).orElseGet(Produced::notReported);
        });
    }

    private static Produced landed(Shard shard, String position) {
        try {
            Integer partition = shard instanceof Shard.Partition(PartitionId id) ? Integer.valueOf(id.value()) : null;
            return new Produced(partition, Long.valueOf(position));
        } catch (NumberFormatException _) {
            return Produced.notReported();
        }
    }

    /** How many messages the queue holds on the node, or how many match a filter. */
    public long count(UUID clusterId, UUID nodeId, String queue, String filter) {
        return translated(() -> {
            return exact(counted(clusterId, nodeId, queue, filter));
        });
    }

    /** The most matches {@link #counted} reads itself, 50 pages, so that one count does not load a broker for long. */
    static final int COUNTED_HERE = 50 * PAGE_CAP;

    /**
     * The system's own count, unless the queue is longer than the system looks at: then the matches are read. A count
     * above what it looks at shows that it does not stop there, and is taken.
     */
    private Count counted(UUID clusterId, UUID nodeId, String queue, String filter) {
        ClusterConnection c = gateway.cluster(clusterId);
        ResourceId id = queueId(c, queue);
        Scope node = Scope.node(BrokerGateway.idOf(nodeId));
        Optional<MessageFilter> matching = filter(c, filter);
        Count count = c.messages().count(id, node, matching).orThrow().count();
        if (matching.isEmpty() || !(count instanceof Count.Exact(var few))) {
            return count;
        }
        Optional<WholeQueueReads> whole = wholeQueue(id);
        if (whole.isEmpty() || !mayStopShort(whole.get(), clusterId, nodeId, id, few)) {
            return count;
        }
        int read = whole.get()
                .ids(clusterId, nodeId, queue, matching.get(), COUNTED_HERE)
                .size();
        return read < COUNTED_HERE
                ? Count.exact(Math.max(read, few))
                : Count.unavailable("At least " + read + " messages match, and this broker release cannot count more.");
    }

    /** Whether the system may have counted {@code few} without looking at the whole queue. */
    private boolean mayStopShort(WholeQueueReads whole, UUID clusterId, UUID nodeId, ResourceId id, long few) {
        OptionalInt within = whole.countsWithin(clusterId, nodeId, id.name());
        if (within.isEmpty()) {
            return true;
        }
        if (few > within.getAsInt()) {
            return false;
        }
        Count all = gateway.cluster(clusterId)
                .messages()
                .count(id, Scope.node(BrokerGateway.idOf(nodeId)), Optional.empty())
                .orThrow()
                .count();
        return !(all instanceof Count.Exact(var held)) || held > within.getAsInt();
    }

    /**
     * How many messages the queue holds on the node, or match a filter, when the broker counted them exactly; empty when
     * it could only estimate or could not count (a selector past the window a browse reaches). Every other failure
     * propagates.
     */
    public OptionalLong countIfExact(UUID clusterId, UUID nodeId, String queue, String filter) {
        return translated(() -> {
            return counted(clusterId, nodeId, queue, filter) instanceof Count.Exact(var e)
                    ? OptionalLong.of(e)
                    : OptionalLong.empty();
        });
    }

    private static final MessageField ORIGIN = MessageField.header("origin");

    /**
     * The queue's messages on the node, counted by a header or property's values. Every address the messages came from is
     * among the values of the header {@code origin}; where the system stops short of the end of the queue, the numbers
     * are the least there are.
     */
    public Map<String, Long> countBy(UUID clusterId, UUID nodeId, String queue, MessageField field) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            ResourceId id = queueId(c, queue);
            Map<String, Long> counts = c.messages()
                    .countBy(id, Scope.node(BrokerGateway.idOf(nodeId)), field)
                    .orThrow();
            Optional<WholeQueueReads> whole = ORIGIN.equals(field) ? wholeQueue(id) : Optional.empty();
            long few = counts.values().stream().mapToLong(Long::longValue).sum();
            if (whole.isEmpty() || !mayStopShort(whole.get(), clusterId, nodeId, id, few)) {
                return counts;
            }
            Map<String, Long> all = new LinkedHashMap<>(counts);
            boolean more = true;
            while (more) {
                more = false;
                for (String origin : whole.get().originsBeside(clusterId, nodeId, queue, all.keySet())) {
                    more |= all.putIfAbsent(origin, 1L) == null;
                }
            }
            return all;
        });
    }

    /** Acts on the messages with these ids on the node. */
    public BulkOutcome byIds(UUID clusterId, UUID nodeId, String queue, List<String> ids, MessageAction action) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            ResourceId id = queueId(c, queue);
            NodeId node = BrokerGateway.idOf(nodeId);
            List<MessageRef> refs = ids.stream()
                    .map(m -> new MessageRef(id, Shard.node(node), m))
                    .toList();
            return changed(() -> c.messages()
                    .bulk(id, Scope.node(node), new Selection.ById(Set.copyOf(refs)), action)
                    .orThrow());
        });
    }

    /**
     * Acts on the messages that match a filter, or on all of them when the filter is blank, produced at
     * or before {@code bound} when one is given.
     */
    public BulkOutcome byFilter(
            UUID clusterId, UUID nodeId, String queue, String filter, Optional<Instant> bound, MessageAction action) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            Selection selection = filter(c, filter)
                    .<Selection>map(f -> new Selection.ByFilter(f, bound))
                    .orElseGet(() -> new Selection.All(bound));
            ResourceId id = queueId(c, queue);
            return changed(() -> c.messages()
                    .bulk(id, Scope.node(BrokerGateway.idOf(nodeId)), selection, action)
                    .orThrow());
        });
    }

    /** Acts on the messages that match a filter in any dialect the system takes, the portable one included. */
    public BulkOutcome byFilter(UUID clusterId, UUID nodeId, String queue, MessageFilter filter, MessageAction action) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            ResourceId id = queueId(c, queue);
            return changed(() -> c.messages()
                    .bulk(
                            id,
                            Scope.node(BrokerGateway.idOf(nodeId)),
                            new Selection.ByFilter(filter, Optional.empty()),
                            action)
                    .orThrow());
        });
    }

    /**
     * Why the cluster's system offers no such action on messages, in its own words, or empty when it does or when it
     * cannot say. {@code capability} is the SDK's id, such as {@code messages.move}.
     */
    public Optional<String> unavailableBecause(UUID clusterId, String capability) {
        return translated(() -> {
            var assessment = gateway.cluster(clusterId)
                    .access()
                    .check(new io.github.sudoitir.openbroker.access.Capability(capability), Optional.empty());
            return assessment.status() == io.github.sudoitir.openbroker.access.Assessment.Status.UNAVAILABLE
                    ? Optional.of(assessment.reason())
                    : Optional.<String>empty();
        });
    }

    /**
     * Why the cluster's system offers no such action on this resource, in its own words, or empty when it does. It
     * is answered from the resource's kind, with no read from the broker.
     */
    public Optional<String> unavailableBecause(UUID clusterId, String capability, ResourceId resource) {
        return translated(() -> {
            var assessment = gateway.cluster(clusterId)
                    .access()
                    .check(new io.github.sudoitir.openbroker.access.Capability(capability), Optional.of(resource));
            return assessment.status() == io.github.sudoitir.openbroker.access.Assessment.Status.UNAVAILABLE
                    ? Optional.of(assessment.reason())
                    : Optional.<String>empty();
        });
    }

    /** What purging a subscription of a log would skip, and the state it was counted against. */
    public record LogPurge(long records, String etag) {}

    static final String UNCOUNTED =
            "Rahdar could not count the records this group would skip, so the purge is not offered."
                    + " No record is deleted, and nothing was moved.";

    static final String NOTHING_TO_SKIP =
            "This group is already at the last record it can read, so a purge would skip nothing."
                    + " Records an open transaction still holds stay. No record is deleted, and nothing was moved.";

    /** The records a purge would skip, or null when the driver did not report a count. Zero is a real zero. */
    static Long recordsToSkip(Count count) {
        if (count instanceof Count.Exact exact) {
            return exact.value();
        }
        if (count instanceof Count.Estimate estimate) {
            return estimate.value();
        }
        return null;
    }

    /** A purge is offered only when the driver reported a count of records it would skip. */
    static void refuseUnlessCounted(Long records) {
        if (records == null) {
            throw new ConflictException(BrokerProblems.PURGE_UNCOUNTED, UNCOUNTED);
        }
        if (records == 0L) {
            throw new ConflictException(BrokerProblems.PURGE_NOTHING_TO_SKIP, NOTHING_TO_SKIP);
        }
    }

    /**
     * What purging the subscription of a log (moving its position to the end) would skip. The driver refuses a
     * group that has members or is rebalancing, naming them, and that refusal is a conflict with its reason.
     */
    public LogPurge previewLogPurge(UUID clusterId, ResourceId subscription) {
        try {
            var preview =
                    gateway.cluster(clusterId).operations().preview(subscription, new Operation.Purge(), Scope.whole());
            // The driver names a group's active members in the preview; moving a busy group's position is refused.
            for (var change : preview.diff()) {
                if (change.key().endsWith(".members") && change.before().isPresent()) {
                    throw new ConflictException(
                            BrokerProblems.PURGE_REFUSED,
                            "Cannot purge " + subscription + " while its group has active members: "
                                    + change.before().get() + ". Stop them first.");
                }
            }
            Long records = recordsToSkip(preview.estimate().count());
            refuseUnlessCounted(records);
            return new LogPurge(records, preview.etag());
        } catch (BrokerException e) {
            throw refusedPurge(e);
        }
    }

    /** Moves the subscription's position to the end of the log, if its state is still the one counted. */
    public long purgeLog(UUID clusterId, ResourceId subscription, String etag) {
        Operations operations = gateway.cluster(clusterId).operations();
        return BrokerFailures.change(
                () -> operations
                        .execute(subscription, new Operation.Purge(), Scope.whole(), Precondition.ifMatch(etag))
                        .orThrow()
                        .affected()
                        .orElse(0L),
                BrokerMessages::refusedPurge);
    }

    private static RuntimeException refusedPurge(BrokerException e) {
        if (e.status() == Status.FAILED_PRECONDITION || ErrorReasons.PRECONDITION_FAILED.equals(e.reason())) {
            return new ConflictException(BrokerProblems.PURGE_REFUSED, e.getMessage());
        }
        return BrokerFailures.translate(e);
    }

    /** Removes every message of the queue on the node; returns how many the broker removed. */
    public long purge(UUID clusterId, UUID nodeId, String queue) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            ResourceId id = queueId(c, queue);
            return changed(() -> c.operations()
                    .execute(id, new Operation.Purge(), Scope.node(BrokerGateway.idOf(nodeId)))
                    .orThrow()
                    .affected()
                    .orElse(0L));
        });
    }

    /**
     * The queue's identity on the node, as the approval gate pins it: which incarnation of it is there.
     * A queue deleted and created again since has another; a backlog that grew does not change it.
     */
    public String identity(UUID clusterId, UUID nodeId, String queue) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            return c.operations()
                    .preview(queueId(c, queue), new Operation.Purge(), Scope.node(BrokerGateway.idOf(nodeId)))
                    .etag();
        });
    }

    /**
     * The queue's identity across the cluster, as the approval gate pins a delete: which nodes hold it and
     * which incarnation each holds. A queue recreated, or a node that took it on since, changes it.
     */
    public String identity(UUID clusterId, String queue) {
        return translated(() -> {
            ClusterConnection c = gateway.cluster(clusterId);
            return c.operations()
                    .preview(queueId(c, queue), new Operation.Delete(false, false), Scope.whole())
                    .etag();
        });
    }

    /**
     * A receiver on the queue on the node, for a drain that takes messages off it, named {@code owner}
     * in diagnostics. The caller owns it and closes it. Its failures, opening it included, are the
     * SDK's own {@link BrokerException}: a drain tells a lost connection from a queue that admits no
     * more consumers by their reason.
     */
    public Receiver receiver(UUID clusterId, UUID nodeId, String queue, ReceiverOptions options, String owner) {
        ClusterConnection c = gateway.cluster(clusterId);
        Receiver receiver = transport(c, RECEIVE_PURPOSE)
                .receiver(queueId(c, queue), Scope.node(BrokerGateway.idOf(nodeId)), options);
        gateway.label(receiver.id(), owner);
        return receiver;
    }

    /**
     * Runs {@code handler} on the subscription's messages, in the options' lanes, until the returned
     * processor is closed; named {@code owner} in diagnostics. A {@code nodeId} reads that node's copy of the
     * subscription, and none reads it for the whole cluster (a partitioned log). Failures, opening included,
     * are the SDK's own {@link BrokerException}, as for {@link #receiver}.
     */
    public Processor process(
            UUID clusterId,
            UUID nodeId,
            String kind,
            String path,
            ProcessorOptions options,
            MessageHandler handler,
            String owner) {
        ClusterConnection c = gateway.cluster(clusterId);
        Scope scope = nodeId == null ? Scope.whole() : Scope.node(BrokerGateway.idOf(nodeId));
        Processor processor =
                transport(c, RECEIVE_PURPOSE).process(ResourceIds.parse(kind, path), scope, options, handler);
        gateway.label(processor.id(), owner);
        return processor;
    }

    /** What the cluster's system can do with a subscription of this kind: its orderings, retry and release counting. */
    public SubscriptionCapabilities subscriptionCapabilities(UUID clusterId, String kind) {
        return transport(gateway.cluster(clusterId), RECEIVE_PURPOSE)
                .capabilities()
                .subscription(KindId.of(kind));
    }

    private static Transport transport(ClusterConnection c, String purpose) {
        return c.transport()
                .orElseThrow(() -> new BrokerConnectionException(
                        BrokerConnectionException.Kind.UNREACHABLE,
                        "This cluster has no data-plane connection to " + purpose + "."));
    }

    /** A move or copy's target: the queue of that name on the same system. */
    public ResourceId queueId(UUID clusterId, String queue) {
        return queueId(gateway.cluster(clusterId), queue);
    }

    /** The system's own filter for an expression an operator typed; empty for a blank one. */
    public static Optional<MessageFilter> filter(ClusterConnection c, String expression) {
        if (expression == null || expression.isBlank()) {
            return Optional.empty();
        }
        List<String> dialects = c.system().filterDialects();
        String dialect = dialects.isEmpty() ? MessageFilter.PORTABLE : dialects.getFirst();
        return Optional.of(new MessageFilter(dialect, expression));
    }

    private static SendTarget sendTarget(ClusterConnection c, ResourceRef target) {
        return switch (target.type()) {
            case DESTINATION -> SendTarget.destination(ResourceIds.of(c, ResourceClass.DESTINATION, target.name()));
            case SUBSCRIPTION -> SendTarget.subscription(ResourceIds.of(c, ResourceClass.SUBSCRIPTION, target.name()));
        };
    }

    private static ResourceId queueId(ClusterConnection c, String queue) {
        return ResourceIds.of(c, ResourceClass.SUBSCRIPTION, queue);
    }

    private static long exact(Count count) {
        return switch (count) {
            case Count.Exact(var e) -> e;
            case Count.Estimate(var e) -> e;
            case Count.Unavailable(var u) ->
                throw new BrokerConnectionException(
                        BrokerConnectionException.Kind.BAD_RESPONSE, "The broker did not count: " + u);
        };
    }

    /** A change inside {@link #translated}, which words every failure of it but the one in doubt. */
    private static <T> T changed(Supplier<T> call) {
        return BrokerFailures.change(call, e -> e);
    }

    /**
     * A call, failing as Rahdar's broker exceptions. A filter the system refused is the caller's
     * mistake, never echoed: it can carry sensitive literals.
     */
    private static <T> T translated(Supplier<T> call) {
        try {
            return call.get();
        } catch (BrokerException e) {
            if (ErrorReasons.INVALID_FILTER.equals(e.reason())) {
                throw new IllegalArgumentException("Invalid message filter.", e);
            }
            throw BrokerFailures.translate(e);
        }
    }
}
