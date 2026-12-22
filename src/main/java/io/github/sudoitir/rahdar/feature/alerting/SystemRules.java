package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which rules a system's cluster can be watched by, system by system. A rule some system lists is restricted to the
 * systems that list it: split-brain and node down read what an Artemis pair or an ActiveMQ Classic shared-store pair
 * reports; replication, clock skew, configuration drift, setup risk and the slow-consumer metric read what only Artemis
 * reports (live/backup pairs, the Jolokia response clock, management URLs per node, {@code broker.xml}); the node-load
 * metrics read what the ActiveMQ Classic scrape records of each node. A Kafka or RabbitMQ cluster is watched through its
 * own health, which its scrape judges, and through the backlog metrics every system records.
 */
final class SystemRules {

    static final String ARTEMIS = "artemis";
    static final String ACTIVEMQ = "activemq";

    private static final Map<String, Set<String>> STATES = Map.of(
            ARTEMIS,
            Set.of("SPLIT_BRAIN", "NODE_DOWN", "REPLICATION_BEHIND", "CLOCK_SKEW", "CONFIG_DRIFT", "SETUP_RISK"),
            ACTIVEMQ,
            Set.of("SPLIT_BRAIN", "NODE_DOWN"));

    private static final Map<String, Set<String>> METRICS =
            Map.of(
                    ARTEMIS,
                    Set.of(SlowConsumerCondition.METRIC),
                    "rabbitmq",
                    Set.of(SlowConsumerCondition.METRIC),
                    ACTIVEMQ,
                    Set.of(
                            SlowConsumerCondition.METRIC,
                            NodeLoadCondition.MEMORY,
                            NodeLoadCondition.STORE,
                            NodeLoadCondition.TEMP_STORE));

    private static final Map<String, String> NAMES =
            Map.of("kafka", "Kafka", "rabbitmq", "RabbitMQ", ARTEMIS, "Artemis", ACTIVEMQ, "ActiveMQ Classic");

    private SystemRules() {}

    /** What the rule reads: its state condition or its metric. */
    private static String watched(AlertRuleEntity rule) {
        return rule.isThreshold() ? rule.getMetric() : rule.getStateCondition();
    }

    private static Map<String, Set<String>> table(AlertRuleEntity rule) {
        return rule.isThreshold() ? METRICS : STATES;
    }

    /** The systems whose clusters report what the rule reads; empty when every system answers it. */
    static List<String> reportedBy(AlertRuleEntity rule) {
        return table(rule).entrySet().stream()
                .filter(e -> e.getValue().contains(watched(rule)))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    /** Refuses a rule the cluster's system cannot answer, naming the systems that can and what to watch instead. */
    static void requireOn(String system, AlertRuleEntity rule) {
        List<String> owners = reportedBy(rule);
        if (system == null || owners.isEmpty() || owners.contains(system)) {
            return;
        }
        String name = NAMES.getOrDefault(system, system);
        String only = owners.stream().map(o -> NAMES.getOrDefault(o, o)).collect(Collectors.joining(" and "));
        throw new ConflictException(
                BrokerProblems.UNSUPPORTED_ON_SYSTEM,
                watched(rule) + " reads what only " + only + " reports, so a " + name + " cluster cannot be watched by"
                        + " it. Watch CLUSTER_DEGRADED, which " + name + "'s own health answers, or a backlog metric.");
    }
}
