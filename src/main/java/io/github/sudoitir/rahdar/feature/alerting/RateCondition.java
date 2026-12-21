package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.openbroker.model.MetricKeys;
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
 * Compares how fast each subscription's counter moves ({@link CurrentRates}), whichever tier samples it. A subscription
 * on several nodes is judged on the sum, keyed {@code subscription:<name>}; a rule scoped to a node judges that node's
 * own rate, keyed {@code node:<id>/subscription:<name>}, as {@link GaugeCondition} does.
 *
 * <p>A rate that cannot be told leaves the subject unknown. The one exception is a rule for a rate above a limit that
 * the nodes which did answer already pass: what is missing could only add to it.
 */
@Component
@Order(40)
@RequiredArgsConstructor
public class RateCondition implements AlertCondition {

    private static final Set<String> RATE_METRICS = Set.of(MetricKeys.ENQUEUED.name(), MetricKeys.ACKNOWLEDGED.name());

    static final String NO_RATE = "not sampled often enough to tell a rate";

    private final CurrentRates rates;
    private final QueueSnapshots snapshots;
    private final ObjectMapper mapper;

    @Override
    public boolean supports(AlertRuleSpec rule) {
        return rule.thresholdRule() && RATE_METRICS.contains(rule.metric());
    }

    @Override
    public Evaluation evaluate(UUID clusterId, AlertRuleSpec rule) {
        if (!supports(rule)) {
            return Evaluation.EMPTY;
        }
        AlertScope scope = AlertScope.parse(rule.scope(), mapper);
        boolean nodeScoped = scope.node() != null && !scope.node().isBlank();
        Map<String, Reading> readings = rates.read(clusterId, rule.metric());

        Set<String> universe = new HashSet<>();
        Map<String, Double> active = new HashMap<>();
        Map<String, String> unknown = new HashMap<>();
        for (QueueSnapshot row : snapshots.forCluster(clusterId)) {
            if (!scope.matchesDestination(row.address())
                    || !scope.matchesSubscription(row.queueName())
                    || !scope.matchesNode(row.nodeId().toString())) {
                continue;
            }
            Reading reading = readings.get(row.queueName());
            if (reading != null && reading.replaced().contains(row.nodeId())) {
                continue;
            }
            String key = nodeScoped
                    ? "node:" + row.nodeId() + "/subscription:" + row.queueName()
                    : "subscription:" + row.queueName();
            SubjectRate rate = seen(reading, nodeScoped ? row.nodeId() : null);
            boolean whole = rate != null && (nodeScoped || reading.complete());
            if (rate != null
                    && Comparators.test(rule.comparator(), rate.rate(), rule.threshold())
                    && (whole || rule.comparator().startsWith("GT"))) {
                universe.add(key);
                active.put(key, rate.rate());
            } else if (whole) {
                universe.add(key);
            } else {
                unknown.put(key, NO_RATE);
            }
        }
        return new Evaluation(Set.copyOf(universe), Map.copyOf(active), Map.copyOf(unknown));
    }

    private static SubjectRate seen(Reading reading, UUID node) {
        if (reading == null) {
            return null;
        }
        return node == null ? reading.seen() : reading.byNode().get(node);
    }
}
