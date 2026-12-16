package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistered;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Every new cluster gets its built-in state rules: ordinary, editable, unrouted rows an
 * operator can silence or route (design.md decision 8) — not an unconditional check. An Artemis
 * cluster is watched for split-brain, clock skew, down nodes and a backup behind its primary; a
 * Kafka or RabbitMQ cluster for its own health, which its scrape judges from offline partitions,
 * lost brokers, the controller quorum, or memory and disk alarms.
 */
@Component
@RequiredArgsConstructor
class BuiltinAlertRules {

    private static final String CRITICAL = "CRITICAL";
    private static final String WARNING = "WARNING";

    /** A node is near a limit once it uses more than this fraction of it for {@link #NEAR_LIMIT_SECONDS}. */
    private static final double NEAR_LIMIT = 0.8;

    private static final int NEAR_LIMIT_SECONDS = 300;

    private final AlertRuleRepository rules;
    private final ClusterKinds clusterKinds;

    @EventListener
    void onClusterRegistered(ClusterRegistered event) {
        UUID clusterId = event.clusterId();
        String system = clusterKinds.systemId(clusterId);
        if (SystemRules.ACTIVEMQ.equals(system)) {
            seedActiveMq(clusterId);
            return;
        }
        if (!SystemRules.ARTEMIS.equals(system)) {
            rules.save(AlertRuleEntity.state(clusterId, "Cluster degraded", "CLUSTER_DEGRADED", 60, CRITICAL));
            return;
        }
        rules.save(AlertRuleEntity.state(clusterId, "Split-brain", "SPLIT_BRAIN", 0, CRITICAL));
        // Warning, not critical: a wrong clock does not stop the brokers, but it does
        // make Rahdar's own deadlines and latencies wrong, so it must not be silent
        // (ADR-0053). An ordinary rule like any other — editable and silenceable.
        rules.save(AlertRuleEntity.state(clusterId, "Clock skew", "CLOCK_SKEW", 0, WARNING));
        rules.save(AlertRuleEntity.state(clusterId, "Node down", "NODE_DOWN", 30, CRITICAL));
        rules.save(AlertRuleEntity.state(clusterId, "Replication behind", "REPLICATION_BEHIND", 120, WARNING));
    }

    /**
     * An ActiveMQ Classic cluster is watched for two live nodes in its pair and for a node that does not answer, as an
     * Artemis one is, and for a node near the limit of its store, memory or temporary store: the figures that make a
     * broker block its producers when they run out.
     */
    private void seedActiveMq(UUID clusterId) {
        rules.save(AlertRuleEntity.state(clusterId, "Split-brain", "SPLIT_BRAIN", 0, CRITICAL));
        rules.save(AlertRuleEntity.state(clusterId, "Node down", "NODE_DOWN", 30, CRITICAL));
        nearLimit(clusterId, "Store near limit", NodeLoadCondition.STORE);
        nearLimit(clusterId, "Memory near limit", NodeLoadCondition.MEMORY);
        nearLimit(clusterId, "Temp store near limit", NodeLoadCondition.TEMP_STORE);
    }

    private void nearLimit(UUID clusterId, String name, String metric) {
        rules.save(AlertRuleEntity.threshold(
                clusterId,
                name,
                new AlertRuleEntity.Condition(metric, "GT", NEAR_LIMIT),
                NEAR_LIMIT_SECONDS,
                WARNING,
                null));
    }
}
