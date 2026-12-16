package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.messaging.BulkOutcome;
import io.github.sudoitir.openbroker.messaging.MessageAction;
import io.github.sudoitir.openbroker.messaging.MessageFilter;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.operation.Operation;
import io.github.sudoitir.rahdar.platform.broker.BrokerFailures;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BulkResult;
import io.github.sudoitir.rahdar.platform.broker.RahdarNames;
import io.github.sudoitir.rahdar.platform.broker.TransferStaging;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * ActiveMQ Classic's side of a cross-broker move: the staging queue is a Rahdar-owned queue on the source cluster, and a
 * selection is taken into it by moving messages by id, in bounded batches, through the driver. Classic's
 * move-matching takes no maximum and cannot be bounded, so a selection by filter is read as ids first (frozen at
 * {@code t0} with a {@code JMSTimestamp} bound) and only then moved. The driver reaches whichever node of the pair
 * serves, so the node a call names only says which cluster's pair it is.
 */
@Component
@RequiredArgsConstructor
class ActiveMqTransferStaging implements TransferStaging {

    /** Ids in one move call: a bounded batch, so a failure part-way leaves a known remainder. */
    static final int BATCH = 200;

    private static final int PAGE = 200;

    /** What a run says when it cannot count the messages a selector left on the source. */
    static final String UNKNOWN_REMAINDER =
            "ActiveMQ Classic examines only the messages it can page into memory when it"
                    + " moves by a selector, so messages that match may remain on the source queue, and how many is not known."
                    + " Raise maxPageSize or memoryLimit in the queue's destination policy, or move without a filter.";

