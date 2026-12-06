package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.messaging.BrowseRequest;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.OutboundMessage;
import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.messaging.SendReceipt;
import io.github.sudoitir.openbroker.messaging.SendTarget;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.Shard;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A relay of records between two logs, positioned by partition and offset and with no staging: records are read from
 * the source where they are and written to the target as they were read, so nothing is taken off the source
 * (ADR-0243). A log is append-only, so an interruption leaves the source untouched.
 */
public final class LogLink {

    /** A body larger than this is not read whole by a browse; a record that comes back cut short is never copied. */
    static final long MAX_BODY_BYTES = 64L * 1024 * 1024;

    private final ClusterConnection from;
    private final ClusterConnection to;
    private final ResourceId source;

    LogLink(ClusterConnection from, ClusterConnection to, ResourceId source) {
        this.from = from;
        this.to = to;
        this.source = source;
    }

    /**
     * Up to {@code limit} records of the partition from {@code offset}, in offset order. A record whose body or
     * headers the driver had to cut short is refused whole: a copy must be exact.
     */
    public List<Message> read(int partition, long offset, int limit) {
        List<Message> records = browse(at(partition, offset), partition, limit);
        for (Message message : records) {
            if (!message.truncated().isEmpty()) {
                throw new IllegalStateException("The record at offset "
                        + message.ref().position() + " was not read whole, so it was not copied.");
            }
        }
        return records;
    }

    /** The offset of the first record of the partition produced at or after {@code time}, or empty when none was. */
    public Optional<Long> offsetAt(int partition, Instant time) {
        List<Message> first = browse(new Position.AtTime(time), partition, 1);
        return first.isEmpty()
                ? Optional.empty()
                : Optional.of(Long.parseLong(first.getFirst().ref().position()));
    }

    /**
     * Writes the record to the topic exactly as it was read: key, headers in order, value or tombstone. Returns
     * where it landed when the driver says.
     *
     * @throws SendInDoubtException when the broker's confirmation never came back, so the record may be there
     */
    public SendReceipt write(ResourceId target, Integer partition, Message record) {
        SendTarget to0 = new SendTarget.ToDestination(
                target,
                Optional.empty(),
                partition == null ? Optional.empty() : Optional.of(PartitionId.of(String.valueOf(partition))));
        try {
            return to.messages().send(to0, Scope.whole(), OutboundMessage.copyOf(record));
        } catch (BrokerException e) {
            if (e.dispatch() == Dispatch.IN_DOUBT) {
                throw new SendInDoubtException("The target did not confirm the record, so it may be there.", e);
            }
            throw BrokerFailures.translate(e);
        }
    }

    private static Position at(int partition, long offset) {
        return new Position.AtOffsets(Map.of(Shard.partition(PartitionId.of(String.valueOf(partition))), offset));
    }

    private List<Message> browse(Position at, int partition, int limit) {
        try {
            return from.messages()
                    .browse(
                            source,
                            Scope.shards(Set.of(Shard.partition(PartitionId.of(String.valueOf(partition))))),
                            new BrowseRequest(at, limit, Optional.empty(), MAX_BODY_BYTES))
                    .messages();
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }
}
