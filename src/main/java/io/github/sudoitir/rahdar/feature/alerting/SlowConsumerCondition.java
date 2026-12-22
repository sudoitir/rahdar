package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates;
import io.github.sudoitir.rahdar.platform.scrape.CurrentRates.Reading;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.SubjectRate;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Rahdar's own slow-consumer derivation (ADR-0044) — the fallback for brokers where
 * native {@code slow-consumer-threshold} detection is not configured. The broker's
 * own slow-consumer notification is the truth source when it is.
 *
 * <p>The definition that matters is a triple, not a rate: <b>consumers attached,
 * backlog present, acknowledgements near zero</b>. A plain {@code openbroker.acknowledged}
 * rate rule pages on every quiet queue at 3am; a queue with no consumers is not a
 * slow consumer, and a queue with no backlog and a zero ack rate is simply idle.
 * A <b>paused</b> queue satisfies all three and is operationally expected, so it is
 * excluded rather than left to fire (the broker reports {@code paused} on every
 * {@code listQueues} row, so this costs no extra call).
 *
 * <p>The rate comes from {@link CurrentRates}, so a broker restart cannot produce a firing, and it is each node's own:
 * a rule scoped to a node compares that node's acknowledgements with that node's consumers. A subject whose rate or
 * backlog cannot be told is unknown, which keeps a firing that may still be true.
 *
 * <p><b>Known limitation, stated in the UI rather than papered over:</b>
 * {@code listAllConsumersAsJSON} carries no per-consumer acknowledgement counter, so
 * this resolves to {@code (node, queue)} and never to an individual consumer.
 * Attribution to a named consumer comes only from the broker's own notification.
 */
@Component
@Order(20)
@RequiredArgsConstructor
public class SlowConsumerCondition implements AlertCondition {

    /** The derived metric's name. Free text in {@code alert_rule.metric} — no migration. */
    public static final String METRIC = "ackRatePerConsumer";

    private static final String ACK_METRIC = MetricKeys.ACKNOWLEDGED.name();

    private final QueueSnapshots snapshots;
    private final CurrentRates rates;
    private final ClusterKinds kinds;
    private final ObjectMapper mapper;

    @Override
    public boolean supports(AlertRuleSpec rule) {
        return rule.thresholdRule() && METRIC.equals(rule.metric());
    }

    @Override
    public Evaluation evaluate(UUID clusterId, AlertRuleSpec rule) {
        // Consumers of a log acknowledge in steps, so between two of them the healthiest one looks slow.
        if (!supports(rule) || kinds.sharesLogs(clusterId)) {
            return Evaluation.EMPTY;
        }
        AlertScope scope = AlertScope.parse(rule.scope(), mapper);
        boolean nodeScoped = scope.node() != null && !scope.node().isBlank();
        Map<String, Reading> readings = rates.read(clusterId, ACK_METRIC);

        // Consumers attached AND a backlog present AND not paused. Anything else is not a slow consumer, and resolves.
        Map<String, Attached> bySubject = new HashMap<>();
        for (QueueSnapshot row : snapshots.forCluster(clusterId)) {
            if (row.consumerCount() <= 0 || row.paused() || !inScope(row, scope, nodeScoped)) {
                continue;
            }
            if (row.backlogKnown() && row.messageCount() <= 0) {
                continue;
            }
            Reading reading = readings.get(row.queueName());
            if (reading != null && reading.replaced().contains(row.nodeId())) {
                continue;
            }
            String key = nodeScoped
                    ? "node:" + row.nodeId() + "/subscription:" + row.queueName()
                    : "subscription:" + row.queueName();
            bySubject.computeIfAbsent(key, k -> new Attached()).add(row, reading);
        }

        Set<String> universe = new HashSet<>();
        Map<String, Double> active = new HashMap<>();
        Map<String, String> unknown = new HashMap<>();
        bySubject.forEach((subject, attached) -> {
            Double perConsumer = attached.perConsumer();
            if (perConsumer != null && Comparators.test(rule.comparator(), perConsumer, rule.threshold())) {
                universe.add(subject);
                active.put(subject, perConsumer);
            } else if (perConsumer != null && !attached.partial) {
                universe.add(subject);
            } else {
                unknown.put(subject, RateCondition.NO_RATE);
            }
        });
        return new Evaluation(Set.copyOf(universe), Map.copyOf(active), Map.copyOf(unknown));
    }

    private static boolean inScope(QueueSnapshot row, AlertScope scope, boolean nodeScoped) {
        return scope.matchesDestination(row.address())
                && scope.matchesSubscription(row.queueName())
                && (!nodeScoped || scope.node().equals(row.nodeId().toString()));
    }

    /** One subject's attached consumers and acknowledgements, over the nodes whose rate and backlog are known. */
    private static final class Attached {
        private long consumers;
        private double ackRate;
        private boolean partial;

        void add(QueueSnapshot row, Reading reading) {
            SubjectRate rate = reading == null ? null : reading.byNode().get(row.nodeId());
            // An unknown backlog is not a backlog: the rule fires on evidence of one, never on a placeholder.
            if (rate != null && row.backlogKnown()) {
                consumers += row.consumerCount();
                ackRate += rate.rate();
            } else {
                partial = true;
            }
        }

        Double perConsumer() {
            return consumers == 0 ? null : ackRate / consumers;
        }
    }
}
