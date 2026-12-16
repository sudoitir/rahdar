package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.openbroker.model.AttributeKey;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * A node near the limit of its memory, store or temporary store: {@code used / limit} of the latest scrape, as a
 * fraction, per node ({@code node:<id>}). A node that reports no limit, or no use, or that did not answer its last scrape, is
 * unknown with the reason: the rule neither fires nor resolves on a figure that is not there.
 */
@Component
@Order(25)
@RequiredArgsConstructor
class NodeLoadCondition implements AlertCondition {

    /** The measures a node-load rule may watch, each with the attributes that hold its use and its limit. */
    private record Measure(AttributeKey<MetricValue> used, AttributeKey<MetricValue> limit) {}

    static final String MEMORY = "openbroker.node.memory";
    static final String STORE = "openbroker.node.store";
    static final String TEMP_STORE = "activemq.node.temp_store";

    /** The temporary store's keys are the Classic driver's own; named here so this module needs no driver. */
    private static final Map<String, Measure> MEASURES = Map.of(
            MEMORY, new Measure(MetricKeys.NODE_MEMORY_USED, MetricKeys.NODE_MEMORY_LIMIT),
            STORE, new Measure(MetricKeys.NODE_STORE_USED, MetricKeys.NODE_STORE_LIMIT),
            TEMP_STORE,
                    new Measure(
                            AttributeKey.of("activemq.node.temp_store.used", MetricValue.class),
                            AttributeKey.of("activemq.node.temp_store.limit", MetricValue.class)));

    private final NodeLoads loads;

    /** Whether the metric is a node-load measure. */
    static boolean watches(String metric) {
        return MEASURES.containsKey(metric);
    }

    @Override
    public boolean supports(AlertRuleSpec rule) {
        return rule.thresholdRule() && watches(rule.metric());
    }

    @Override
    public Evaluation evaluate(UUID clusterId, AlertRuleSpec rule) {
        Measure measure = MEASURES.get(rule.metric());
        if (measure == null) {
            return Evaluation.EMPTY;
        }
        Set<String> universe = new HashSet<>();
        Map<String, Double> active = new HashMap<>();
        Map<String, String> unknown = new HashMap<>();
        loads.latest(clusterId).forEach((node, load) -> {
            String subject = "node:" + node;
            Optional<Double> used = fraction(load.attributes(), measure);
            if (!load.answering()) {
                unknown.put(subject, "The node did not answer on its last scrape, so its load is not known now.");
            } else if (used.isEmpty()) {
                unknown.put(
                        subject, "The node reports no limit for " + rule.metric() + ", so the measure is unavailable.");
            } else {
                universe.add(subject);
                if (Comparators.test(rule.comparator(), used.get(), rule.threshold())) {
                    active.put(subject, used.get());
                }
            }
        });
        return new Evaluation(Set.copyOf(universe), Map.copyOf(active), Map.copyOf(unknown));
    }

    /** Used over limit, or empty when the node reported no limit (zero or less is none) or no use. */
    private static Optional<Double> fraction(Attributes attributes, Measure measure) {
        Optional<Double> used = attributes.get(measure.used()).map(MetricValue::value);
        Optional<Double> limit = attributes.get(measure.limit()).map(MetricValue::value);
        if (used.isEmpty() || limit.isEmpty() || limit.get() <= 0) {
            return Optional.empty();
        }
        return Optional.of(used.get() / limit.get());
    }
}
