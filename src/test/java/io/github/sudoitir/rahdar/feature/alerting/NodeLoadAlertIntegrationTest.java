package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity.Condition;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertStateRepository;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads;
import io.github.sudoitir.rahdar.platform.clusters.NodeStateRecorder;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * A node-load alert is judged from the load kept on the node's row, so the replica that evaluates it need not be the
 * one that scraped, and a node that stops answering keeps its alert as it was.
 */
class NodeLoadAlertIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    AlertEvaluator evaluator;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    AlertRuleRepository rules;

    @Autowired
    AlertStateRepository states;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    NodeStateRecorder recorder;

    private UUID clusterId;

    @AfterEach
    void tearDown() {
        if (clusterId != null) {
            clusters.deleteById(clusterId);
        }
    }

    private static Attributes store(double used) {
        return Attributes.builder()
                .put(MetricKeys.NODE_STORE_USED, MetricValue.estimate(used))
                .put(MetricKeys.NODE_STORE_LIMIT, MetricValue.exact(1000))
                .build();
    }

    @Test
    void anOwnerOnAnotherReplicaStillSeesTheLoadAndAFullNodeThatStopsAnsweringKeepsFiring() {
        clusterId = clusters.save(new ClusterEntity("activemq", "c-" + UUID.randomUUID(), null, null))
                .getId();
        BrokerNodeEntity node = nodes.save(BrokerNodeEntity.fromSeed(clusterId, "n1", "NONE", "node-1"));
        AlertRuleEntity rule = rules.save(AlertRuleEntity.threshold(
                clusterId, "Store near limit", new Condition("openbroker.node.store", "GT", 0.8), 0, "WARNING", null));

        // The replica that scraped writes the load; the replica that holds the evaluation lock is another one.
        new NodeLoads(jdbc, mapper).record(node.getId(), store(900));
        evaluator.evaluate(clusterId, "METRIC_THRESHOLD");
        assertThat(states.findByRuleId(rule.getId()))
                .singleElement()
                .satisfies(s -> assertThat(s.getState()).isEqualTo("FIRING"));

        // The full node stops answering: its alert is neither resolved nor re-judged.
        recorder.recordNodeError(node.getId(), "refused", BrokerConnectionException.Kind.UNREACHABLE);
        evaluator.evaluate(clusterId, "METRIC_THRESHOLD");
        assertThat(states.findByRuleId(rule.getId()))
                .singleElement()
                .satisfies(s -> assertThat(s.getState()).isEqualTo("FIRING"));

        // It answers again with room to spare: now it resolves.
        new NodeLoads(jdbc, mapper).record(node.getId(), store(100));
        jdbc.sql("UPDATE broker_node SET last_error = NULL WHERE id = ?")
                .param(node.getId())
                .update();
        evaluator.evaluate(clusterId, "METRIC_THRESHOLD");
        assertThat(states.findByRuleId(rule.getId())).isEmpty();
    }
}