    private final BrokerGateway gateway;
    private final BrokerMessages messages;

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    /** Creates the run's staging queue, or leaves it as it is: the driver's create is idempotent. */
    @Override
    public void create(UUID clusterId, UUID nodeId, UUID runId) {
        ResourceId queue = messages.queueId(clusterId, RahdarNames.stagingQueue(runId));
        try {
            gateway.cluster(clusterId)
                    .operations()
                    .execute(queue, new Operation.Create(Attributes.empty()), scope(nodeId))
                    .orThrow();
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    @Override
    public boolean destroyIfEmpty(UUID clusterId, UUID nodeId, String stagingQueue) {
        requireStaging(stagingQueue);
        if (stagedCount(clusterId, nodeId, stagingQueue) > 0) {
            return false;
        }
        ResourceId queue = messages.queueId(clusterId, stagingQueue);
        try {
            gateway.cluster(clusterId)
                    .operations()
                    .execute(queue, new Operation.Delete(true, false), scope(nodeId))
                    .orThrow();
            return true;
        } catch (BrokerException e) {
            // A message arrived after the count: the broker refuses to delete a queue that is not empty.
            if (ErrorReasons.NOT_EMPTY.equals(e.reason())) {
                return false;
            }
            throw BrokerFailures.translate(e);
        }
    }

    @Override
    public List<String> list(UUID clusterId, UUID nodeId) {
        try {
            ClusterConnection connection = gateway.cluster(clusterId);
            List<String> names = new ArrayList<>();
            Optional<String> next = Optional.empty();
            do {
                ResourceQuery query = ResourceQuery.of(ActiveMqKinds.QUEUE)
                        .named(RahdarNames.TRANSFER_PREFIX + "*")
                        .in(scope(nodeId))
                        .limit(PAGE);
                ResourcePage page = connection
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                for (Resource queue : page.items()) {
                    if (queue.id().name().startsWith(RahdarNames.TRANSFER_PREFIX)) {
                        names.add(queue.id().name());
                    }
                }
                next = page.continueToken();
            } while (next.isPresent());
            return names.stream().distinct().sorted().toList();
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    /** A staging queue the broker does not hold yet holds nothing. */
    @Override
    public long stagedCount(UUID clusterId, UUID nodeId, String stagingQueue) {
        return exists(clusterId, nodeId, stagingQueue) ? messages.count(clusterId, nodeId, stagingQueue, null) : 0;
    }

    @Override
    public List<String> stagedIds(UUID clusterId, UUID nodeId, String stagingQueue) {
        return exists(clusterId, nodeId, stagingQueue)
                ? List.copyOf(messages.ids(clusterId, nodeId, stagingQueue, Optional.empty(), Integer.MAX_VALUE))
                : List.of();
    }

    @Override
    public BulkResult moveStagedIds(
            UUID clusterId, UUID nodeId, String stagingQueue, List<String> ids, String toQueue) {
        return moveInBatches(clusterId, nodeId, stagingQueue, ids, toQueue);
    }

    /** Classic's move-matching takes no maximum, so the first {@code max} staged ids are read and moved by id. */
    @Override
    public long moveStaged(UUID clusterId, UUID nodeId, String stagingQueue, int max, String toQueue) {
        if (!exists(clusterId, nodeId, stagingQueue)) {
            return 0;
        }
        List<String> ids = List.copyOf(messages.ids(clusterId, nodeId, stagingQueue, Optional.empty(), max));
        return moveInBatches(clusterId, nodeId, stagingQueue, ids, toQueue).affected();
    }

    @Override
    public BulkResult moveIds(UUID clusterId, UUID nodeId, TransferSource from, List<String> ids, String toQueue) {
        return moveInBatches(clusterId, nodeId, from.name(), ids, toQueue);
    }

    /**
     * Moves every message the frozen selector matches, whatever {@code max} says: Classic's move-matching takes no
     * maximum, and it examines only the messages it can page into memory, so a call can leave matches that sit behind
     * non-matching ones. The call is therefore repeated until one moves nothing, because the pages the moved matches
     * freed are then examined again. A call that moves nothing is the end of the selection as far as the broker can see.
     */
    @Override
    public long moveSelected(
            UUID clusterId, UUID nodeId, TransferSource from, String filter, Instant t0, int max, String toQueue) {
        MessageFilter frozen = frozen(clusterId, filter, t0).orElseThrow();
        MessageAction.Move move = new MessageAction.Move(messages.queueId(clusterId, toQueue));
        long total = 0;
        long moved;
        do {
            moved = messages.byFilter(clusterId, nodeId, from.name(), frozen, move)
                    .done();
            total += moved;
        } while (moved > 0);
        return total;
    }

    @Override
    public boolean movesWholeSelection() {
        return true;
    }

    /** How many messages the frozen selector matches: exact, or a failure when the browse cannot count that far. */
    @Override
    public long countSelected(UUID clusterId, UUID nodeId, TransferSource from, String filter, Instant t0) {
        return messages.count(clusterId, nodeId, from.name(), frozenExpression(filter, t0));
    }

    /**
     * What the source still holds of the selection. Exact when the broker counts the selector; otherwise zero only when
     * the queue itself is empty, and unknown when it is not, because a selector past the browse window cannot be
     * counted. A broker that fails to answer is a failure, never an unknown.
     */
    @Override
    public OptionalLong remainingSelected(UUID clusterId, UUID nodeId, TransferSource from, String filter, Instant t0) {
        OptionalLong matching = messages.countIfExact(clusterId, nodeId, from.name(), frozenExpression(filter, t0));
        if (matching.isPresent()) {
            return matching;
        }
        return messages.count(clusterId, nodeId, from.name(), null) == 0 ? OptionalLong.of(0) : OptionalLong.empty();
    }

    @Override
    public String unknownRemainderReason() {
        return UNKNOWN_REMAINDER;
    }

    /**
     * Whether the text reads as one whole selector: its quotes are closed and its parentheses balance, so wrapping it
     * in parentheses to bound it by time cannot let part of it escape.
     */
    @Override
    public boolean isCompleteFilter(String filter) {
        if (filter == null || filter.isBlank()) {
            return false;
        }
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < filter.length(); i++) {
            char c = filter.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && c == '(') {
                depth++;
            } else if (!quoted && c == ')' && --depth < 0) {
                return false;
            }
        }
        return !quoted && depth == 0;
    }

    // ---- moving by id -----------------------------------------------------------------------------------------

    /**
     * Moves the ids in bounded batches. A batch the broker could not take names the ids it did not act on; when a later
     * batch fails outright, everything not yet acted on is named with the reason, so the caller never reports a failure
     * for what already moved. A failure of the first batch is thrown, as nothing was done.
     */
    private BulkResult moveInBatches(UUID clusterId, UUID nodeId, String from, List<String> ids, String toQueue) {
        MessageAction.Move move = new MessageAction.Move(messages.queueId(clusterId, toQueue));
        long affected = 0;
        List<String> notDone = new ArrayList<>();
        for (int at = 0; at < ids.size(); at += BATCH) {
            List<String> batch = ids.subList(at, Math.min(ids.size(), at + BATCH));
            BulkOutcome outcome;
            try {
                outcome = messages.byIds(clusterId, nodeId, from, batch, move);
            } catch (RuntimeException e) {
                if (at == 0) {
                    throw e;
                }
                notDone.addAll(ids.subList(at, ids.size()));
                return new BulkResult(affected, notDone, e.getMessage());
            }
            affected += outcome.done();
            outcome.notDone().stream().map(MessageRef::position).forEach(notDone::add);
        }
        return new BulkResult(affected, notDone, null);
    }

    // ---- the selection, frozen ----------------------------------------------------------------------------------

    /** The filter as it read at {@code t0}: the operator's selector, bounded to what was produced by then. */
    static String frozenExpression(String filter, Instant t0) {
        String bound = "JMSTimestamp <= " + t0.toEpochMilli();
        return filter == null || filter.isBlank() ? bound : "(" + filter + ") AND " + bound;
    }

    private Optional<MessageFilter> frozen(UUID clusterId, String filter, Instant t0) {
        return BrokerMessages.filter(gateway.cluster(clusterId), frozenExpression(filter, t0));
    }

    // ---- the staging queue --------------------------------------------------------------------------------------

    private boolean exists(UUID clusterId, UUID nodeId, String queue) {
        try {
            ResourceQuery query =
                    ResourceQuery.of(ActiveMqKinds.QUEUE).named(queue).in(scope(nodeId));
            return gateway.cluster(clusterId).resources().read(query).orThrow().items().stream()
                    .anyMatch(r -> r.id().name().equals(queue));
        } catch (BrokerException e) {
            throw BrokerFailures.translate(e);
        }
    }

    private static Scope scope(UUID nodeId) {
        return Scope.node(BrokerGateway.idOf(nodeId));
    }

    private static void requireStaging(String queue) {
        if (queue == null || !queue.startsWith(RahdarNames.TRANSFER_PREFIX)) {
            throw new IllegalArgumentException(queue + " is not a staging queue.");
        }
    }
}
