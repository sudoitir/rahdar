package io.github.sudoitir.rahdar.feature.triage;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.feature.alerting.AlertCondition;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSpec;
import io.github.sudoitir.rahdar.feature.alerting.AlertScope;
import io.github.sudoitir.rahdar.feature.alerting.Comparators;
import io.github.sudoitir.rahdar.feature.triage.ConsumerHealth.Verdict;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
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
 * Alerts on the shared consumer-health verdict (ADR-0089).
 *
 * <p>It lives in {@code feature.triage}, not in {@code feature.alerting}, because triage
 * already depends on alerting and the reverse edge would be a cycle. That is what
 * {@link AlertCondition}'s bean discovery exists for: alerting evaluates this without
 * importing it.
 *
 * <p>The compared value is the verdict's <em>severity rank</em>, so the existing
 * comparator, threshold column, debounce and resolution machinery all work untouched and
 * {@code alert_rule.metric} stays free text — no migration. The rank is an internal
 * encoding; the rule form renders a severity select, so no operator types one.
 *
 * <p>A queue whose verdict is {@link Verdict#INSUFFICIENT_DATA} is unknown rather than inactive: a queue that merely
 * stopped being sampled must not resolve a stall that is still happening. Where the system reports no rates at all that
 * verdict is as far as the ladder ever goes, and the only fault it can find there is a backlog with no consumers: once
 * that is over the alert must end, so such a queue is settled as soon as its backlog is known (ADR-0290).
 */
@Component
@Order(25)
@RequiredArgsConstructor
public class HealthVerdictCondition implements AlertCondition {

    /** The derived metric's name. Free text in {@code alert_rule.metric} — no migration. */
    public static final String METRIC = "consumerHealth";

    private final ConsumerHealthService consumerHealth;
    private final ClusterKinds kinds;
    private final ObjectMapper mapper;

    @Override
    public boolean supports(AlertRuleSpec rule) {
        return rule.thresholdRule() && METRIC.equals(rule.metric());
    }

    @Override
    public Evaluation evaluate(UUID clusterId, AlertRuleSpec rule) {
        if (!supports(rule)) {
            return Evaluation.EMPTY;
        }
        AlertScope scope = AlertScope.parse(rule.scope(), mapper);

        Set<String> universe = new HashSet<>();
        Map<String, Double> active = new HashMap<>();
        Map<String, String> unknown = new HashMap<>();
        boolean rated = kinds.reports(clusterId, MetricKeys.ENQUEUED.name())
                || kinds.reports(clusterId, MetricKeys.ACKNOWLEDGED.name());
        for (ConsumerHealth health : consumerHealth.evaluate(clusterId)) {
            if (!scope.matchesDestination(health.destination()) || !scope.matchesSubscription(health.subscription())) {
                continue;
            }
            String key = "subscription:" + health.subscription();
            // No verdict this tick is not healthy, and not a resolution either.
            if (!health.verdict().known()) {
                // With nothing waiting there is nothing to judge, and an alert about it is over. So it is when no later
                // pass will judge the consumers either; a queue nobody is meant to consume is judged by what arrives.
                boolean neverKnown = !rated || (!health.measurable() && health.holds() == null);
                if (health.depth() != null && (neverKnown || health.depth() == 0)) {
                    universe.add(key);
                    continue;
                }
                unknown.put(key, "no health verdict yet");
                continue;
            }
            universe.add(key);
            double severity = health.verdict().severity();
            if (Comparators.test(rule.comparator(), severity, rule.threshold())) {
                active.put(key, severity);
            }
        }
        // One name can stand for several subscriptions; a verdict on one of them settles the name.
        unknown.keySet().removeAll(active.keySet());
        universe.removeAll(unknown.keySet());
        return new Evaluation(Set.copyOf(universe), Map.copyOf(active), Map.copyOf(unknown));
    }
}
