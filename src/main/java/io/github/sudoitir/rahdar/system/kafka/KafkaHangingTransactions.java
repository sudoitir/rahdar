package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.operation.Operation.Resolve;
import io.github.sudoitir.openbroker.operation.Preview;
import io.github.sudoitir.openbroker.operation.Resolution;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.kafka.KafkaAdminReads.TransactionSight;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.HangingAbortPreview;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.HangingTransaction;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.HangingVerdict;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Hanging transactions (KIP-664, ADR-0216): open on a partition, past the longest a transaction may last and unknown to
 * the coordinator, which aborts the ones it knows within seconds. One holds the partition's last stable offset back for
 * ever, so a read-committed consumer stalls behind it. They are found on demand, for the cluster or one topic, because
 * finding them reads every partition in scope; they are never on a watch or a screen's refresh.
 *
 * <p>Kafka does not name the transactions the account may not describe, nor those of a coordinator that is away, so a
 * running transaction whose records carry old timestamps, such as a replay, can be reported as hanging. Aborting it
 * loses its records while the producer's commit still succeeds. Unless the account is known to see every transaction,
 * such a row says that it may be running, and is not aborted.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KafkaHangingTransactions {

    /** The SDK's kind of a hanging transaction, with its attributes (OpenBroker 0.6.2). */
    static final KindId KIND = KindId.of("kafka.hanging-transaction");

    private static final String PRODUCER_EPOCH = "kafka.producer_epoch";
    private static final String START_OFFSET = "kafka.transaction_start_offset";
    private static final String HELD_BACK = "kafka.records_held_back";
    private static final String AGE_MS = "kafka.hanging_age_ms";

    private final BrokerGateway gateway;
    private final ClusterAccessGuard access;
    private final KafkaAdminReads admin;

    /** The hanging transactions of the cluster, or of one topic, a page at a time. */
    public CursorPage<HangingTransaction> find(UUID clusterId, String topic, String cursor, Integer size) {
        int pageSize = CursorPage.size(size);
        access.requireCluster(clusterId, KafkaModule.TRANSACTION_READ);
        ResourceQuery query = ResourceQuery.of(KIND).limit(pageSize);
        if (topic != null && !topic.isBlank()) {
            query = query.where(Map.of("topic", topic));
        }
        if (cursor != null && !cursor.isBlank()) {
            query = query.continueFrom(cursor);
        }
        ResourcePage page = KafkaGroups.read(gateway.cluster(clusterId), query);
        TransactionSight sight = page.items().isEmpty() ? null : sight(clusterId);
        return CursorPage.of(
                page.items().stream().map(r -> row(r, sight)).toList(),
                pageSize,
                page.continueToken().orElse(null));
    }

    /** What can be said of the transactions found; a question that fails is no proof that the account sees them all. */
    private TransactionSight sight(UUID clusterId) {
        try {
            return admin.transactionSight(clusterId);
        } catch (RuntimeException e) {
            log.warn("Could not tell whether the account sees every transaction of {}", clusterId, e);
            return new TransactionSight(
                    HangingVerdict.NOT_CHECKED,
                    "The cluster did not say whether its account sees every transaction. Find again.");
        }
    }

    /**
     * What aborting one would do, and the state key it pins. Refused where the transaction may still be running; every
     * abort reads this right before it acts, a replayed one too. A question that fails fails the abort with its cause.
     */
    public HangingAbortPreview abortPreview(UUID clusterId, String topic, int partition, long producerId) {
        access.requireCluster(clusterId, KafkaModule.TRANSACTION_ABORT);
        Preview preview = KafkaFailures.call(() -> gateway.cluster(clusterId)
                .operations()
                .preview(id(topic, partition, producerId), new Resolve(Resolution.ROLLBACK), Scope.whole()));
        TransactionSight sight = admin.transactionSight(clusterId);
        if (sight.verdict() != HangingVerdict.HANGING) {
            throw new ConflictException(
                    KafkaProblems.TRANSACTION_MAY_BE_RUNNING,
                    "The transaction of producer " + producerId + " on " + topic + "-" + partition
                            + " may still be running, so it was not aborted. " + sight.reason());
        }
        long held =
                switch (preview.estimate().count()) {
                    case Count.Exact(var n) -> n;
                    case Count.Estimate(var n) -> n;
                    case Count.Unavailable(var _) -> 0L;
                };
        return new HangingAbortPreview(
                topic,
                partition,
                producerId,
                "Aborting rolls the transaction back on " + topic + "-" + partition + " and releases " + held
                        + " record(s) it holds back. The producer " + producerId
                        + " is fenced: its next write fails and it must restart.",
                held,
                preview.etag());
    }

    static ResourceId id(String topic, int partition, long producerId) {
        return new ResourceId(KIND, ResourcePath.of(topic, String.valueOf(partition), String.valueOf(producerId)));
    }

    private static HangingTransaction row(Resource r, TransactionSight sight) {
        List<String> path = r.id().path().segments();
        return new HangingTransaction(
                r.id().format(),
                path.get(0),
                Integer.parseInt(path.get(1)),
                Long.parseLong(path.get(2)),
                number(r, PRODUCER_EPOCH),
                number(r, START_OFFSET),
                number(r, HELD_BACK),
                number(r, AGE_MS),
                sight.verdict(),
                sight.reason());
    }

    private static Long number(Resource r, String attribute) {
        return r.attributes().raw(attribute).map(v -> ((Number) v).longValue()).orElse(null);
    }
}
