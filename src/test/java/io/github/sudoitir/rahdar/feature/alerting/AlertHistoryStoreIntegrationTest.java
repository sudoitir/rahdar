package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The alert-history store against a real Postgres (ADR-0134). */
class AlertHistoryStoreIntegrationTest extends PostgresIntegrationTest {

    private static final String OLD = "now() - interval '100 days'";

    @Autowired
    AlertHistoryStore store;

    @Autowired
    JdbcTemplate jdbc;

    private UUID clusterId;
    private UUID ruleId;
    private UUID channelId;

    @BeforeEach
    void seed() {
        clusterId = jdbc.queryForObject(
                "INSERT INTO cluster (name, system) VALUES (?, 'artemis') RETURNING id",
                UUID.class,
                "hist-" + UUID.randomUUID());
        ruleId = jdbc.queryForObject(
                "INSERT INTO alert_rule (name, kind, state_condition, cluster_id)"
                        + " VALUES ('r', 'STATE', 'NODE_DOWN', ?) RETURNING id",
                UUID.class,
                clusterId);
        channelId = jdbc.queryForObject(
                "INSERT INTO notification_channel (name, kind, config) VALUES (?, 'WEBHOOK', '{}') RETURNING id",
                UUID.class,
                "hist-" + UUID.randomUUID());
        for (int i = 0; i < 5; i++) {
            firing("old-" + i, OLD, OLD);
        }
        firing("old-open", OLD, null);
        firing("recent", "now()", "now()");
        for (String state : new String[] {"SENT", "SENT", "SENT", "DEAD"}) {
            delivery(state, OLD);
        }
        delivery("PENDING", OLD);
        delivery("SENT", "now()");
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM cluster WHERE id = ?", clusterId);
        jdbc.update("DELETE FROM notification_channel WHERE id = ?", channelId);
    }

    private void firing(String subject, String startedAt, String resolvedAt) {
        jdbc.update(
                "INSERT INTO alert_firing (started_at, resolved_at, subject_key, severity, rule_id, cluster_id)"
                        + " VALUES (" + startedAt + ", " + resolvedAt + ", ?, 'WARNING', ?, ?)",
                subject,
                ruleId,
                clusterId);
    }

    private void delivery(String state, String createdAt) {
        jdbc.update(
                "INSERT INTO alert_delivery (created_at, state, payload, rule_id, channel_id)" + " VALUES (" + createdAt
                        + ", ?, '{}', ?, ?)",
                state,
                ruleId,
                channelId);
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE rule_id = ?", Long.class, ruleId);
    }

    @Test
    void previewCountsWhatQualifiesAndDeletesNothing() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(30));

        assertThat(store.preview(cutoff).rows()).isEqualTo(9);

        assertThat(count("alert_firing")).isEqualTo(7);
        assertThat(count("alert_delivery")).isEqualTo(6);
    }

    @Test
    void purgesResolvedFiringsAndFinishedDeliveriesInBatchesAndKeepsTheRest() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(30));

        long total = 0;
        long batch;
        int batches = 0;
        while ((batch = store.purgeBatch(cutoff, 2)) > 0) {
            assertThat(batch).isLessThanOrEqualTo(2);
            total += batch;
            batches++;
        }

        assertThat(total).isEqualTo(9);
        assertThat(batches).isEqualTo(5);
        assertThat(store.purgeBatch(cutoff, 2)).isZero();
        assertThat(count("alert_firing")).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM alert_firing WHERE rule_id = ? AND resolved_at IS NULL",
                        Long.class,
                        ruleId))
                .isEqualTo(1);
        assertThat(count("alert_delivery")).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM alert_delivery WHERE rule_id = ? AND state = 'PENDING'",
                        Long.class,
                        ruleId))
                .isEqualTo(1);
    }

    /** No foreign key does this any more: a cluster need not be a row of {@code cluster}. */
    @Test
    void aDeletedClusterTakesItsRulesAndAlertsWithIt() {
        jdbc.update("DELETE FROM cluster WHERE id = ?", clusterId);
        assertThat(count("alert_firing")).isEqualTo(7);

        unsent();
        store.onClusterDeleted(new ReplicaSignal("cluster-deleted", clusterId.toString()));

        assertThat(ofTheCluster()).isZero();
        assertThat(unsentOfTheCluster()).isZero();
    }

    @Test
    void theSweepRemovesOnlyWhatIsAboutAClusterThatIsGone() {
        unsent();
        store.sweepDeletedClusters();
        assertThat(ofTheCluster()).isEqualTo(8);
        assertThat(unsentOfTheCluster()).isEqualTo(1);

        jdbc.update("DELETE FROM cluster WHERE id = ?", clusterId);
        jdbc.update(
                "INSERT INTO plugin_cluster (id, config_version, name, plugin_id, kind, kind_label, auth_type, config)"
                        + " VALUES (?, 1, 'billing', 'acme', 'acme:service', 'Service', 'none', '{}')",
                clusterId);
        store.sweepDeletedClusters();
        assertThat(ofTheCluster()).as("a cluster of a plugin's kind counts too").isEqualTo(8);
        assertThat(unsentOfTheCluster()).isEqualTo(1);
        jdbc.update("DELETE FROM plugin_cluster WHERE id = ?", clusterId);

        store.sweepDeletedClusters();
        assertThat(ofTheCluster()).isZero();
        assertThat(unsentOfTheCluster()).isZero();
    }

    private void unsent() {
        jdbc.update(
                "INSERT INTO alert_delivery (state, payload, rule_id, channel_id)"
                        + " VALUES ('PENDING', jsonb_build_object('clusterId', ?::text), ?, ?)",
                clusterId.toString(),
                ruleId,
                channelId);
    }

    private long unsentOfTheCluster() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM alert_delivery WHERE payload ->> 'clusterId' = ?",
                Long.class,
                clusterId.toString());
    }

    private long ofTheCluster() {
        return jdbc.queryForObject(
                "SELECT (SELECT count(*) FROM alert_rule WHERE cluster_id = ?)"
                        + " + (SELECT count(*) FROM alert_firing WHERE cluster_id = ?)",
                Long.class,
                clusterId,
                clusterId);
    }
}
