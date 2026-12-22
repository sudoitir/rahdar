package io.github.sudoitir.rahdar.feature.triage;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.feature.alerting.AlertCondition;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSpec;
import io.github.sudoitir.rahdar.feature.alerting.AlertScope;
import io.github.sudoitir.rahdar.feature.alerting.Comparators;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting;
import io.github.sudoitir.rahdar.platform.scrape.OldestWaiting.Waiting;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * How many seconds the oldest message of a subscription has waited, as the Consumer health screen says it. Fifty thousand
 * messages can be a second's work or a day's; this is the figure that is the same for both.
 */
@Component
@RequiredArgsConstructor
public class OldestWaitingCondition implements AlertCondition {

    /** The derived metric's name. Free text in {@code alert_rule.metric}. */
    public static final String METRIC = "oldestWaiting";

    private static final Set<String> LONGER = Set.of("GT", "GTE");

    private final OldestWaiting oldestWaiting;
    private final ClusterKinds kinds;
    private final ObjectMapper mapper;
    private final Clock clock;

    @Override
    public boolean supports(AlertRuleSpec rule) {
        return rule.thresholdRule() && METRIC.equals(rule.metric());
    }

    @Override
    public Evaluation evaluate(UUID clusterId, AlertRuleSpec rule) {
        if (!supports(rule) || !kinds.reports(clusterId, MetricKeys.ENQUEUED.name())) {
            return Evaluation.EMPTY;
        }
        AlertScope scope = AlertScope.parse(rule.scope(), mapper);
        Instant now = clock.instant();
        boolean longer = LONGER.contains(rule.comparator());
        Set<String> universe = new HashSet<>();
        Map<String, Double> active = new HashMap<>();
        Map<String, String> unknown = new HashMap<>();
        oldestWaiting.of(clusterId).forEach((name, reading) -> {
            if (!scope.matchesDestination(reading.destination()) || !scope.matchesSubscription(name)) {
                return;
            }
            String key = "subscription:" + name;
            Waiting waiting = reading.waiting();
            double seconds = waiting == null
                    ? 0
                    : Math.max(0, Duration.between(waiting.since(), now).toSeconds());
            boolean holds = waiting != null && Comparators.test(rule.comparator(), seconds, rule.threshold());
            // A wait known only in part settles it when it is long enough, and says nothing when it is not. Over
            // several
            // partitions the sum is all there is to judge by, so an alert on it ends when the sum says so.
            boolean known = reading.whole() && (waiting == null || !waiting.atLeast());
            if (holds && (longer || (known && !reading.lowerBound()))) {
                universe.add(key);
                active.put(key, seconds);
            } else if (known) {
                universe.add(key);
            } else {
                unknown.put(key, "how long its oldest message has waited is not known");
            }
        });
        return new Evaluation(Set.copyOf(universe), Map.copyOf(active), Map.copyOf(unknown));
    }
}
