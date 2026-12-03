package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.MessagePredicate.EvalContext;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailBehindView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailCaughtUpView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailGapView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailRecordView;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Follows a partitioned log from its end (ADR-0241). Each {@link #poll} reads up to {@value #PER_POLL} records from
 * every partition's next offset, without a consumer group, and sends the ones that match as {@code record} frames.
 * The tail is complete, not a sample: every record from the start is delivered unless a {@code gap} says that
 * retention or compaction removed some first, and a partition with more new records than one poll reads says it is
 * {@code behind} instead of calling itself live. The caller drives the polls, so a test needs no clock.
 *
 * <p>The caller's clear access is resolved on the request thread and carried in {@code context}: a poll runs on a
 * thread with no security context, and everything it needs from the policy takes the context explicitly.
 */
public final class LogTail {

    /** Records read from one partition per poll. */
    public static final int PER_POLL = BrokerMessages.PAGE_CAP;

    /** Where a tail's frames go. */
    public interface Sink {
        void send(String frame, Object payload);

        /** True once the client has gone away, which is what stops the tail. */
        boolean isCancelled();

        /** Ends the stream, after an {@code error} frame. */
        void complete();
    }

    /** What a tail reads and judges with. */
    public record Deps(
            BrokerMessages messages,
            LogBounds bounds,
            FilterGovernance governance,
            MessagePredicate predicate,
            ContentPolicy policy) {}

    private final Deps deps;
    private final UUID clusterId;
    private final ResourceId log;
    private final Map<Integer, Long> next;
    private final Predicate where;
    private final GovernContext context;
    private final Sink sink;
    private final Set<Integer> behind = new HashSet<>();
    private final Map<String, Long> clearServed = new ConcurrentHashMap<>();
    private final AtomicLong clearRows = new AtomicLong();

    /** {@code next} is each followed partition's first offset to read; {@code where} may be null for no filter. */
    public LogTail(
            Deps deps,
            UUID clusterId,
            ResourceId log,
            Map<Integer, Long> next,
            Predicate where,
            GovernContext context,
            Sink sink) {
        this.deps = deps;
        this.clusterId = clusterId;
        this.log = log;
        this.next = new TreeMap<>(next);
        this.where = where;
        this.context = context;
        this.sink = sink;
    }

    /** One round over every followed partition. */
    public void poll() {
        for (Map.Entry<Integer, Long> entry : next.entrySet()) {
            if (sink.isCancelled()) {
                return;
            }
            entry.setValue(poll(entry.getKey(), entry.getValue()));
        }
    }

    private long poll(int partition, long from) {
        LogBounds.Bounds bounds = deps.bounds().of(clusterId, log, partition);
        long at = from;
        if (at < bounds.start()) {
            sink.send("gap", new LogTailGapView(partition, at, bounds.start() - 1, bounds.start() - at));
            at = bounds.start();
        }
        if (at < bounds.end()) {
            LogPage page = deps.messages()
                    .browseLog(
                            clusterId,
                            log,
                            partition,
                            new Position.AtOffsets(
                                    Map.of(Shard.partition(PartitionId.of(String.valueOf(partition))), at)),
                            PER_POLL,
                            null);
            if (page.records().isEmpty()) {
                // What was between at and the end is gone, as compaction leaves it.
                at = bounds.end();
            }
            for (LogPage.LogRecord record : page.records()) {
                long offset = record.message().messageId();
                if (offset < at) {
                    continue;
                }
                at = offset + 1;
                deliver(partition, record);
                if (sink.isCancelled()) {
                    return at;
                }
            }
        }
        report(partition, bounds.end() - at);
        return at;
    }

    private void report(int partition, long lag) {
        if (lag > 0) {
            behind.add(partition);
            sink.send("behind", new LogTailBehindView(partition, lag));
        } else if (behind.remove(partition)) {
            sink.send("caughtUp", new LogTailCaughtUpView(partition));
        }
    }

    private void deliver(int partition, LogPage.LogRecord record) {
        if (!matches(partition, record)) {
            return;
        }
        GovernedMessage governed =
                deps.policy().govern(context, MessageService.content(record.message(), record.key()));
        Map<String, Long> served = ClearViewAudit.classesServedClear(List.of(governed));
        if (!served.isEmpty()) {
            served.forEach((dataClass, count) -> clearServed.merge(dataClass, count, Long::sum));
            clearRows.incrementAndGet();
        }
        sink.send(
                "record",
                new LogTailRecordView(
                        MessageService.toSummary(
                                record.message(),
                                governed,
                                record.tombstone(),
                                record.key(),
                                record.keyEncoding(),
                                partition),
                        MessageService.headersOf(record.message(), governed),
                        governed.decoded(),
                        governed.decodedKey()));
    }

    /** Whether a record matches the filter, evaluated over the governed copy for a caller without clear access. */
    private boolean matches(int partition, LogPage.LogRecord record) {
        if (where == null) {
            return true;
        }
        boolean clear = context.clearAccess();
        BrowsedMessage message =
                clear ? record.message() : deps.governance().forEvaluation(clusterId, log.name(), record.message());
        String key = clear ? record.key() : deps.governance().governedKey(clusterId, log.name(), record.key());
        return deps.predicate()
                .matches(where, message, new EvalContext(log.name(), log.name(), null, Instant.now(), key, partition));
    }

    /** The classes of value this tail served in clear, to be audited once when it ends. */
    public Map<String, Long> clearServed() {
        return Map.copyOf(clearServed);
    }

    /** How many records were served with a clear value. */
    public long clearRows() {
        return clearRows.get();
    }
}
