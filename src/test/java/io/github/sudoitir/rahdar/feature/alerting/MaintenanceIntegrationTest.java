package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.MaintenanceRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.MaintenanceView;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Alerts during planned work: recorded, held back, and sent afterwards when they still fire. */
@ExtendWith(AdminAuthenticationExtension.class)
class MaintenanceIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    MaintenanceWindows windows;

    @Autowired
    AlertEvaluator evaluator;

    @Autowired
    AlertService alerts;

    @Autowired
    AlertRuleService ruleService;

    @Autowired
    AlertRuleRepository rules;

    @Autowired
    AlertRuleChannelRepository ruleChannels;

    @Autowired
    NotificationChannelRepository channels;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private UUID clusterId;
    private UUID nodeId;
    private UUID channelId;
    private UUID ruleId;

    @BeforeEach
    void aRuleOnDeepQueues() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c-" + UUID.randomUUID(), null, null))
                .getId();
        nodeId = UUID.randomUUID();
        jdbc.update("INSERT INTO broker_node (id, cluster_id, name) VALUES (?, ?, 'node')", nodeId, clusterId);
        channelId = channels.save(new NotificationChannelEntity("n-" + UUID.randomUUID(), "SLACK", "{}", null))
                .getId();
        AlertRuleEntity rule = rules.save(AlertRuleEntity.threshold(
                clusterId,
                "Deep",
                new AlertRuleEntity.Condition("openbroker.backlog", "GT", 10.0),
                0,
                "WARNING",
                "{}"));
        ruleId = rule.getId();
        ruleChannels.save(new AlertRuleChannelEntity(ruleId, channelId));
        waiting("orders.eu", 0);
        waiting("billing", 0);
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(clusterId);
        channels.deleteById(channelId);
        jdbc.update("DELETE FROM alert_delivery WHERE channel_id = ?", channelId);
    }

    /** The queue holds this many messages, and the rules are judged. */
    private void waiting(String queue, int messages) {
        jdbc.update("""
                INSERT INTO subscription_snapshot (backlog, consumer_count, in_flight, enqueued, acknowledged,
                                                   destination, subscription, kind, native_attributes, cluster_id, node_id)
                VALUES (?, 1, 0, 0, 0, ?, ?, 'artemis.queue', '{"routingType": "ANYCAST"}'::jsonb, ?, ?)
                ON CONFLICT (node_id, subscription) DO UPDATE SET backlog = EXCLUDED.backlog, ts = now()
                """, messages, queue, queue, clusterId, nodeId);
        evaluator.evaluate(clusterId, "METRIC_THRESHOLD");
    }

    private MaintenanceView start(String pattern) {
        return windows.start(clusterId, new MaintenanceRequest(null, 60, pattern, "Upgrade of the brokers"));
    }

    /** What fires on the cluster; the installation's own alerts are listed with it, and are not this test's. */
    private List<AlertFiringView> firing() {
        return alerts.firingNow(clusterId).stream()
                .filter(f -> clusterId.equals(f.clusterId()))
                .toList();
    }

    private List<String> sent() {
        return jdbc.queryForList(
                "SELECT t ->> 'kind' || ' ' || (t ->> 'subject') FROM alert_delivery d,"
                        + " jsonb_array_elements(d.payload -> 'transitions') t WHERE d.channel_id = ? ORDER BY d.seq",
                String.class,
                channelId);
    }

    @Test
    void whatFiresDuringMaintenanceIsShownAndSentOnlyIfItStillFiresAfterwards() {
        MaintenanceView window = start(null);
        waiting("orders.eu", 50);
        waiting("billing", 50);

        assertThat(firing())
                .hasSize(2)
                .allSatisfy(f -> assertThat(f.heldSince()).isNotNull());
        waiting("billing", 0);
        evaluator.sendHeld();
        assertThat(sent()).as("nobody hears of it while the window is open").isEmpty();

        windows.end(clusterId, window.id());
        evaluator.sendHeld();
        evaluator.sendHeld();

        assertThat(sent()).as("once").containsExactly("FIRED subscription:orders.eu");
        assertThat(firing())
                .singleElement()
                .extracting(AlertFiringView::heldSince)
                .isNull();
        waiting("orders.eu", 0);
        assertThat(sent()).containsExactly("FIRED subscription:orders.eu", "RESOLVED subscription:orders.eu");
    }

    @Test
    void anAlertFromBeforeTheWindowIsToldOfWhenItEndsInsideIt() {
        waiting("orders.eu", 50);
        start(null);
        waiting("orders.eu", 0);

        assertThat(sent()).containsExactly("FIRED subscription:orders.eu", "RESOLVED subscription:orders.eu");
    }

    @Test
    void aWindowCoversOnlyTheSubscriptionsItNames() {
        start("orders.*");
        waiting("orders.eu", 50);
        waiting("billing", 50);

        assertThat(sent()).containsExactly("FIRED subscription:billing");
    }

    @Test
    void anotherWindowThatIsStillOpenKeepsAnAlertBack() {
        MaintenanceView all = start(null);
        start("orders.*");
        waiting("orders.eu", 50);

        windows.end(clusterId, all.id());
        evaluator.sendHeld();

        assertThat(sent()).isEmpty();
    }

    @Test
    void aPlannedWindowHoldsNothingBackYetAndIsDroppedWhenItIsEnded() {
        MaintenanceView planned = windows.start(
                clusterId, new MaintenanceRequest(Instant.now().plus(Duration.ofHours(2)), 60, null, "Tonight"));
        waiting("orders.eu", 50);
        assertThat(sent()).hasSize(1);

        windows.end(clusterId, planned.id());

        assertThat(windows.list(clusterId)).isEmpty();
        assertThatThrownBy(() -> windows.end(clusterId, planned.id())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aPlannedWindowHoldsAlertsBackOnceItHasOpened() {
        MaintenanceView planned = windows.start(
                clusterId, new MaintenanceRequest(Instant.now().plus(Duration.ofHours(2)), 180, null, "Tonight"));
        jdbc.update("UPDATE alert_maintenance SET starts_at = now() WHERE id = ?", planned.id());

        waiting("orders.eu", 50);

        assertThat(sent()).isEmpty();
    }

    @Test
    void anAlertWhoseConditionIsAlreadyOverIsNotSentWhenTheWindowEnds() {
        MaintenanceView window = start(null);
        waiting("orders.eu", 50);
        // What a node that came back leaves for two minutes: still firing, its condition over since a moment.
        jdbc.update("UPDATE alert_state SET since = now() WHERE rule_id = ?", ruleId);

        windows.end(clusterId, window.id());
        evaluator.sendHeld();
        assertThat(sent()).isEmpty();

        // It was not over after all.
        jdbc.update("UPDATE alert_state SET since = NULL WHERE rule_id = ?", ruleId);
        evaluator.sendHeld();
        assertThat(sent()).containsExactly("FIRED subscription:orders.eu");
    }

    @Test
    void aRuleThatIsDeletedDuringMaintenanceEndsItsHeldAlertsWithoutAWord() {
        MaintenanceView window = start(null);
        waiting("orders.eu", 50);

        ruleService.delete(clusterId, ruleId);
        windows.end(clusterId, window.id());
        evaluator.sendHeld();

        assertThat(sent()).isEmpty();
        assertThat(firing()).isEmpty();
    }

    @Test
    void aWindowLastsFromAMinuteToThirtyDaysAndIsNotOverBeforeItBegins() {
        for (MaintenanceRequest request : List.of(
                new MaintenanceRequest(null, 0, null, "x"),
                new MaintenanceRequest(null, Duration.ofDays(31).toMinutes(), null, "x"),
                new MaintenanceRequest(Instant.now().minus(Duration.ofHours(2)), 60, null, "x"),
                new MaintenanceRequest(null, 60, "orders.#", "x"))) {
            assertThatThrownBy(() -> windows.start(clusterId, request)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aWindowThatStartsWhenItIsAllowedLastsItsWholeLengthFromThen() {
        MaintenanceView window = start(null);

        assertThat(Duration.between(window.startsAt(), window.endsAt()))
                .isBetween(Duration.ofMinutes(59), Duration.ofMinutes(61));
    }

    @Test
    void hidingAlertsNeedsTheRightToChangeThemAndToReadWhatIsHidden() {
        // Refused as every change to a cluster's alerts is, without telling whether the cluster exists.
        as(Permissions.CLUSTER_READ, Permissions.SUBSCRIPTION_READ, AlertPermissions.ALERT_READ);
        assertThatThrownBy(() -> start(null)).isInstanceOf(NotFoundException.class);
        as(Permissions.CLUSTER_READ, AlertPermissions.ALERT_READ, AlertPermissions.ALERT_WRITE);
        assertThatThrownBy(() -> start(null)).isInstanceOf(ResourceForbiddenException.class);

        as(
                Permissions.CLUSTER_READ,
                Permissions.SUBSCRIPTION_READ,
                AlertPermissions.ALERT_READ,
                AlertPermissions.ALERT_WRITE);
        assertThat(start(null).createdBy()).isEqualTo("member");
    }

    @Test
    void whoMayNotReadTheSubscriptionsNeitherSeesTheWindowNorEndsIt() {
        MaintenanceView window = start("payments-fraud.*");
        as(Permissions.CLUSTER_READ, AlertPermissions.ALERT_READ, AlertPermissions.ALERT_WRITE);

        assertThat(windows.list(clusterId)).isEmpty();
        assertThatThrownBy(() -> windows.end(clusterId, window.id())).isInstanceOf(NotFoundException.class);
    }

    private void as(String... permissions) {
        RahdarPrincipal member = new RahdarPrincipal(
                null, "member", Set.of(new Grant(Grant.ScopeType.CLUSTER, clusterId, Set.of(permissions))), false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(member, null, member.getAuthorities()));
    }
}
