package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionEntity;
import io.github.sudoitir.rahdar.platform.broker.MessageTaps;
import io.github.sudoitir.rahdar.platform.broker.RahdarNames;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The addresses a capture subscription covers — the one answer the reconciler, the loss
 * measurement, the footprint, deletion and retention all use.
 *
 * <p>Captured rows are stored under the address they were routed to (ADR-0062 D2), not under
 * the names of the queues bound to it. Matching them by queue name made every multicast
 * address, and every queue named differently from its address, invisible to footprint,
 * deletion and retention, and counted every message on it as lost.
 *
 * <p>Rahdar's own capture addresses are never covered (ADR-0079): a pattern that would match
 * them would tap the taps and grow the broker's objects on every pass.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CaptureAddresses {

    private final QueryPlanner planner;
    private final SqlQueryParser parser;
    private final QueueSnapshots snapshots;
    private final LogTargets logs;
    private final SystemExtensions extensions;

    /**
     * Resolved through the same planner an operator's own query uses, so "which queues does
     * this pattern mean" has exactly one answer in the product. One address however many queues
     * are bound to it: a divert copies at address routing (D3).
     */
    public Set<String> of(UUID clusterId, MessageIndexSubscriptionEntity subscription) {
        return targets(clusterId, subscription).stream()
                .map(CaptureAddresses::addressOf)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** The queues the pattern matches, Rahdar's own capture objects left out; empty when it does not resolve. */
    public List<QueryPlan.Target> targets(UUID clusterId, MessageIndexSubscriptionEntity subscription) {
        if (logs.applies(clusterId)
                && extensions.forCluster(clusterId, MessageTaps.class).isPresent()) {
            return queueTargets(clusterId, subscription);
        }
        QueryPlan plan;
        try {
            plan = planner.plan(
                    clusterId, parser.parse("SELECT * FROM broker.\"" + subscription.getSubscriptionPattern() + '"'));
        } catch (RuntimeException e) {
            log.debug(
                    "Capture pattern '{}' could not be resolved: {}",
                    subscription.getSubscriptionPattern(),
                    e.getMessage());
            return List.of();
        }
        return plan.targets().stream()
                .filter(t -> !isCaptureObject(addressOf(t)))
                .toList();
    }

    /**
     * The queues of a cluster read as one that a pattern names, from the last scrape: a search of such a cluster reads
     * logs and cannot name a queue that only capture can read. A queue is named by its path, or by its own name.
     */
    private List<QueryPlan.Target> queueTargets(UUID clusterId, MessageIndexSubscriptionEntity subscription) {
        String pattern = subscription.getSubscriptionPattern();
        Instant now = Instant.now();
        return snapshots.forCluster(clusterId).stream()
                .filter(row -> row.kind() == null || !row.kind().endsWith(".stream"))
                .filter(row -> QueueNamePattern.matches(pattern, row.queueName())
                        || QueueNamePattern.matches(pattern, ownName(row.queueName())))
                .filter(row -> !isCaptureObject(row.queueName()))
                .collect(Collectors.toMap(QueueSnapshot::queueName, row -> row, (a, b) -> a, LinkedHashMap::new))
                .values()
                .stream()
                .map(row -> new QueryPlan.Target(
                        row.nodeId(), "", row.queueName(), null, row.routingType(), row.messageCount(), now, true))
                .toList();
    }

    private static String ownName(String queueName) {
        return queueName.substring(queueName.lastIndexOf('/') + 1);
    }

    /** The address a target's messages are routed to, and so captured under. */
    public static String addressOf(QueryPlan.Target target) {
        return target.destination() == null ? target.subscription() : target.destination();
    }

    /** Whether a name belongs to Rahdar's own capture objects, which no capture may cover. */
    public static boolean isCaptureObject(String name) {
        // A plugin's tap is Rahdar's own object too, and a capture of it would copy a copy. A namespaced queue is
        // named by its path, with the namespace first.
        return RahdarNames.isRahdarTap(name)
                || (name != null && RahdarNames.isRahdarTap(name.substring(name.lastIndexOf('/') + 1)));
    }
}
