package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.access.Capability;
import io.github.sudoitir.openbroker.messaging.BulkOutcome;
import io.github.sudoitir.openbroker.messaging.MessageAction.Delete;
import io.github.sudoitir.openbroker.messaging.MessageAction.Move;
import io.github.sudoitir.openbroker.messaging.MessageAction.Retry;
import io.github.sudoitir.openbroker.messaging.MessageField;
import io.github.sudoitir.openbroker.messaging.MessageFilter;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.OutboundMessage;
import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.LogPurgeParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageDeleteParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageExpireParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageMoveParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageRetryParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.QueuePurgeParams;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.MessageActionRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.SendMessageRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.BrowseBoundView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.BrowseRemedyView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.HeaderView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessageDetailView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessagePageView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessageSummaryView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.PartitionResume;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ScanRange;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ScanView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.Counts;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard.Requirement;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BacklogBreakdown;
import io.github.sudoitir.rahdar.platform.broker.BodyEncoding;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
import io.github.sudoitir.rahdar.platform.broker.BrowseBound;
import io.github.sudoitir.rahdar.platform.broker.BrowsePage;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessages;
import io.github.sudoitir.rahdar.platform.broker.BulkCapExceededException;
import io.github.sudoitir.rahdar.platform.broker.BulkResult;
import io.github.sudoitir.rahdar.platform.broker.ChangeInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.IdentityBasis;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.broker.MessageExpiry;
import io.github.sudoitir.rahdar.platform.broker.MessageKind;
import io.github.sudoitir.rahdar.platform.broker.MessageLookup;
import io.github.sudoitir.rahdar.platform.broker.SendInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.SendNames;
import io.github.sudoitir.rahdar.platform.broker.SentMessages;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.governance.GovernContext;
import io.github.sudoitir.rahdar.platform.governance.GovernanceViews;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.Location;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator.QueueLocation;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Message browse and the destructive message operations for one queue on one
 * node (ADR-0021, ADR-0022). {@code address} / {@code routingType} come from the
 * cached {@code subscription_snapshot} row, or a live read for a queue the scrape has not reached,
 * never the client. Every broker request waits for
 * the node's rate ceiling in the transport itself (non-negotiable #1, ADR-0076); every mutation writes
 * an {@code audit_event} in its own transaction, before the broker call, updated
 * with the outcome (non-negotiable #3); a dry run is a broker-side estimate,
 * still audited with {@code dry_run = true}. A successful mutation nudges the SSE
 * {@code queues} topic after commit so the grid refreshes at once.
 */
@Service
@RequiredArgsConstructor
public class MessageService {

    static final int BROKER_PAGE_CAP = BrokerMessages.PAGE_CAP;

    /** The most characters of a body a list row carries; the message itself carries the rest. */
    static final int PREVIEW_CHARS = 200;

    private static final String BROWSE_CAPABILITY = "messages.browse";
    private static final String LOG_NOTE =
            "A log is read by offset: its size is its end offset less its start, and compaction leaves gaps.";
    private static final String DIALECT_RAHDAR = "rahdar";
    private static final String DIALECT_SELECTOR = "selector";
    private static final String STREAM_NOTE = "A stream is read by offset; reading never removes a message.";

    private static final String CORRELATION_ID = "correlationId";
    private static final String GROUP_ID = "groupId";
    static final String KEY_HEADER = "key";

    private final QueueLocator queueLocator;
    private final ClusterDirectory brokerNodes;
    private final BrokerMessages messages;
    private final MessageExpiry expiry;
    private final AuditService audit;
    private final ActorResolver actorResolver;
    private final SettingsService settings;
    private final SseHub sseHub;
    private final ClusterAccessGuard clusterAccess;
    private final ContentPolicy contentPolicy;
    private final ClearViewAudit clearViews;
    private final OperationGate gate;
    private final SystemExtensions extensions;
    private final WholeClusterPurge wholeClusterPurge;
    private final LogFilterScan logFilter;
    private final MessageProperties properties;
    private final ClusterKinds kinds;
    private final DeadLetterQueues deadLetterQueues;

    /** Resolved (node, address, routingType) for a queue name on a cluster. */
    record ResolvedQueue(ClusterNode node, String address, String routingType) {}

    /** What an operation would touch: how many messages, and the queue's identity for the gate's state key. */
    public record Reach(long count, String identity, String detail, boolean countUnknown) {
        public Reach(long count, String identity) {
            this(count, identity, null, false);
        }
    }

    /** A mutation result: an executed affected-count, or a point-in-time dry-run estimate. */
    public sealed interface Outcome {
        UUID node();

        record Affected(long count, UUID node) implements Outcome {}

        record DryRun(long count, long cap, boolean overCap, UUID node, IdentityBasis basis) implements Outcome {
            public DryRun(long count, long cap, boolean overCap, UUID node) {
                this(count, cap, overCap, node, IdentityBasis.INCARNATION);
            }
        }

        /**
         * A purge of a partitioned log moves a group's position and deletes nothing: {@code skipped} records are passed
         * over, none is destroyed, so the bulk cap, which counts destroyed messages, does not apply to it.
         */
        record LogPurged(long skipped, UUID node) implements Outcome {}

        /** What a purge of a partitioned log would skip, point in time: it destroys nothing and is not capped. */
        record LogPurgeDryRun(long skipped, long cap, UUID node) implements Outcome {}

        /**
         * An operation that did not reach every message, or not surely: {@code count} were acted on,
         * {@code notDone} holds every id that was not (gone, refused, or never sent), and {@code unconfirmed} the
         * ids that were sent and not confirmed.
         */
        record Partial(long count, List<String> notDone, List<String> unconfirmed, String error, UUID node)
                implements Outcome {

            public Partial(long count, List<String> notDone, String error, UUID node) {
                this(count, notDone, List.of(), error, node);
            }

            /** How many were done, not confirmed and not done, and why, for the audit and for an approved request. */
            public String summary() {
                if (notDone.isEmpty() && unconfirmed.isEmpty()) {
                    return "%d done: %s".formatted(count, error);
                }
                return "%d of %d done%s, %d not done: %s"
                        .formatted(
                                count,
                                count + unconfirmed.size() + notDone.size(),
                                unconfirmed.isEmpty() ? "" : ", " + unconfirmed.size() + " not confirmed",
                                notDone.size(),
                                error);
            }
        }

        /**
         * A send or a change whose confirmation never came back: it may or may not have happened, so it is
         * neither a success nor a failure, and sending a message again may duplicate it (ADR-0211).
         */
        record InDoubt(String detail, UUID node) implements Outcome {}
    }

    // ---- browse -----------------------------------------------------------

    public MessagePageView browse(
            UUID clusterId, String queueName, UUID nodeId, String filter, int page, int requestedSize) {
        clusterAccess.requireResource(clusterId, ResourceRef.subscription(queueName), MessagePermissions.MESSAGE_READ);
        ResolvedQueue resolved = resolve(clusterId, queueName, nodeId);
        // The broker serves at most BROKER_PAGE_CAP rows; the page size reported and used for hasNext is that one.
        int size = Math.min(requestedSize, BROKER_PAGE_CAP);
        BrowsePage result = messages.browse(clusterId, resolved.node().getId(), queueName, page, size, filter);
        GovernContext context = contentPolicy.context(clusterId, resolved.address(), queueName);
        List<BrowsedMessage> browsed = result.messages();
        List<GovernedMessage> governed = browsed.stream()
                .map(m -> contentPolicy.govern(context, content(m)))
                .toList();
        List<MessageSummaryView> rows = new ArrayList<>(browsed.size());
        for (int i = 0; i < browsed.size(); i++) {
            rows.add(toSummary(browsed.get(i), governed.get(i), false, null, null, null));
        }
        clearViews.recordClear(context, "SUBSCRIPTION", queueName, governed);
        Long total = result.total();
        // ponytail: with no broker count, a full page is taken to have a successor; the last page can be a false yes
        boolean hasNext = total != null ? (long) page * size < total : rows.size() == size;
        return new MessagePageView(
                        rows,
                        page,
                        size,
                        total,
                        hasNext,
                        result.totalUnavailable(),
                        resolved.node().getId(),
                        null,
                        result.truncated(),
                        result.truncated()
                                ? "The page was cut short at its " + (BrokerMessages.PAGE_BYTE_BUDGET >> 20)
                                        + " MB budget: ask for a smaller page to see every message."
                                : null,
                        DIALECT_SELECTOR,
                        null)
                .withBound(result.bound() == null ? null : browseBound(result.bound()));
    }

    private static BrowseBoundView browseBound(BrowseBound bound) {
        BrowseBound.Remedy remedy = bound.remedy();
        return new BrowseBoundView(
                bound.reason(),
                remedy == null ? null : new BrowseRemedyView(remedy.text(), remedy.snippet(), remedy.mediaType()));
    }

    // ---- browse a partition of a log --------------------------------------

    /** Where a read of a partition of a log starts. */
    public record LogStart(Kind kind, long offset, Instant time) {

        public enum Kind {
            EARLIEST,
            LATEST,
            OFFSET,
            TIME
        }

        /** {@code from} is earliest, latest, offset or time; the last two take a {@code value}. */
        public static LogStart parse(String from, String value) {
            String kind = from == null || from.isBlank() ? "earliest" : from;
            try {
                return switch (kind) {
                    case "earliest" -> new LogStart(Kind.EARLIEST, 0, null);
                    case "latest" -> new LogStart(Kind.LATEST, 0, null);
                    case "offset" -> new LogStart(Kind.OFFSET, Long.parseLong(value), null);
                    case "time" -> new LogStart(Kind.TIME, 0, Instant.parse(value));
                    default -> throw new IllegalArgumentException("from must be earliest, latest, offset or time.");
                };
            } catch (NumberFormatException | NullPointerException | DateTimeParseException _) {
                throw new IllegalArgumentException("from=" + kind + " needs a value that is "
                        + (kind.equals("offset") ? "an offset." : "an ISO-8601 time."));
            }
        }
    }

    /**
     * One page of a partition of a log (ADR-0216), read without joining a group. The request is placed against the
     * partition's start and end first: before the start it is read from the start and says retention moved it, and
     * past the end it is an empty page that states the end. {@code latest} is the last page. A filter is refused
     * with the driver's reason.
     */
    public MessagePageView browseLog(
            UUID clusterId, ResourceId log, int partition, LogStart from, String filter, int requestedSize) {
        return browseLog(clusterId, log, null, partition, from, filter, requestedSize);
    }

    /**
     * One page of every partition of a log. Records are ordered by timestamp, then partition, then offset, and a
     * record with no timestamp sorts last. {@code latest} keeps the newest records; a later page continues with older
     * ones and does not move on to a newer record. {@code at} continues from a per-partition offset. The page reads
     * at most {@code requestedSize} records from each partition and keeps that many, so it is a window, not the whole
     * log. A continuation may also name earlier offsets that are still owed; those are read a page at a time, and the
     * read still continues after the record the previous page showed.
     */
    public MessagePageView browseLog(
            UUID clusterId, ResourceId log, LogStart from, String at, String filter, int requestedSize) {
        return browseEvery(clusterId, log, false, from, at, filter, requestedSize);
    }

    /**
     * The same, through a group's subscription of the log: its records are those of the topic the subscription
     * reads, and the page says where the group stands on the partition.
     */
    public MessagePageView browseSubscriptionLog(
            UUID clusterId, ResourceId subscription, int partition, LogStart from, String filter, int requestedSize) {
        BacklogBreakdown.Breakdown breakdown = subscriptionLog(clusterId, subscription);
        return browseLog(clusterId, breakdown.destination(), breakdown, partition, from, filter, requestedSize);
    }

    /** Every partition of the topic a group's subscription reads, with where the group stands left to a focused read. */
    public MessagePageView browseSubscriptionLog(
            UUID clusterId, ResourceId subscription, LogStart from, String at, String filter, int requestedSize) {
        BacklogBreakdown.Breakdown breakdown = subscriptionLog(clusterId, subscription);
        return browseEvery(clusterId, breakdown.destination(), true, from, at, filter, requestedSize);
    }

    /** One record of the log a group's subscription reads. */
    public MessageDetailView detailSubscriptionLog(
            UUID clusterId, ResourceId subscription, int partition, long offset) {
        ResourceId topic = subscriptionLog(clusterId, subscription).destination();
        return detailLog(clusterId, topic, partition, offset, ResourceRef.destination(topic.name()), true);
    }

    /**
     * The topic a record is read from. Read directly, a topic the caller may not read is not found, as any resource
     * they cannot see is. Read through a group's subscription the caller can see, whose read was already authorised,
     * the topic is named on the page, so a topic they may not read is refused honestly: 403 naming the permission
     * they lack, not a not-found claiming the topic does not exist.
     */
    private void requireTopicRead(UUID clusterId, ResourceId log, boolean viaSubscription) {
        try {
            clusterAccess.requireResource(
                    clusterId, ResourceRef.destination(log.name()), MessagePermissions.MESSAGE_READ);
        } catch (NotFoundException e) {
            if (viaSubscription) {
                throw new ResourceForbiddenException(Permissions.DESTINATION_READ, "destination", log.name());
            }
            throw e;
        }
    }

    /** The subscription's breakdown, which names the destination whose log it reads; the caller may read both. */
    private BacklogBreakdown.Breakdown subscriptionLog(UUID clusterId, ResourceId subscription) {
        clusterAccess.requireResource(
                clusterId,
                ResourceRef.subscription(subscription.path().segments().getFirst()),
                MessagePermissions.MESSAGE_READ);
        BacklogBreakdown.Breakdown breakdown =
                extensions.require(clusterId, BacklogBreakdown.class).read(clusterId, subscription);
        if (breakdown.destination() == null) {
            throw new NotFoundException("destination of subscription", subscription.format());
        }
        return breakdown;
    }

    /**
     * One page of a stream, a subscription that is itself one log read as partition 0 (ADR-0224). Reading never
     * removes a message, and a stream has no transactions to hide.
     */
    public MessagePageView browseStream(
            UUID clusterId, ResourceId stream, int partition, LogStart from, String filter, int requestedSize) {
        return browseLog(
                clusterId,
                stream,
                partition,
                from,
                filter,
                requestedSize,
                new LogRead(null, ResourceRef.subscription(stream.name()), STREAM_NOTE, false, false));
    }

    /** One record of a stream, expanded. */
    public MessageDetailView detailStream(UUID clusterId, ResourceId stream, int partition, long offset) {
        return detailLog(clusterId, stream, partition, offset, ResourceRef.subscription(stream.name()));
    }

    private MessagePageView browseLog(
            UUID clusterId,
            ResourceId log,
            BacklogBreakdown.Breakdown through,
            int partition,
            LogStart from,
            String filter,
            int requestedSize) {
        return browseLog(
                clusterId,
                log,
                partition,
                from,
                filter,
                requestedSize,
                new LogRead(through, ResourceRef.destination(log.name()), LOG_NOTE, true, true));
    }

    private static String overCap(Object estimate, Object cap) {
        return "Over the safety cap (" + estimate + " > " + cap + ").";
    }

    /**
     * What differs between reading a destination's log and a stream: the breakdown it is read through, the access it
     * needs, the note it carries and whether uncommitted records are hidden.
     */
    private record LogRead(
            BacklogBreakdown.Breakdown through,
            ResourceRef readOf,
            String note,
            boolean uncommittedHidden,
            boolean rahdarFilter) {}

    private MessagePageView browseLog(
            UUID clusterId,
            ResourceId log,
            int partition,
            LogStart from,
            String filter,
            int requestedSize,
            LogRead read) {
        BacklogBreakdown.Breakdown through = read.through();
        if (through != null) {
            requireTopicRead(clusterId, log, true);
        } else {
            clusterAccess.requireResource(clusterId, read.readOf(), MessagePermissions.MESSAGE_READ);
        }
        rejectFuture(from);
        if (read.rahdarFilter() && filter != null && !filter.isBlank()) {
            return browseFilteredPartition(clusterId, log, partition, from, filter, requestedSize, read);
        }
        int size = Math.min(requestedSize, BROKER_PAGE_CAP);
        LogBounds.Bounds bounds = extensions.require(clusterId, LogBounds.class).of(clusterId, log, partition);
        PartitionRead readPartition = readPartition(clusterId, log, partition, bounds, from, filter, size);
        LogPage page = readPartition.page();
        GovernContext context = contentPolicy.context(clusterId, log.name(), log.name());
        List<GovernedMessage> governed = page.records().stream()
                .map(r -> contentPolicy.govern(context, content(r.message(), r.key())))
                .toList();
        List<MessageSummaryView> rows = new ArrayList<>(governed.size());
        for (int i = 0; i < governed.size(); i++) {
            LogPage.LogRecord record = page.records().get(i);
            rows.add(toSummary(
                    record.message(),
                    governed.get(i),
                    record.tombstone(),
                    record.key(),
                    record.keyEncoding(),
                    partition));
        }
        clearViews.recordClear(context, "DESTINATION", log.name(), governed);
        String notice =
                from.kind() == LogStart.Kind.TIME ? timeNotice(clusterId, log, partition, from, bounds, page) : null;
        return new MessagePageView(
                rows,
                1,
                size,
                null,
                page.next() != null,
                read.note(),
                null,
                new LogView(
                        partition,
                        bounds.start(),
                        bounds.end(),
                        page.next(),
                        readPartition.moved(),
                        read.uncommittedHidden(),
                        through == null
                                ? null
                                : through.partitions().stream()
                                        .filter(p -> p.partition() == partition)
                                        .map(BacklogBreakdown.PartitionLag::committed)
                                        .filter(Objects::nonNull)
                                        .findFirst()
                                        .orElse(null),
                        null),
                page.truncated(),
                notice,
                read.rahdarFilter() ? DIALECT_RAHDAR : DIALECT_SELECTOR,
                null);
    }

    /**
     * Every partition in one page. {@code at} names the partitions that still have records and the offset to read
     * each from; the others are finished. The order and the resume cursor are {@link LogMerge}'s.
     */
    private MessagePageView browseEvery(
            UUID clusterId,
            ResourceId log,
            boolean viaSubscription,
            LogStart from,
            String at,
            String filter,
            int requestedSize) {
        // A group's subscription is authorised before this is called. The topic itself is authorised either way.
        requireTopicRead(clusterId, log, viaSubscription);
        LogMerge.Continuation continuation = LogMerge.resume(at);
        if (!continuation.continued()) {
            rejectFuture(from);
        }
        if (filter != null && !filter.isBlank()) {
            return browseFilteredEvery(clusterId, log, from, continuation, filter, requestedSize);
        }
        int size = Math.min(requestedSize, BROKER_PAGE_CAP);
        Map<Integer, LogBounds.Bounds> partitions =
                extensions.require(clusterId, LogBounds.class).partitions(clusterId, log);
        Map<Integer, LogMerge.Fetched> fetched = new LinkedHashMap<>();
        boolean moved = false;
        boolean sawPartition = false;
        boolean allPastEnd = true;
        boolean truncated = false;
        for (var entry : partitions.entrySet()) {
            PartitionFetch read = readOpenPartition(
                    new PartitionTarget(clusterId, log, entry.getKey(), entry.getValue()),
                    continuation,
                    from,
                    filter,
                    size);
            if (read == null) {
                continue;
            }
            sawPartition = true;
            moved |= read.moved();
            allPastEnd &= read.pastEnd();
            truncated |= read.truncated();
            fetched.put(entry.getKey(), read.fetched());
        }
        // A continuation is already placed per partition. Only the first latest read picks the newest window.
        LogMerge.Window window = !continuation.continued() && from.kind() == LogStart.Kind.LATEST
                ? LogMerge.latest(fetched, size)
                : LogMerge.page(fetched, size);
        GovernContext context = contentPolicy.context(clusterId, log.name(), log.name());
        List<GovernedMessage> governed = new ArrayList<>(window.records().size());
        List<MessageSummaryView> rows = new ArrayList<>(window.records().size());
        for (LogMerge.Tagged tagged : window.records()) {
            LogPage.LogRecord record = tagged.record();
            GovernedMessage governedMessage = contentPolicy.govern(context, content(record.message(), record.key()));
            governed.add(governedMessage);
            rows.add(toSummary(
                    record.message(),
                    governedMessage,
                    record.tombstone(),
                    record.key(),
                    record.keyEncoding(),
                    tagged.partition()));
        }
        clearViews.recordClear(context, "DESTINATION", log.name(), governed);
        List<PartitionResume> resume = window.resume().entrySet().stream()
                .map(entry -> new PartitionResume(
                        entry.getKey(),
                        entry.getValue().offset(),
                        entry.getValue().end(),
                        entry.getValue().pendingText()))
                .toList();
        String notice = mergedNotice(from, continuation, window, sawPartition && allPastEnd);
        return new MessagePageView(
                rows,
                1,
                size,
                null,
                !resume.isEmpty(),
                LOG_NOTE,
                null,
                new LogView(null, 0, 0, null, moved, true, null, resume),
                truncated,
                notice,
                DIALECT_RAHDAR,
                null);
    }

    /**
     * One partition read through a filter (ADR-0241): the SQL WHERE dialect, evaluated by Rahdar over the records it
     * reads, from the requested start until a page of matches or the scan cap. The filter is parsed and guarded
     * before any record is read.
     */
    private MessagePageView browseFilteredPartition(
            UUID clusterId,
            ResourceId log,
            int partition,
            LogStart from,
            String filter,
            int requestedSize,
            LogRead read) {
        int size = Math.min(requestedSize, BROKER_PAGE_CAP);
        FilterAst.Predicate where = logFilter.parse(clusterId, log.name(), filter);
        LogBounds.Bounds bounds = extensions.require(clusterId, LogBounds.class).of(clusterId, log, partition);
        boolean moved = from.kind() == LogStart.Kind.OFFSET && from.offset() < bounds.start();
        GovernContext context = contentPolicy.context(clusterId, log.name(), log.name());
        LogFilterScan.Result result = logFilter.scan(
                clusterId,
                log,
                where,
                context.clearAccess(),
                Map.of(
                        partition,
                        new LogFilterScan.Cursor(filteredStart(clusterId, log, partition, bounds, from), bounds.end())),
                size);
        LogFilterScan.Cursor next = result.unfinished().get(partition);
        Long subscriptionPosition = read.through() == null
                ? null
                : read.through().partitions().stream()
                        .filter(p -> p.partition() == partition)
                        .map(BacklogBreakdown.PartitionLag::committed)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(null);
        return filteredPage(
                clusterId,
                log,
                result,
                size,
                read.note(),
                new LogView(
                        partition,
                        bounds.start(),
                        bounds.end(),
                        next == null ? null : next.next(),
                        moved,
                        read.uncommittedHidden(),
                        subscriptionPosition,
                        null));
    }

    /** Every partition read through a filter, round-robin, with the scan cap shared between them. */
    private MessagePageView browseFilteredEvery(
            UUID clusterId,
            ResourceId log,
            LogStart from,
            LogMerge.Continuation continuation,
            String filter,
            int requestedSize) {
        int size = Math.min(requestedSize, BROKER_PAGE_CAP);
        FilterAst.Predicate where = logFilter.parse(clusterId, log.name(), filter);
        Map<Integer, LogBounds.Bounds> partitions =
                extensions.require(clusterId, LogBounds.class).partitions(clusterId, log);
        Map<Integer, LogFilterScan.Cursor> cursors = new LinkedHashMap<>();
        boolean moved = false;
        for (var entry : partitions.entrySet()) {
            LogBounds.Bounds bounds = entry.getValue();
            if (continuation.continued()) {
                LogMerge.Placed placed = continuation.places().get(entry.getKey());
                if (placed != null) {
                    long end = placed.end() == null ? bounds.end() : Math.min(placed.end(), bounds.end());
                    cursors.put(
                            entry.getKey(), new LogFilterScan.Cursor(Math.max(placed.offset(), bounds.start()), end));
                }
                continue;
            }
            moved |= from.kind() == LogStart.Kind.OFFSET && from.offset() < bounds.start();
            cursors.put(
                    entry.getKey(),
                    new LogFilterScan.Cursor(
                            filteredStart(clusterId, log, entry.getKey(), bounds, from), bounds.end()));
        }
        GovernContext context = contentPolicy.context(clusterId, log.name(), log.name());
        LogFilterScan.Result result = logFilter.scan(clusterId, log, where, context.clearAccess(), cursors, size);
        List<PartitionResume> resume = result.unfinished().entrySet().stream()
                .map(e -> new PartitionResume(
                        e.getKey(), e.getValue().next(), e.getValue().end()))
                .toList();
        return filteredPage(
                clusterId, log, result, size, LOG_NOTE, new LogView(null, 0, 0, null, moved, true, null, resume));
    }

    /** Where a filtered scan of a partition starts, for the start the operator asked for. */
    private long filteredStart(UUID clusterId, ResourceId log, int partition, LogBounds.Bounds bounds, LogStart from) {
        return switch (from.kind()) {
            case EARLIEST -> bounds.start();
            case OFFSET -> Math.clamp(from.offset(), bounds.start(), bounds.end());
            // The newest records: the scan reads forward from where the cap's worth of records ends at the log's end.
            case LATEST -> Math.max(bounds.start(), bounds.end() - properties.logFilterScanCap());
            case TIME -> {
                LogPage first =
                        messages.browseLog(clusterId, log, partition, new Position.AtTime(from.time()), 1, null);
                yield first.records().isEmpty()
                        ? bounds.end()
                        : first.records().getFirst().message().offset();
            }
        };
    }

    /** The governed rows of a filtered scan, and what it read. */
    private MessagePageView filteredPage(
            UUID clusterId, ResourceId log, LogFilterScan.Result result, int size, String note, LogView logView) {
        GovernContext context = contentPolicy.context(clusterId, log.name(), log.name());
        List<GovernedMessage> governed = new ArrayList<>(result.matches().size());
        List<MessageSummaryView> rows = new ArrayList<>(result.matches().size());
        for (LogMerge.Tagged tagged : result.matches()) {
            LogPage.LogRecord record = tagged.record();
            GovernedMessage governedMessage = contentPolicy.govern(context, content(record.message(), record.key()));
            governed.add(governedMessage);
            rows.add(toSummary(
                    record.message(),
                    governedMessage,
                    record.tombstone(),
                    record.key(),
                    record.keyEncoding(),
                    tagged.partition()));
        }
        clearViews.recordClear(context, "DESTINATION", log.name(), governed);
        String notice = !result.exhausted() && rows.size() < size
                ? "The scan stopped at its cap of " + properties.logFilterScanCap()
                        + " records before it found a page of matches. More records may match: continue to read on."
                : null;
        return new MessagePageView(
                rows,
                1,
                size,
                null,
                !result.exhausted(),
                note,
                null,
                logView,
                false,
                notice,
                DIALECT_RAHDAR,
                new ScanView(
                        result.scanned(),
                        rows.size(),
                        result.exhausted(),
                        result.ranges().stream()
                                .map(r -> new ScanRange(r.partition(), r.from(), r.to()))
                                .toList()));
    }

    /** Why a merged page is empty or could not place a record, when the rows alone would not say it. */
    private static String mergedNotice(
            LogStart from, LogMerge.Continuation continuation, LogMerge.Window window, boolean allPastEnd) {
        if (!continuation.continued() && from.kind() == LogStart.Kind.OFFSET && allPastEnd) {
            return "Offset " + from.offset()
                    + " is past the end of every partition. Each partition ends at its own offset.";
        }
        if (from.kind() == LogStart.Kind.TIME
                && window.records().stream()
                        .anyMatch(tagged -> tagged.record().message().timestamp() <= 0)) {
            return "Some records carry no timestamp, so a start time cannot place them.";
        }
        return null;
    }

    /** A start time that has not happened yet matches nothing, so it is refused before any partition is read. */
    private static void rejectFuture(LogStart from) {
        if (from.kind() == LogStart.Kind.TIME && from.time().isAfter(Instant.now())) {
            throw new IllegalArgumentException("The start time " + from.time()
                    + " is in the future, so no record can be at or after it. Choose a time that has passed, or"
                    + " read from latest.");
        }
    }

    /**
     * One partition of a merged read, or nothing when this continuation has already finished it. A partition the
     * continuation does not name is finished. The first page names none, so every partition is read from {@code from}.
     */
    private PartitionFetch readOpenPartition(
            PartitionTarget target, LogMerge.Continuation continuation, LogStart from, String filter, int size) {
        if (continuation.continued() && !continuation.places().containsKey(target.partition())) {
            return null;
        }
        LogMerge.Placed placed =
                continuation.continued() ? continuation.places().get(target.partition()) : null;
        return fetchPartition(target, from, placed, filter, size);
    }

    /**
     * One partition of a merged read. The first page reads from {@code from}. A continuation reads the offsets it
     * still owes, at most a page of them, and reads forward from its cursor unless that cursor is already at its
     * end. A finished partition, one whose end is at or before its cursor and that owes nothing, is skipped.
     */
    private PartitionFetch fetchPartition(
            PartitionTarget target, LogStart from, LogMerge.Placed placed, String filter, int size) {
        if (placed == null) {
            return firstFetch(target, from, filter, size);
        }
        // A bound at or before the cursor has nothing forward of what this page has already shown.
        if (finished(placed)) {
            return null;
        }
        PendingRead pending = readPending(target, placed, filter, size);
        ForwardRead forward = readForward(target, placed, filter, size);
        return combine(placed, pending, forward);
    }

    private PartitionFetch firstFetch(PartitionTarget target, LogStart from, String filter, int size) {
        PartitionRead read = readPartition(
                target.clusterId(), target.log(), target.partition(), target.bounds(), from, filter, size);
        return new PartitionFetch(
                new LogMerge.Fetched(read.page().records(), read.page().next()),
                read.moved(),
                read.pastEnd(),
                read.page().truncated());
    }

    private static boolean finished(LogMerge.Placed placed) {
        return placed.pending().isEmpty() && placed.end() != null && placed.end() <= placed.offset();
    }

    private PendingRead readPending(PartitionTarget target, LogMerge.Placed placed, String filter, int size) {
        List<LogPage.LogRecord> records = new ArrayList<>();
        List<LogMerge.Span> owed = new ArrayList<>();
        int budget = size;
        boolean moved = false;
        boolean truncated = false;
        boolean oweTheRest = false;
        for (LogMerge.Span span : placed.pending()) {
            LogMerge.Span clipped = clipPending(span, placed.end());
            if (clipped == null) {
                continue;
            }
            if (oweTheRest || budget <= 0) {
                owed.add(clipped);
                oweTheRest = true;
            } else {
                SpanTake take = takeSpan(target, clipped.from(), clipped.to(), filter, budget);
                records.addAll(take.records());
                budget -= take.records().size();
                moved |= take.moved();
                truncated |= take.truncated();
                if (take.remainder() != null) {
                    owed.add(take.remainder());
                    oweTheRest = true;
                }
            }
        }
        return new PendingRead(records, owed, moved, truncated);
    }

    /** The span still inside an exclusive end, or null when it starts at or after that end. */
    private static LogMerge.Span clipPending(LogMerge.Span span, Long end) {
        if (end != null && span.from() >= end) {
            return null;
        }
        if (end == null || span.to() < end) {
            return span;
        }
        return new LogMerge.Span(span.from(), end - 1);
    }

    private ForwardRead readForward(PartitionTarget target, LogMerge.Placed placed, String filter, int size) {
        if (placed.end() != null && placed.offset() >= placed.end()) {
            return new ForwardRead(List.of(), null, placed.offset(), false, false, false);
        }
        int readSize = forwardSize(placed, size);
        LogStart start = new LogStart(LogStart.Kind.OFFSET, placed.offset(), null);
        PartitionRead read = readPartition(
                target.clusterId(), target.log(), target.partition(), target.bounds(), start, filter, readSize);
        Long end = placed.end();
        List<LogPage.LogRecord> records = read.page().records().stream()
                .filter(record -> end == null || record.message().offset() < end)
                .toList();
        Long next = read.page().next();
        if (end != null && next != null && next >= end) {
            next = null;
        }
        return new ForwardRead(
                records,
                next,
                forwardWatermark(placed, records, next),
                read.moved(),
                read.pastEnd(),
                read.page().truncated());
    }

    private static int forwardSize(LogMerge.Placed placed, int size) {
        if (placed.end() == null) {
            return size;
        }
        long room = placed.end() - placed.offset();
        if (room < size) {
            return (int) room;
        }
        return size;
    }

    private static Long forwardWatermark(LogMerge.Placed placed, List<LogPage.LogRecord> records, Long next) {
        if (next != null) {
            return next;
        }
        if (!records.isEmpty()) {
            return records.getLast().message().offset() + 1;
        }
        return placed.offset();
    }

    private static PartitionFetch combine(LogMerge.Placed placed, PendingRead pending, ForwardRead forward) {
        List<LogPage.LogRecord> records =
                new ArrayList<>(pending.records().size() + forward.records().size());
        records.addAll(pending.records());
        records.addAll(forward.records());
        return new PartitionFetch(
                new LogMerge.Fetched(
                        byOffset(records), forward.next(), placed.end(), pending.owed(), forward.watermark()),
                pending.moved() || forward.moved(),
                forward.pastEnd(),
                pending.truncated() || forward.truncated());
    }

    /** At most {@code budget} records of one owed span, and the part of the span this read did not reach. */
    private SpanTake takeSpan(PartitionTarget target, long from, long to, String filter, int budget) {
        int take = budget;
        long width = to - from;
        if (width >= 0 && width < budget) {
            take = (int) width + 1;
        }
        LogStart start = new LogStart(LogStart.Kind.OFFSET, from, null);
        PartitionRead read = readPartition(
                target.clusterId(), target.log(), target.partition(), target.bounds(), start, filter, take);
        List<LogPage.LogRecord> got = read.page().records().stream()
                .filter(record -> {
                    long id = record.message().offset();
                    return id >= from && id <= to;
                })
                .toList();
        Long next = read.page().next();
        long consumed;
        if (next != null && next > from) {
            consumed = next;
        } else if (!got.isEmpty()) {
            consumed = got.getLast().message().offset() + 1;
        } else {
            consumed = to + 1;
        }
        LogMerge.Span remainder = consumed <= to ? new LogMerge.Span(consumed, to) : null;
        return new SpanTake(got, remainder, read.moved(), read.page().truncated());
    }

    /** Records in offset order, with one record per offset. */
    private static List<LogPage.LogRecord> byOffset(List<LogPage.LogRecord> records) {
        List<LogPage.LogRecord> sorted = new ArrayList<>(records);
        sorted.sort(Comparator.comparingLong(record -> record.message().offset()));
        List<LogPage.LogRecord> unique = new ArrayList<>(sorted.size());
        Long previous = null;
        for (LogPage.LogRecord record : sorted) {
            long id = record.message().offset();
            if (previous != null && previous.longValue() == id) {
                continue;
            }
            unique.add(record);
            previous = id;
        }
        return List.copyOf(unique);
    }

    /** The partition a merged read is asking one broker call about. */
    private record PartitionTarget(UUID clusterId, ResourceId log, int partition, LogBounds.Bounds bounds) {}

    /** Owed offsets read for one partition, and the spans this page did not reach. */
    private record PendingRead(
            List<LogPage.LogRecord> records, List<LogMerge.Span> owed, boolean moved, boolean truncated) {}

    /** The forward read after the owed offsets, and the offset the next forward read starts at. */
    private record ForwardRead(
            List<LogPage.LogRecord> records,
            Long next,
            Long watermark,
            boolean moved,
            boolean pastEnd,
            boolean truncated) {}

    /** What one partition contributed to a merged page, and how its read was placed. */
    private record PartitionFetch(LogMerge.Fetched fetched, boolean moved, boolean pastEnd, boolean truncated) {}

    /** Records taken from an owed span, and the inclusive remainder still to read. */
    private record SpanTake(
            List<LogPage.LogRecord> records, LogMerge.Span remainder, boolean moved, boolean truncated) {}

    /** One partition placed against its start and end, then read. An offset past the end reads nothing. */
    private PartitionRead readPartition(
            UUID clusterId,
            ResourceId log,
            int partition,
            LogBounds.Bounds bounds,
            LogStart from,
            String filter,
            int size) {
        Shard shard = Shard.partition(PartitionId.of(String.valueOf(partition)));
        boolean moved = false;
        boolean pastEnd = false;
        long offset = bounds.start();
        switch (from.kind()) {
            case LATEST -> offset = Math.max(bounds.start(), bounds.end() - size);
            case OFFSET -> {
                moved = from.offset() < bounds.start();
                pastEnd = from.offset() > bounds.end();
                offset = Math.clamp(from.offset(), bounds.start(), bounds.end());
            }
            case EARLIEST, TIME -> {
                // Earliest stays at the partition start. A time is placed by Position.AtTime below.
            }
        }
        Position at = from.kind() == LogStart.Kind.TIME
                ? new Position.AtTime(from.time())
                : new Position.AtOffsets(Map.of(shard, offset));
        LogPage page = from.kind() != LogStart.Kind.TIME && offset >= bounds.end()
                ? new LogPage(List.of(), null)
                : messages.browseLog(clusterId, log, partition, at, size, filter);
        return new PartitionRead(moved, pastEnd, page);
    }

    /** Where one partition's read was placed, and the page it returned. */
    private record PartitionRead(boolean moved, boolean pastEnd, LogPage page) {}

    /**
     * Why a read from a time found nothing, or what it could not match: an empty page says where the partition's
     * records end in time, and records with no timestamp are named as unmatchable by time.
     */
    private String timeNotice(
            UUID clusterId, ResourceId log, int partition, LogStart from, LogBounds.Bounds bounds, LogPage page) {
        if (!page.records().isEmpty()) {
            return page.records().stream().anyMatch(r -> r.message().timestamp() <= 0)
                    ? "Some records carry no timestamp, so a start time cannot place them."
                    : null;
        }
        if (bounds.end() <= bounds.start()) {
            return "The partition holds no records.";
        }
        LogPage last = messages.browseLog(
                clusterId,
                log,
                partition,
                new Position.AtOffsets(
                        Map.of(Shard.partition(PartitionId.of(String.valueOf(partition))), bounds.end() - 1)),
                1,
                null);
        long at = last.records().isEmpty()
                ? 0
                : last.records().getFirst().message().timestamp();
        return "No record at or after " + from.time() + "; the partition's last record "
                + (at > 0
                        ? "is at " + Instant.ofEpochMilli(at) + "."
                        : "carries no timestamp, so it cannot be placed by time.");
    }

    /** One record of a partition of a log, expanded. */
    public MessageDetailView detailLog(UUID clusterId, ResourceId log, int partition, long offset) {
        return detailLog(clusterId, log, partition, offset, ResourceRef.destination(log.name()));
    }

    private MessageDetailView detailLog(
            UUID clusterId, ResourceId log, int partition, long offset, ResourceRef readOf) {
        return detailLog(clusterId, log, partition, offset, readOf, false);
    }

    private MessageDetailView detailLog(
            UUID clusterId, ResourceId log, int partition, long offset, ResourceRef readOf, boolean viaSubscription) {
        if (viaSubscription) {
            requireTopicRead(clusterId, log, true);
        } else {
            clusterAccess.requireResource(clusterId, readOf, MessagePermissions.MESSAGE_READ);
        }
        LogPage page = messages.browseLog(
                clusterId,
                log,
                partition,
                new Position.AtOffsets(Map.of(Shard.partition(PartitionId.of(String.valueOf(partition))), offset)),
                1,
                null);
        LogPage.LogRecord record = page.records().stream()
                .filter(r -> r.message().offset() == offset)
                .findFirst()
                .orElseThrow(() -> new NotFoundException("record", offset));
        GovernContext context = contentPolicy.context(clusterId, log.name(), log.name());
        GovernedMessage governed = contentPolicy.govern(context, content(record.message(), record.key()));
        clearViews.recordClear(context, "MESSAGE", log.name() + "/" + partition + "/" + offset, List.of(governed));
        return toDetail(record.message(), governed, null, record.tombstone(), record.key(), record.keyEncoding(), true);
    }

    /** An action request that moves into the queue of this name, for a caller that holds names rather than ids. */
    public MessageActionRequest actionRequest(UUID clusterId, List<String> ids, String filter, String targetQueue) {
        return new MessageActionRequest(
                ids.stream().map(String::valueOf).toList(),
                filter,
                targetQueue == null
                        ? null
                        : messages.queueId(clusterId, targetQueue).format());
    }

    /** One message among the first the queue holds on the node. */
    public MessageDetailView detail(UUID clusterId, String queueName, String messageId, UUID nodeId, String filter) {
        return detail(clusterId, queueName, messageId, nodeId, filter, 1, BROKER_PAGE_CAP);
    }

    /**
     * One message, expanded. A system that can select a message by its id is asked for that message; on any other it is
     * looked for on the page of the browse it was listed on. Either way one bounded page is read.
     */
    public MessageDetailView detail(
            UUID clusterId,
            String queueName,
            String messageId,
            UUID nodeId,
            String filter,
            int page,
            int requestedSize) {
        clusterAccess.requireResource(clusterId, ResourceRef.subscription(queueName), MessagePermissions.MESSAGE_READ);
        ResolvedQueue resolved = resolve(clusterId, queueName, nodeId);
        UUID node = resolved.node().getId();
        BrowsePage result = extensions
                .forCluster(clusterId, MessageLookup.class)
                .map(lookup -> messages.browse(clusterId, node, queueName, 1, 1, lookup.selectorOf(messageId)))
                .orElseGet(() -> messages.browse(
                        clusterId, node, queueName, page, Math.min(requestedSize, BROKER_PAGE_CAP), filter));
        BrowsedMessage message = result.messages().stream()
                .filter(m -> m.messageId().equals(messageId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("message", messageId));
        GovernContext context = contentPolicy.context(clusterId, resolved.address(), queueName);
        GovernedMessage governed = contentPolicy.govern(context, content(message));
        clearViews.recordClear(context, "MESSAGE", queueName + "/" + messageId, List.of(governed));
        return toDetail(message, governed, node);
    }

    /**
     * Refuses a browse of a kind the system cannot browse, with the driver's own reason (409), before anything is
     * read from the broker: a classic or quorum queue's messages are not read without taking them.
     */
    public void requireBrowsable(UUID clusterId, ResourceId id) {
        messages.unavailableBecause(clusterId, BROWSE_CAPABILITY, id).ifPresent(reason -> {
            throw new ConflictException(BrokerProblems.UNAVAILABLE_ON_KIND, reason);
        });
    }

    /**
     * Refuses a per-message action the cluster's system does not offer, with the system's own reason: a
     * partitioned log is append-only, so a single record is neither moved nor deleted (409).
     */
    public void requireOffered(UUID clusterId, MessageAction action) {
        String capability =
                switch (action) {
                    case MOVE, RETRY -> Capability.MOVE_MESSAGES.id();
                    case DELETE, EXPIRE -> Capability.DELETE_MESSAGES.id();
                };
        messages.unavailableBecause(clusterId, capability).ifPresent(reason -> {
            throw new ConflictException(BrokerProblems.ACTION_UNAVAILABLE, reason);
        });
    }

    // ---- send (Slice 4) -------------------------------------------------

    /**
     * What the gate holds of sending one message: where it goes and how large it is. What it says is {@code content}
     * alone, which nobody but the broker reads.
     *
     * @param target the queue's name, or the name of the resource {@code id} names
     * @param id the resource, on a cluster read as one and for a destination; null for a queue on a node
     * @param destination whether {@code id} is a destination, which routes the message
     * @param content the body, the headers and the properties, as {@link SealedContent}
     */
    record MessageSendParams(
            UUID clusterId,
            String target,
            String id,
            boolean destination,
            UUID nodeId,
            MessageKind kind,
            boolean durable,
            String routingKey,
            int bodyLength,
            int headerCount,
            int propertyCount,
            String content) {

        /** The content is never printed. */
        @Override
        public String toString() {
            return "MessageSendParams[clusterId=" + clusterId + ", target=" + target + ", kind=" + kind + "]";
        }

        private static MessageSendParams of(
                UUID clusterId, String target, String id, boolean destination, UUID nodeId, SendMessageRequest req) {
            return new MessageSendParams(
                    clusterId,
                    target,
                    id,
                    destination,
                    nodeId,
                    req.kind(),
                    req.durable(),
                    req.routingKey(),
                    req.body().length(),
                    req.headers().size(),
                    req.properties().size(),
                    SealedContent.of(req));
        }

        private OutboundMessage message() {
            SealedContent sealed = SealedContent.read(content);
            return SentMessages.of(kind, durable, sealed.body(), sealed.headers(), sealed.properties());
        }
    }

    /**
     * How a send ended. A failure is carried out of the gate instead of being thrown through it: its words can quote
     * the message, and the gate keeps the words of what it sees thrown.
     */
    private record Delivery(Attempt<Outcome> attempt, RuntimeException failure) {

        private Attempt<Outcome> orThrow() {
            if (failure != null) {
                throw failure;
            }
            return attempt;
        }
    }

    /** Where a queue's messages are sent, once the caller is known to read the queue and to send there. */
    private record Route(ResolvedQueue queue, ResourceRef target) {}

    private Route sendRoute(UUID clusterId, String queueName, UUID nodeId) {
        // A message is sent to the address the queue is bound to; a queue whose address the caller may not
        // use is, to them, a queue that is not there.
        clusterAccess.requireResource(clusterId, ResourceRef.subscription(queueName), Permissions.SUBSCRIPTION_READ);
        ResolvedQueue resolved = resolve(clusterId, queueName, nodeId);
        // A queue with no address of its own (ActiveMQ Classic's) is sent to directly: there is no address to route by.
        ResourceRef sendTarget = resolved.address() == null
                ? ResourceRef.subscription(queueName)
                : ResourceRef.destination(resolved.address());
        try {
            clusterAccess.requireResource(clusterId, sendTarget, MessagePermissions.MESSAGE_SEND);
        } catch (NotFoundException _) {
            throw new NotFoundException("queue", queueName);
        }
        return new Route(resolved, sendTarget);
    }

    private void requireSendById(UUID clusterId, String name, boolean destination) {
        clusterAccess.requireResource(
                clusterId,
                destination ? ResourceRef.destination(name) : ResourceRef.subscription(name),
                MessagePermissions.MESSAGE_SEND);
    }

    public Attempt<Outcome> send(
            UUID clusterId, String queueName, UUID nodeId, SendMessageRequest req, boolean dryRun) {
        SendNames.validate(req.headers(), req.properties());
        requireDecodableBody(req);
        Route route = sendRoute(clusterId, queueName, nodeId);
        if (dryRun) {
            UUID node = route.queue().node().getId();
            AuditEvent event = begin(
                    "SEND_MESSAGE",
                    queueName,
                    clusterId,
                    node,
                    Map.of("kind", req.kind().name()),
                    true);
            audit.succeed(event, 1);
            return new Attempt.Ok<>(new Outcome.DryRun(1, settings.intValue(BrokerSettings.BULK_CAP), false, node));
        }
        return gatedSend(MessageSendParams.of(clusterId, queueName, null, false, nodeId, req))
                .orThrow();
    }

    /**
     * Sends a message to a resource of a cluster read as one, by id: straight to a queue, or to an exchange with an
     * optional routing key. An exchange that routes it nowhere is a {@code 409 not-routed}.
     */
    public Attempt<Outcome> sendById(
            UUID clusterId, ResourceId target, ResourceClass resourceClass, SendMessageRequest req, boolean dryRun) {
        if (kinds.partitioned(clusterId, target.kind().value())) {
            throw SendIsNotProduceException.forTopic(target.name());
        }
        boolean queue = resourceClass == ResourceClass.SUBSCRIPTION;
        if (queue && req.routingKey() != null) {
            throw new IllegalArgumentException(
                    "A routing key goes to an exchange; a message sent straight to a queue is not routed.");
        }
        requireSendById(clusterId, target.name(), !queue);
        SendNames.validate(req.headers(), req.properties());
        requireDecodableBody(req);
        MessageSendParams params = MessageSendParams.of(clusterId, target.name(), target.format(), !queue, null, req);
        if (dryRun) {
            AuditEvent event = begin("SEND_MESSAGE", target.name(), clusterId, null, sendAudit(params), true);
            audit.succeed(event, 1);
            return new Attempt.Ok<>(new Outcome.DryRun(1, settings.intValue(BrokerSettings.BULK_CAP), false, null));
        }
        return gatedSend(params).orThrow();
    }

    private static Map<String, Object> sendAudit(MessageSendParams p) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("kind", p.kind().name());
        if (p.id() != null) {
            params.put("id", p.id());
        }
        return params;
    }

    /**
     * Where the message would go now, for the gate, as the caller who must be allowed to send there. A queue bound to
     * another address since is another destination.
     */
    String sendState(MessageSendParams p) {
        if (p.id() != null) {
            requireSendById(p.clusterId(), p.target(), p.destination());
            return p.id();
        }
        ResourceRef target = sendRoute(p.clusterId(), p.target(), p.nodeId()).target();
        return target.type() + "|" + target.name();
    }

    /**
     * Sends an approved message as its requester. What the broker said of a failure stays out of the request's record,
     * because it can quote the message.
     */
    void replay(MessageSendParams p) {
        sendState(p);
        Delivery delivery = gatedSend(p);
        if (delivery.failure() instanceof ConflictException refused && isNotRouted(refused)) {
            throw refused;
        }
        if (delivery.failure() != null) {
            throw new IllegalStateException(SEND_FAILED);
        }
        if (delivery.attempt() instanceof Attempt.Failed<Outcome>(var kind, var _)) {
            throw new BrokerConnectionException(kind, notSent(kind));
        }
    }

    @Gated("message.send")
    private Delivery gatedSend(MessageSendParams params) {
        return gate.run(Operation.of(params), () -> deliver(params));
    }

    private static final String SEND_FAILED = "The broker did not take the message.";

    private static String notSent(BrokerConnectionException.Kind kind) {
        return SEND_FAILED + " " + kind.defaultMessage();
    }

    private Delivery deliver(MessageSendParams p) {
        Route route = p.id() == null ? sendRoute(p.clusterId(), p.target(), p.nodeId()) : null;
        UUID node = route == null ? null : route.queue().node().getId();
        AuditEvent event = begin("SEND_MESSAGE", p.target(), p.clusterId(), node, sendAudit(p), false);
        try {
            if (route != null) {
                messages.sendTo(p.clusterId(), node, route.target(), p.message());
            } else {
                messages.sendById(
                        p.clusterId(),
                        ResourceId.parse(p.id()),
                        p.destination() ? ResourceClass.DESTINATION : ResourceClass.SUBSCRIPTION,
                        p.routingKey(),
                        p.message());
            }
        } catch (SendInDoubtException e) {
            audit.inDoubt(event, e.getMessage());
            publishQueuesAfterCommit(p.clusterId(), p.target());
            return new Delivery(new Attempt.Ok<>(new Outcome.InDoubt(e.getMessage(), node)), null);
        } catch (BrokerConnectionException e) {
            audit.fail(event, notSent(e.kind()));
            return new Delivery(new Attempt.Failed<>(e.kind(), e.getMessage()), null);
        } catch (ConflictException e) {
            audit.fail(event, isNotRouted(e) ? e.getMessage() : SEND_FAILED);
            return new Delivery(null, e);
        } catch (RuntimeException e) {
            audit.fail(event, SEND_FAILED);
            return new Delivery(null, e);
        }
        audit.succeed(event, 1);
        publishQueuesAfterCommit(p.clusterId(), p.target());
        return new Delivery(new Attempt.Ok<>(new Outcome.Affected(1, node)), null);
    }

    /** An exchange that routed the message nowhere: its words name the exchange and the key, not the message. */
    private static boolean isNotRouted(ConflictException e) {
        return BrokerProblems.NOT_ROUTED.equals(e.type());
    }

    private static void requireDecodableBody(SendMessageRequest req) {
        if (req.kind() != MessageKind.BYTES) {
            return;
        }
        try {
            Base64.getDecoder().decode(req.body());
        } catch (IllegalArgumentException _) {
            throw new IllegalArgumentException("The body of a BYTES message must be valid base64.");
        }
    }

    // ---- move / retry / delete / expire (Slices 5 + 6) ----------------

    /**
     * Runs a message action. A dry run is never gated; a real one passes the approval gate as the {@code
     * message.<action>} operation (ADR-0179).
     */
    public Attempt<Outcome> execute(
            UUID clusterId,
            String queueName,
            UUID nodeId,
            MessageAction action,
            MessageActionRequest req,
            boolean dryRun,
            boolean override) {
        // Every caller, the screens, the tool and a replay alike, is refused a per-record action on a log before any
        // broker call.
        requirePossible(clusterId, queueName, action, req);
        if (dryRun) {
            return run(clusterId, queueName, nodeId, action, req, true, override);
        }
        return switch (action) {
            case MOVE -> move(new MessageMoveParams(clusterId, queueName, nodeId, req, override));
            case RETRY -> retry(new MessageRetryParams(clusterId, queueName, nodeId, req, override));
            case DELETE -> delete(new MessageDeleteParams(clusterId, queueName, nodeId, req, override));
            case EXPIRE -> expire(new MessageExpireParams(clusterId, queueName, nodeId, req, override));
        };
    }

    /** Refuses, before any broker call, what the caller may not do or what could only fail. */
    void requirePossible(UUID clusterId, String queueName, MessageAction action, MessageActionRequest req) {
        requireOffered(clusterId, action);
        requireAllowed(clusterId, queueName, action, req);
        if (action == MessageAction.RETRY) {
            requireOneSelection(req);
            requireDeadLetterQueue(clusterId, queueName);
        }
    }

    /** No selection retries the whole queue, so one that was meant and came out empty or doubled must not read as none. */
    private static void requireOneSelection(MessageActionRequest req) {
        if (req.filter() != null && req.filter().isBlank()) {
            throw new IllegalArgumentException(
                    req.ids().isEmpty()
                            ? "The filter is empty. Send one the messages must match, or leave it out to retry every"
                                    + " message."
                            : "The filter is empty. Leave it out to retry the messages in positions.");
        }
        if (req.byFilter() && !req.ids().isEmpty()) {
            throw new IllegalArgumentException("Send the messages' ids in positions, or a filter, and not both.");
        }
    }

    /** A sentence for an effect over the bulk limit, which is refused unless the request overrides it. */
    @Nullable String overCap(long count, boolean override) {
        long cap = settings.intValue(BrokerSettings.BULK_CAP);
        return count > cap && !override
                ? "More than the bulk limit of " + cap + ", so it is refused unless the request overrides the limit."
                : null;
    }

    /** Refuses a retry of a queue the cluster is known not to keep dead letters in, before any broker call. */
    private void requireDeadLetterQueue(UUID clusterId, String queueName) {
        List<QueueLocation> locations = queueLocator.locate(clusterId, queueName);
        if (locations.isEmpty()) {
            return;
        }
        if (deadLetterQueues.knownNotDeadLetter(
                clusterId, queueName, locations.get(0).address())) {
            throw new ConflictException(
                    MessagesProblems.RETRY_NOT_DEAD_LETTER,
                    "Retry sends dead letters back where they came from, and %s is not a dead-letter queue."
                            .formatted(queueName));
        }
    }

    @Gated("message.move")
    private Attempt<Outcome> move(MessageMoveParams p) {
        return gate.run(Operation.of(p), () -> runOf(p, MessageAction.MOVE));
    }

    @Gated("message.retry")
    private Attempt<Outcome> retry(MessageRetryParams p) {
        return gate.run(Operation.of(p), () -> runOf(p, MessageAction.RETRY));
    }

    @Gated("message.delete")
    private Attempt<Outcome> delete(MessageDeleteParams p) {
        return gate.run(Operation.of(p), () -> runOf(p, MessageAction.DELETE));
    }

    @Gated("message.expire")
    private Attempt<Outcome> expire(MessageExpireParams p) {
        return gate.run(Operation.of(p), () -> runOf(p, MessageAction.EXPIRE));
    }

    private Attempt<Outcome> runOf(MessageActionParams p, MessageAction action) {
        return run(p.clusterId(), p.queue(), p.nodeId(), action, p.request(), false, p.override());
    }

    /**
     * What an action would touch now, read without an audit row or a broker change: the gate estimates with it on
     * every request and again before it runs.
     */
    public Reach reach(UUID clusterId, String queueName, UUID nodeId, MessageAction action, MessageActionRequest req) {
        requireAllowed(clusterId, queueName, action, req);
        ResolvedQueue resolved = resolve(clusterId, queueName, nodeId);
        if (!req.byFilter() && !req.ids().isEmpty()) {
            return new Reach(req.ids().size(), identityOf(clusterId, resolved, queueName));
        }
        return new Reach(
                estimate(clusterId, resolved, queueName, action, req), identityOf(clusterId, resolved, queueName));
    }

    /** What a purge would remove now, read as {@link #reach} reads an action. */
    public Reach reachOfPurge(UUID clusterId, String queueName, UUID nodeId) {
        clusterAccess.requireResource(
                clusterId, ResourceRef.subscription(queueName), MessagePermissions.SUBSCRIPTION_PURGE);
        ResolvedQueue resolved = resolve(clusterId, queueName, nodeId);
        return new Reach(
                messages.count(clusterId, resolved.node().getId(), queueName, null),
                identityOf(clusterId, resolved, queueName));
    }

    /**
     * The queue as the gate pins it: which incarnation of it is on the node, so a queue deleted and created
     * again since the request differs, and a backlog that grew does not.
     */
    private String identityOf(UUID clusterId, ResolvedQueue resolved, String queueName) {
        return messages.identity(clusterId, resolved.node().getId(), queueName);
    }

    private Attempt<Outcome> run(
            UUID clusterId,
            String queueName,
            UUID nodeId,
            MessageAction action,
            MessageActionRequest req,
            boolean dryRun,
            boolean override) {
        ResolvedQueue resolved = resolve(clusterId, queueName, nodeId);
        UUID node = resolved.node().getId();
        RetryScope scope = RetryScope.UNRESTRICTED;
        if (action == MessageAction.RETRY) {
            try {
                scope = requireOriginalAddresses(clusterId, queueName, resolved);
            } catch (BrokerConnectionException e) {
                return new Attempt.Failed<>(e.kind(), e.getMessage());
            }
        }

        AuditEvent event = begin(action.auditName(), queueName, clusterId, node, auditParams(req), dryRun);

        requireMoveTarget(event, action, req);
        boolean retryAll = retriesAll(action, req);

        long cap = settings.intValue(BrokerSettings.BULK_CAP);

        // A by-id dry run needs no broker call at all — the estimate is the id count.
        boolean idBased = !retryAll && !req.byFilter() && !req.ids().isEmpty();
        if (dryRun && idBased) {
            long estimate = req.ids().size();
            audit.succeed(event, estimate);
            return new Attempt.Ok<>(new Outcome.DryRun(estimate, cap, estimate > cap, node));
        }

        try {
            long estimate = estimate(clusterId, resolved, queueName, action, req);
            boolean over = estimate > cap;
            if (dryRun) {
                audit.succeed(event, estimate);
                return new Attempt.Ok<>(new Outcome.DryRun(estimate, cap, over, node));
            }
            if (over && !override) {
                audit.fail(event, overCap(estimate, cap));
                throw new BulkCapExceededException(estimate, cap);
            }

            QueueAction call = new QueueAction(clusterId, resolved, queueName, action, req, scope);
            BulkResult result;
            if (idBased) {
                result = performByIds(call);
            } else if (action == MessageAction.RETRY && req.byFilter()) {
                result = performByIds(matched(call, estimate));
            } else {
                result = perform(call);
            }
            return concluded(event, clusterId, queueName, node, result);
        } catch (ChangeInDoubtException e) {
            return inDoubt(event, clusterId, queueName, node, e);
        } catch (BrokerConnectionException e) {
            audit.fail(event, e.getMessage());
            return new Attempt.Failed<>(e.kind(), e.getMessage());
        } catch (BulkCapExceededException e) {
            throw e;
        } catch (RuntimeException e) {
            // Such as a filter the broker rejected. The row is closed as failed rather than left pending.
            audit.fail(event, e.getMessage());
            throw e;
        }
    }

    /** No selection at all, which for a retry alone means every message of the queue. */
    private static boolean retriesAll(MessageAction action, MessageActionRequest req) {
        return action == MessageAction.RETRY && !req.byFilter() && req.ids().isEmpty();
    }

    /**
     * A retry by filter as a retry of the messages that match now, because each is checked for where it came from. It
     * takes no more than were counted against the cap, whatever has arrived since.
     */
    private QueueAction matched(QueueAction call, long counted) {
        Set<String> ids = messages.idsMatching(
                call.clusterId(),
                call.resolved().node().getId(),
                call.queue(),
                call.req().filter(),
                Math.clamp(counted, 0, Integer.MAX_VALUE));
        MessageActionRequest chosen = new MessageActionRequest(List.copyOf(ids), null, null);
        return new QueueAction(call.clusterId(), call.resolved(), call.queue(), call.action(), chosen, call.scope());
    }

    /** Closes the row of a change that the broker counts itself, and did not confirm: there are no ids to name. */
    private Attempt<Outcome> inDoubt(
            AuditEvent event, UUID clusterId, String queueName, UUID node, ChangeInDoubtException e) {
        audit.inDoubt(event, e.getMessage());
        publishQueuesAfterCommit(clusterId, queueName);
        return new Attempt.Ok<>(new Outcome.InDoubt(e.getMessage(), node));
    }

    private void requireMoveTarget(AuditEvent event, MessageAction action, MessageActionRequest req) {
        if (action == MessageAction.MOVE
                && (req.targetQueue() == null || req.targetQueue().isBlank())) {
            audit.fail(event, "MOVE requires a target queue.");
            throw new IllegalArgumentException("MOVE requires a target queue.");
        }
    }

    private static Map<String, Object> auditParams(MessageActionRequest req) {
        Map<String, Object> params = new HashMap<>();
        if (req.byFilter()) {
            params.put("filter", req.filter());
        } else {
            params.put("ids", req.ids().size());
        }
        if (req.targetQueue() != null) {
            params.put("target", req.targetQueue());
        }
        return params;
    }

    /** Closes the row of an action by what it did, and answers with the ids it did not do or could not confirm. */
    private Attempt<Outcome> concluded(
            AuditEvent event, UUID clusterId, String queueName, UUID node, BulkResult result) {
        publishQueuesAfterCommit(clusterId, queueName);
        long done = result.affected();
        if (!result.partial()) {
            audit.succeed(event, done);
            return new Attempt.Ok<>(new Outcome.Affected(done, node));
        }
        // Reported as partial, never as a plain failure: some messages may already be changed.
        Outcome.Partial partial =
                new Outcome.Partial(done, result.notDone(), result.unconfirmed(), result.error(), node);
        if (partial.unconfirmed().isEmpty()) {
            audit.failPartial(event, done, partial.summary());
        } else {
            audit.inDoubt(event, done, partial.summary(), null);
        }
        return new Attempt.Ok<>(partial);
    }

    // ---- purge (Slice 7) ---------------------------------------------

    /** Purges a queue. A dry run is never gated; a real one passes the approval gate as {@code subscription.purge}. */
    public Attempt<Outcome> purge(UUID clusterId, String queueName, UUID nodeId, boolean dryRun, boolean override) {
        clusterAccess.requireResource(
                clusterId, ResourceRef.subscription(queueName), MessagePermissions.SUBSCRIPTION_PURGE);
        if (dryRun) {
            return runPurge(clusterId, queueName, nodeId, true, override);
        }
        return gatedPurge(new QueuePurgeParams(clusterId, queueName, null, nodeId, override));
    }

    /**
     * Purges a queue of a cluster read as one, by id and over the whole cluster. The estimate is the ready
     * messages, and the bulk cap applies to it as it does to a per-node purge.
     */
    public Attempt<Outcome> purge(UUID clusterId, ResourceId id, boolean dryRun, boolean override) {
        clusterAccess.requireResource(
                clusterId, ResourceRef.subscription(id.name()), MessagePermissions.SUBSCRIPTION_PURGE);
        if (dryRun) {
            return runPurgeWhole(clusterId, id, true, override);
        }
        return gatedPurge(new QueuePurgeParams(clusterId, id.name(), id.format(), null, override));
    }

    /** What purging the queue would remove now, and what its etag holds, read with no audit row or broker change. */
    public Reach reachOfPurge(UUID clusterId, ResourceId id) {
        clusterAccess.requireResource(
                clusterId, ResourceRef.subscription(id.name()), MessagePermissions.SUBSCRIPTION_PURGE);
        try {
            WholeClusterPurge.Estimate estimate = wholeClusterPurge.estimate(clusterId, id);
            return new Reach(
                    estimate.messages(), estimate.etag(), estimate.basis().note(), estimate.unknown());
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    private Attempt<Outcome> runPurgeWhole(UUID clusterId, ResourceId id, boolean dryRun, boolean override) {
        AuditEvent event = begin("PURGE_QUEUE", id.name(), clusterId, null, Map.of("id", id.format()), dryRun);
        try {
            long cap = settings.intValue(BrokerSettings.BULK_CAP);
            WholeClusterPurge.Estimate reach = wholeClusterPurge.estimate(clusterId, id);
            long estimate = reach.messages();
            if (dryRun) {
                audit.succeed(event, estimate);
                return new Attempt.Ok<>(new Outcome.DryRun(estimate, cap, estimate > cap, null, reach.basis()));
            }
            if (estimate > cap && !override) {
                audit.fail(event, overCap(estimate, cap));
                throw new BulkCapExceededException(estimate, cap);
            }
            long removed = wholeClusterPurge.run(clusterId, id, reach);
            audit.succeed(event, removed);
            publishQueuesAfterCommit(clusterId, id.name());
            return new Attempt.Ok<>(new Outcome.Affected(removed, null));
        } catch (ChangeInDoubtException e) {
            return inDoubt(event, clusterId, id.name(), null, e);
        } catch (BrokerException e) {
            RuntimeException translated = BrokerFailures.translate(e);
            audit.fail(event, translated.getMessage());
            if (translated instanceof BrokerConnectionException connection) {
                return new Attempt.Failed<>(connection.kind(), connection.getMessage());
            }
            throw translated;
        } catch (BulkCapExceededException e) {
            throw e;
        } catch (RuntimeException e) {
            audit.fail(event, e.getMessage());
            throw e;
        }
    }

    /**
     * Purges the subscription of a partitioned log: its position moves to the end, which the driver refuses for a
     * group that has members or is rebalancing, naming them (409). The records are not deleted.
     */
    /**
     * How many records purging this subscription would skip, with no audit row. Throws when the driver did not report
     * a count, when the count is zero, or when the group cannot be moved, and nothing is changed.
     */
    public long previewLogSkip(UUID clusterId, ResourceId subscription) {
        clusterAccess.requireResource(
                clusterId,
                ResourceRef.subscription(subscription.path().segments().getFirst()),
                MessagePermissions.SUBSCRIPTION_PURGE);
        return messages.previewLogPurge(clusterId, subscription).records();
    }

    public Attempt<Outcome> purgeLog(UUID clusterId, ResourceId subscription, boolean dryRun) {
        clusterAccess.requireResource(
                clusterId,
                ResourceRef.subscription(subscription.path().segments().getFirst()),
                MessagePermissions.SUBSCRIPTION_PURGE);
        if (dryRun) {
            return runPurgeLog(clusterId, subscription, true);
        }
        return gatedPurgeLog(new LogPurgeParams(clusterId, subscription.format()));
    }

    @Gated("subscription.purge-log")
    private Attempt<Outcome> gatedPurgeLog(LogPurgeParams p) {
        return gate.run(Operation.of(p), () -> runPurgeLog(p.clusterId(), ResourceId.parse(p.subscription()), false));
    }

    /** What purging the subscription would skip and the state it was counted against, for the gate's estimate. */
    public Reach reachOfLogPurge(LogPurgeParams p) {
        BrokerMessages.LogPurge preview = messages.previewLogPurge(p.clusterId(), ResourceId.parse(p.subscription()));
        return new Reach(preview.records(), preview.etag());
    }

    private Attempt<Outcome> runPurgeLog(UUID clusterId, ResourceId subscription, boolean dryRun) {
        AuditEvent event = begin("PURGE_SUBSCRIPTION", subscription.format(), clusterId, null, Map.of(), dryRun);
        try {
            BrokerMessages.LogPurge preview = messages.previewLogPurge(clusterId, subscription);
            if (dryRun) {
                audit.succeed(event, preview.records());
                return new Attempt.Ok<>(new Outcome.LogPurgeDryRun(
                        preview.records(), settings.intValue(BrokerSettings.BULK_CAP), null));
            }
            // The driver counts the partitions it moved; the operator is told the records they skip.
            messages.purgeLog(clusterId, subscription, preview.etag());
            audit.succeed(event, preview.records());
            return new Attempt.Ok<>(new Outcome.LogPurged(preview.records(), null));
        } catch (ChangeInDoubtException e) {
            return inDoubt(event, clusterId, subscription.format(), null, e);
        } catch (RuntimeException e) {
            audit.fail(event, e.getMessage());
            throw e;
        }
    }

    @Gated("subscription.purge")
    private Attempt<Outcome> gatedPurge(QueuePurgeParams p) {
        return gate.run(
                Operation.of(p),
                () -> p.id() == null
                        ? runPurge(p.clusterId(), p.queue(), p.nodeId(), false, p.override())
                        : runPurgeWhole(p.clusterId(), ResourceId.parse(p.id()), false, p.override()));
    }

    private Attempt<Outcome> runPurge(UUID clusterId, String queueName, UUID nodeId, boolean dryRun, boolean override) {
        ResolvedQueue resolved = resolve(clusterId, queueName, nodeId);
        UUID node = resolved.node().getId();
        AuditEvent event = begin("PURGE_QUEUE", queueName, clusterId, node, Map.of(), dryRun);
        try {
            long cap = settings.intValue(BrokerSettings.BULK_CAP);

            if (dryRun) {
                long estimate = messages.count(clusterId, node, queueName, null);
                audit.succeed(event, estimate);
                return new Attempt.Ok<>(new Outcome.DryRun(estimate, cap, estimate > cap, node));
            }

            long estimate = messages.count(clusterId, node, queueName, null);
            if (estimate > cap && !override) {
                audit.fail(event, overCap(estimate, cap));
                throw new BulkCapExceededException(estimate, cap);
            }
            long removed = messages.purge(clusterId, node, queueName);
            audit.succeed(event, removed);
            publishQueuesAfterCommit(clusterId, queueName);
            return new Attempt.Ok<>(new Outcome.Affected(removed, node));
        } catch (ChangeInDoubtException e) {
            return inDoubt(event, clusterId, queueName, node, e);
        } catch (BrokerConnectionException e) {
            audit.fail(event, e.getMessage());
            return new Attempt.Failed<>(e.kind(), e.getMessage());
        } catch (BulkCapExceededException e) {
            throw e;
        } catch (RuntimeException e) {
            // Such as a queue that is gone: the row is closed as failed rather than left pending.
            audit.fail(event, e.getMessage());
            throw e;
        }
    }

    /** What emptying a subscription, or skipping what it has not read, needs. */
    void requirePurge(UUID clusterId, String subscription) {
        clusterAccess.requireResource(
                clusterId, ResourceRef.subscription(subscription), MessagePermissions.SUBSCRIPTION_PURGE);
    }

    /**
     * What the action needs, on every resource it touches, checked before anything is done: the action's
     * permission on the queue, and for a move also {@code message:send} on the address of the queue the
     * messages go to.
     */
    void requireAllowed(UUID clusterId, String queueName, MessageAction action, MessageActionRequest req) {
        List<Requirement> needs = new ArrayList<>();
        needs.add(new Requirement(ResourceRef.subscription(queueName), permissionFor(action)));
        if (action == MessageAction.MOVE
                && req.targetQueue() != null
                && !req.targetQueue().isBlank()) {
            // Messages go into the target queue, so it is read and sent to through the address it is bound to. A
            // queue with no address (ActiveMQ Classic's) is sent to directly, as a send to it is.
            needs.add(new Requirement(ResourceRef.subscription(req.targetQueue()), Permissions.SUBSCRIPTION_READ));
            String targetAddress = addressOf(clusterId, req.targetQueue());
            needs.add(new Requirement(
                    targetAddress == null
                            ? ResourceRef.subscription(req.targetQueue())
                            : ResourceRef.destination(targetAddress),
                    MessagePermissions.MESSAGE_SEND));
        }
        clusterAccess.requireAll(clusterId, needs);
    }

    /**
     * The address the queue is bound to, found on the scrape or the live nodes. A queue no node has is refused
     * as one the caller may not read is, never guessed from its name.
     */
    private @Nullable String addressOf(UUID clusterId, String queueName) {
        clusterAccess.requireVisible(clusterId);
        QueueLocation location = queueLocator.locate(clusterId, queueName).stream()
                .findFirst()
                .orElseThrow(() -> clusterAccess.unreadableAmongSeveral(clusterId));
        return location.address();
    }

    /**
     * A retry sends each message back to the address it came from, so the caller needs
     * {@code message:send} on every address the queue's messages came from, unless they hold it on the
     * whole cluster. It is the queue's whole content that is checked, not only the messages chosen. The
     * addresses checked are returned, for the retry to keep to; a caller who holds it cluster-wide is
     * {@link RetryScope#UNRESTRICTED}.
     */
    private RetryScope requireOriginalAddresses(UUID clusterId, String queueName, ResolvedQueue resolved) {
        if (clusterAccess.holds(clusterId, MessagePermissions.MESSAGE_SEND)) {
            return RetryScope.UNRESTRICTED;
        }
        Map<String, Long> origins = new TreeMap<>(
                messages.countBy(clusterId, resolved.node().getId(), queueName, MessageField.header("origin")));
        origins.keySet().removeIf(o -> o.isBlank() || "null".equals(o));
        clusterAccess.requireAll(
                clusterId,
                origins.keySet().stream()
                        .map(a -> new Requirement(ResourceRef.destination(a), MessagePermissions.MESSAGE_SEND))
                        .toList());
        return new RetryScope(
                true,
                origins.keySet(),
                origins.values().stream().mapToLong(Long::longValue).sum());
    }

    private static String permissionFor(MessageAction action) {
        return switch (action) {
            case MOVE, RETRY -> MessagePermissions.MESSAGE_MOVE;
            case DELETE, EXPIRE -> MessagePermissions.MESSAGE_DELETE;
        };
    }

    // ---- estimate / perform dispatch --------------------------------

    private long estimate(
            UUID clusterId, ResolvedQueue resolved, String queueName, MessageAction action, MessageActionRequest req) {
        UUID node = resolved.node().getId();
        if (retriesAll(action, req)) {
            return messages.count(clusterId, node, queueName, null);
        }
        if (req.byFilter()) {
            return messages.count(clusterId, node, queueName, req.filter());
        }
        return req.ids().size();
    }

    /** A retry-all or a by-filter operation, which the broker counts itself. */
    private BulkResult perform(QueueAction call) {
        MessageActionRequest req = call.req();
        UUID node = call.resolved().node().getId();
        if (retriesAll(call.action(), req)) {
            return call.scope().restricted()
                    ? retryFromCheckedOrigins(call)
                    : result(messages.byFilter(
                            call.clusterId(), node, call.queue(), null, Optional.empty(), new Retry()));
        }
        return switch (call.action()) {
            case MOVE ->
                result(messages.byFilter(
                        call.clusterId(),
                        node,
                        call.queue(),
                        req.filter(),
                        Optional.empty(),
                        new Move(messages.queueId(call.clusterId(), req.targetQueue()))));
            case DELETE ->
                result(messages.byFilter(
                        call.clusterId(), node, call.queue(), req.filter(), Optional.empty(), new Delete()));
            case EXPIRE ->
                new BulkResult(expiry.byFilter(call.clusterId(), node, call.queue(), req.filter()), List.of(), null);
            case RETRY -> throw new IllegalStateException("unreachable");
        };
    }

    /** What the driver says it did. A message it left out makes the action partial, whether or not it says why. */
    private static BulkResult result(BulkOutcome outcome) {
        List<String> notDone =
                outcome.notDone().stream().map(MessageRef::position).toList();
        String why = outcome.notDoneReason().isEmpty() ? "The broker gave no reason." : outcome.notDoneReason();
        return new BulkResult(
                outcome.done(),
                notDone,
                notDone.isEmpty() && outcome.notDoneReason().isEmpty() ? null : why);
    }

    /**
     * A retry sends each message back to the address it came from, which the caller was checked against
     * a moment ago. Retrying the whole queue would also retry what arrived since, so the messages to
     * retry are the ones from the checked addresses: a message from another address is not among them. They are
     * listed first and retried by id, so that the ids of a request the broker did not confirm can be named. A page
     * read while messages leave the queue can pass over some, so fewer listed than were counted is said.
     */
    private BulkResult retryFromCheckedOrigins(QueueAction call) {
        Set<String> ids = new LinkedHashSet<>();
        for (String origin : call.scope().addresses()) {
            ids.addAll(idsFrom(call, origin));
        }
        BulkResult result = performIds(call, List.copyOf(ids), List.of());
        if (ids.size() >= call.scope().messages()) {
            return result;
        }
        return new BulkResult(
                result.affected(),
                result.notDone(),
                result.unconfirmed(),
                result.partial() ? result.error() + "; " + MORE_MAY_REMAIN : MORE_MAY_REMAIN);
    }

    private Set<String> idsFrom(QueueAction call, String origin) {
        return messages.ids(call.clusterId(), call.resolved().node().getId(), call.queue(), originFilter(origin));
    }

    /**
     * The chosen ids that came from one of the addresses given. A message chosen by id that arrived from another
     * address since the check, or that does not say where it came from, is left out: the broker leaves a
     * dead letter with no original address in place and still counts it, so it is never offered to the retry.
     */
    private List<String> fromOrigins(QueueAction call, Set<String> origins, List<String> chosen) {
        Set<String> allowed = new HashSet<>();
        for (String origin : origins) {
            allowed.addAll(idsFrom(call, origin));
        }
        return chosen.stream().filter(allowed::contains).toList();
    }

    private static MessageFilter originFilter(String origin) {
        return MessageFilter.portable("header.origin = '" + origin.replace("'", "''") + "'");
    }

    private BulkResult performByIds(QueueAction call) {
        MessageActionRequest req = call.req();
        List<String> ids = req.ids();
        List<String> skipped = List.of();
        if (call.action() == MessageAction.RETRY) {
            if (ids.isEmpty()) {
                return new BulkResult(0, List.of(), List.of(), null);
            }
            ids = fromOrigins(call, retryOrigins(call), req.ids());
            Set<String> retriable = new HashSet<>(ids);
            skipped = req.ids().stream()
                    .filter(id -> !retriable.contains(id))
                    .distinct()
                    .toList();
        }
        return performIds(call, ids, skipped);
    }

    /** The addresses a retry's messages may come from: the ones the caller was checked against, or all the queue has. */
    private Set<String> retryOrigins(QueueAction call) {
        if (call.scope().restricted()) {
            return call.scope().addresses();
        }
        Set<String> origins = new TreeSet<>(messages.countBy(
                        call.clusterId(), call.resolved().node().getId(), call.queue(), MessageField.header("origin"))
                .keySet());
        origins.removeIf(o -> o.isBlank() || "null".equals(o));
        return origins;
    }

    /** Ids asked for in one call, which is what the drivers send to the broker in one request. */
    private static final int ID_BATCH = 50;

    /** Up to this many reasons are told for the ids that were not done. */
    private static final int REASONS_TOLD = 3;

    /**
     * How long an action by ids goes on starting requests, from its first one: what a retry reads before does not
     * count. Each request has the connection's own time limit, so without this many slow ones would add up.
     */
    Duration idsWithin = Duration.ofSeconds(30);

    /**
     * Acts on the ids one request at a time. A driver given more than one request's worth reports the ids of a request
     * that timed out as not done, with no word that they may have been; alone, that request fails and says so.
     *
     * <p>A request that fails as a whole stops the run, and what was not sent is not done. A message that the broker
     * did not act on does not stop it: the drivers answer alike for one that is gone and one that was refused.
     * A failure before anything was done or left out is thrown.
     *
     * @param skipped the ids left out before the first request, because they do not say where they came from
     */
    private BulkResult performIds(QueueAction call, List<String> chosen, List<String> skipped) {
        long started = System.nanoTime();
        List<String> ids = inOrder(chosen);
        long affected = 0;
        List<String> notDone = new ArrayList<>(skipped);
        List<String> unconfirmed = List.of();
        Set<String> reasons = new LinkedHashSet<>();
        if (!skipped.isEmpty()) {
            reasons.add(NO_ORIGIN_REASON);
        }
        String stopped = null;
        for (int from = 0; from < ids.size() && stopped == null; from += ID_BATCH) {
            List<String> batch = ids.subList(from, Math.min(ids.size(), from + ID_BATCH));
            List<String> later = ids.subList(from + batch.size(), ids.size());
            if (from > 0 && System.nanoTime() - started >= idsWithin.toNanos()) {
                stopped = "This took longer than " + idsWithin.toSeconds() + " seconds, so the rest was not started.";
                notDone.addAll(batch);
                notDone.addAll(later);
                break;
            }
            try {
                BulkResult result = performBatch(call, batch);
                affected += result.affected();
                notDone.addAll(result.notDone());
                if (result.partial()) {
                    reasons.add(result.error());
                }
            } catch (ChangeInDoubtException e) {
                unconfirmed = batch;
                notDone.addAll(later);
                stopped = e.getMessage();
            } catch (RuntimeException e) {
                if (affected == 0 && notDone.isEmpty()) {
                    throw e;
                }
                notDone.addAll(batch);
                notDone.addAll(later);
                stopped =
                        Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
            }
        }
        return new BulkResult(affected, notDone, unconfirmed, why(stopped, reasons));
    }

    /** What stopped the run, then why single messages were not done; null when all were. */
    private static @Nullable String why(@Nullable String stopped, Set<String> reasons) {
        List<String> told = new ArrayList<>();
        if (stopped != null) {
            told.add(stopped);
        }
        reasons.stream().limit(REASONS_TOLD).forEach(told::add);
        if (reasons.size() > REASONS_TOLD) {
            told.add("and " + Counts.of((long) reasons.size() - REASONS_TOLD, "more reason", "more reasons"));
        }
        return told.isEmpty() ? null : String.join("; ", told);
    }

    /**
     * Each id once, numbers ascending. Artemis numbers its messages as they are sent, and its driver sorts the ids of a
     * request the same way, so there a selection moved in more than one request keeps its order. No other system
     * promises an order: the SDK takes the ids of a request as a set. An id that is not a number goes first and otherwise stays where it was, so a
     * system that numbers its messages refuses it before anything is done.
     */
    private static List<String> inOrder(List<String> ids) {
        return ids.stream()
                .distinct()
                .sorted(Comparator.comparing(
                        MessageService::numberOrNull, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    private static @Nullable Long numberOrNull(String id) {
        try {
            return Long.valueOf(id.trim());
        } catch (NumberFormatException _) {
            return null;
        }
    }

    private BulkResult performBatch(QueueAction call, List<String> ids) {
        MessageActionRequest req = call.req();
        UUID node = call.resolved().node().getId();
        if (call.action() == MessageAction.EXPIRE) {
            return expiry.byIds(call.clusterId(), node, call.queue(), ids);
        }
        io.github.sudoitir.openbroker.messaging.MessageAction act =
                switch (call.action()) {
                    case MOVE -> new Move(messages.queueId(call.clusterId(), req.targetQueue()));
                    case RETRY -> new Retry();
                    case DELETE -> new Delete();
                    case EXPIRE -> throw new IllegalStateException("unreachable");
                };
        return result(messages.byIds(call.clusterId(), node, call.queue(), ids, act));
    }

    private static final String NO_ORIGIN_REASON =
            "this message does not say where it came from, so it cannot be retried; move it instead";

    private static final String MORE_MAY_REMAIN = "the queue changed while it was read, so more messages may remain";

    /**
     * A retry's reach: the addresses it was checked against and how many messages were counted from them, or none when
     * {@code message:send} is cluster-wide.
     */
    private record RetryScope(boolean restricted, Set<String> addresses, long messages) {
        static final RetryScope UNRESTRICTED = new RetryScope(false, Set.of(), 0);
    }

    /** One message action, ready to run against a resolved queue. */
    private record QueueAction(
            UUID clusterId,
            ResolvedQueue resolved,
            String queue,
            MessageAction action,
            MessageActionRequest req,
            RetryScope scope) {}

    // ---- resolution + plumbing ------------------------------------

    private AuditEvent begin(
            String action, String queueName, UUID clusterId, UUID node, Map<String, ?> params, boolean dryRun) {
        Actor actor = actorResolver.resolve();
        return audit.begin(actor, action, "SUBSCRIPTION", queueName, clusterId, node, params, dryRun);
    }

    /** Tells the subscribers who read the queue that it changed, once the transaction commits. */
    private void publishQueuesAfterCommit(UUID clusterId, String queueName) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sseHub.publishAbout(clusterId, "subscriptions", List.of(queueName), List.of());
                }
            });
        } else {
            sseHub.publishAbout(clusterId, "subscriptions", List.of(queueName), List.of());
        }
    }

    ResolvedQueue resolve(UUID clusterId, String queueName, UUID nodeId) {
        List<QueueLocation> locations = queueLocator.locate(clusterId, queueName);
        if (locations.isEmpty()) {
            throw new NotFoundException("queue", queueName);
        }
        QueueLocation any = locations.get(0);

        Map<UUID, ClusterNode> byId = brokerNodes.nodes(clusterId).stream()
                .collect(Collectors.toMap(ClusterNode::getId, Function.identity()));
        // Every live node of a cluster holds its own copy of the queue, so "the live node" is
        // not one node. Unasked, open the copy holding the most messages: the first live node
        // listed can hold none of them, and the view then reads as an empty queue.
        List<ClusterNode> candidates = locations.stream()
                .sorted(Comparator.comparingLong(QueueLocation::messageCount).reversed())
                .map(l -> byId.get(l.nodeId()))
                .filter(n -> n != null && n.getManagementUrl() != null)
                .toList();
        if (candidates.isEmpty()) {
            throw new BrokerConnectionException(
                    BrokerConnectionException.Kind.UNREACHABLE, "No manageable node holds queue '" + queueName + "'.");
        }

        ClusterNode chosen;
        if (nodeId != null) {
            chosen = candidates.stream()
                    .filter(n -> n.getId().equals(nodeId))
                    .findFirst()
                    .orElseThrow(() -> new NotFoundException("node", nodeId));
        } else {
            chosen = candidates.stream()
                    .filter(n -> Boolean.TRUE.equals(n.getActive()))
                    .findFirst()
                    .orElse(candidates.get(0));
        }
        return new ResolvedQueue(chosen, any.address(), any.routingType());
    }

    /**
     * The broker's message in the policy's neutral shape: its identifying headers and every property.
     * Shared with the SQL console, which governs the same messages.
     */
    /**
     * A log record in the policy's shape: the record's key joins the headers under the name {@code key}, so a rule
     * that classifies it masks it like a header, in every view of the record.
     */
    public static MessageContent content(BrowsedMessage m, String key) {
        MessageContent base = content(m);
        if (key == null) {
            return base;
        }
        Map<String, String> headers = new HashMap<>(base.headers());
        headers.put(KEY_HEADER, key);
        return new MessageContent(
                headers,
                base.properties(),
                base.body(),
                base.base64(),
                base.contentType(),
                base.decoded(),
                base.decodedKey());
    }

    /** The key as the caller may see it: its marker when a rule masks it, and text then, whatever it was. */
    static String shownKey(GovernedMessage g, String key) {
        return key == null ? null : g.headers().getOrDefault(KEY_HEADER, key);
    }

    static String shownKeyEncoding(GovernedMessage g, String key, BodyEncoding keyEncoding) {
        if (key == null || keyEncoding == null) {
            return null;
        }
        return key.equals(shownKey(g, key)) ? keyEncoding.name() : BodyEncoding.TEXT.name();
    }

    public static MessageContent content(BrowsedMessage m) {
        Map<String, String> headers = new HashMap<>();
        headers.put(CORRELATION_ID, m.correlationId());
        headers.put(GROUP_ID, m.groupId());
        headers.put("userId", m.userId());
        headers.put("replyTo", m.replyTo());
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.putAll(m.stringProperties());
        properties.putAll(m.intProperties());
        properties.putAll(m.longProperties());
        properties.putAll(m.doubleProperties());
        properties.putAll(m.booleanProperties());
        return new MessageContent(
                headers,
                properties,
                m.body(),
                m.bodyEncoding() == BodyEncoding.BASE64,
                m.contentType(),
                m.decoded(),
                m.decodedKey());
    }

    static MessageSummaryView toSummary(
            BrowsedMessage m,
            GovernedMessage g,
            boolean tombstone,
            String key,
            BodyEncoding keyEncoding,
            Integer partition) {
        String body = g.body();
        // A queue message has a type, a priority, durability and an expiry; a record of a log has none of them.
        boolean log = partition != null;
        return new MessageSummaryView(
                String.valueOf(m.messageId()),
                log ? null : Integer.valueOf(m.type()),
                log ? null : Boolean.valueOf(m.durable()),
                log ? null : Integer.valueOf(m.priority()),
                producedAt(m),
                log ? null : Long.valueOf(m.expiration()),
                m.size(),
                g.headers().get(GROUP_ID),
                g.headers().get(CORRELATION_ID),
                preview(body),
                m.bodyTruncated() || (body != null && body.length() > PREVIEW_CHARS),
                partition == null ? m.propertyCount() : 0,
                GovernanceViews.redactions(g),
                tombstone,
                shownKey(g, key),
                shownKeyEncoding(g, key, keyEncoding),
                partition,
                partition == null ? 0 : headersOf(m, g).size(),
                partition == null ? null : headersOf(m, g),
                partition == null ? null : g.decoded(),
                partition == null ? null : g.decodedKey());
    }

    /** A log record's headers: the governed properties the driver did not write, with whether a rule masked each. */
    static List<HeaderView> headersOf(BrowsedMessage m, GovernedMessage g) {
        return BrowsedMessages.headers(m, g.properties()).stream()
                .map(h -> {
                    boolean masked = g.redactions().stream()
                            .anyMatch(r -> r.location() == Location.PROPERTY
                                    && h.name().equals(r.path())
                                    && !r.clear());
                    return new HeaderView(
                            h.name(),
                            h.value(),
                            masked ? BodyEncoding.TEXT.name() : h.encoding().name(),
                            masked);
                })
                .toList();
    }

    /** When the producer stamped the message, or null: a message with no time is not one from 1970. */
    private static Long producedAt(BrowsedMessage m) {
        return m.timestamp() > 0 ? m.timestamp() : null;
    }

    private static String preview(String body) {
        if (body == null || body.length() <= PREVIEW_CHARS) {
            return body;
        }
        return body.substring(0, PREVIEW_CHARS);
    }

    private static MessageDetailView toDetail(BrowsedMessage m, GovernedMessage g, UUID node) {
        return toDetail(m, g, node, false, null, null, false);
    }

    private static MessageDetailView toDetail(
            BrowsedMessage m,
            GovernedMessage g,
            UUID node,
            boolean tombstone,
            String key,
            BodyEncoding keyEncoding,
            boolean log) {
        // A masked value is a marker string whatever its original type, so it is listed with the strings.
        Map<String, String> strings = new LinkedHashMap<>();
        Map<String, Long> ints = new LinkedHashMap<>();
        Map<String, Long> longs = new LinkedHashMap<>();
        Map<String, Double> doubles = new LinkedHashMap<>();
        Map<String, Boolean> booleans = new LinkedHashMap<>();
        // A log record's headers are listed on their own, so the typed maps stay for a queue's properties.
        g.properties().forEach((name, value) -> {
            if (log) {
                return;
            }
            switch (value) {
                case Long l when m.intProperties().containsKey(name) -> ints.put(name, l);
                case Long l when m.longProperties().containsKey(name) -> longs.put(name, l);
                case Double d -> doubles.put(name, d);
                case Boolean b -> booleans.put(name, b);
                case null, default -> strings.put(name, String.valueOf(value));
            }
        });
        return new MessageDetailView(
                String.valueOf(m.messageId()),
                log ? null : Integer.valueOf(m.type()),
                log ? null : Boolean.valueOf(m.durable()),
                log ? null : Integer.valueOf(m.priority()),
                producedAt(m),
                log ? null : Long.valueOf(m.expiration()),
                m.size(),
                g.headers().get(GROUP_ID),
                g.headers().get(CORRELATION_ID),
                g.headers().get("userId"),
                g.headers().get("replyTo"),
                g.body(),
                m.bodyEncoding().name(),
                m.bodyCompression().apiName(),
                m.contentType(),
                m.bodyTruncated(),
                m.observedLimitBytes(),
                node,
                strings,
                ints,
                longs,
                doubles,
                booleans,
                m.binaryProperties().stream()
                        .filter(strings::containsKey)
                        .sorted()
                        .toList(),
                GovernanceViews.redactions(g),
                GovernanceViews.withheld(g),
                tombstone,
                shownKey(g, key),
                shownKeyEncoding(g, key, keyEncoding),
                g.decoded(),
                g.decodedKey(),
                log ? headersOf(m, g) : List.of());
    }
}
