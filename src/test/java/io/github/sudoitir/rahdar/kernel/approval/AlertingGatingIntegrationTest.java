package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.alerting.AlertPermissions;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleService;
import io.github.sudoitir.rahdar.feature.alerting.NotificationChannelService;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.NotificationChannelRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.NotificationChannelView;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.RowRace;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;

/** Alert rules and notification channels behind the approval gate, with a provider that holds every request. */
class AlertingGatingIntegrationTest extends GatedAccessTestBase {

    /** What a webhook signs with: at least 16 bytes, in Base64. */
    private static final String SIGNING = base64("the signing value of a channel");

    private static final String PATH_HELD = "held-path-of-the-address";
    private static final String CONFIG = "{\"url\": \"https://8.8.8.8/hooks/" + PATH_HELD + "\"}";

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @Autowired
    AlertRuleService rules;

    @Autowired
    NotificationChannelService channels;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    SecretVault vault;

    @Autowired
    OperationTypes types;

    @Autowired
    TransactionTemplate transactions;

    private final String name = "gate-" + UUID.randomUUID();
    private Person alice;
    private Person bob;
    private UUID cluster;

    @BeforeEach
    void people() {
        alice = newUser(
                AlertPermissions.ALERT_READ,
                AlertPermissions.ALERT_WRITE,
                Permissions.CLUSTER_READ,
                Permissions.SUBSCRIPTION_READ);
        bob = approver();
        approversAre(bob);
        cluster = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, name, null, null))
                .getId();
        signIn(alice);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM notification_channel WHERE name LIKE 'gate-%'");
        jdbc.update("UPDATE alert_rule SET severity = 'WARNING', enabled = true WHERE cluster_id IS NULL");
        clusters.deleteById(cluster);
    }

    private AlertRuleRequest threshold(double value, boolean enabled, List<UUID> channelIds) {
        return new AlertRuleRequest(
                name,
                "METRIC_THRESHOLD",
                "openbroker.backlog",
                "GT",
                value,
                null,
                60,
                "WARNING",
                "{\"subscriptionPattern\": \"orders.*\"}",
                enabled,
                channelIds);
    }

    private NotificationChannelRequest webhook(String secret, boolean enabled) {
        return new NotificationChannelRequest(name, "WEBHOOK", CONFIG, secret, enabled);
    }

    private AlertRuleView stored(UUID ruleId) {
        signIn(alice);
        return rules.list(cluster).stream()
                .filter(r -> r.id().equals(ruleId))
                .findFirst()
                .orElseThrow();
    }

    private boolean exists(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE name = ?", Long.class, name) > 0;
    }

    private String outcomeOf(String action) {
        return jdbc.queryForObject(
                "SELECT outcome FROM audit_event WHERE action = ? AND target_name = ? ORDER BY id DESC LIMIT 1",
                String.class,
                action,
                name);
    }

    // ---- rules --------------------------------------------------------------------------------------

    @Test
    void aRuleIsHeldThenAddedChangedAndDeletedAndEachIsOneOperation() {
        UUID channel = channels.create(webhook(SIGNING, true)).id();
        arm();

        UUID create = hold(alice, () -> rules.create(cluster, threshold(12.5, true, List.of(channel))));
        assertThat(exists("alert_rule")).isFalse();
        assertTraits("alert-rule.create", Trait.SETTINGS);
        assertThat(lastRequest("alert-rule.create").scope()).isEqualTo(new OperationScope(cluster, null));
        assertThat(lastRequest("alert-rule.create").display())
                .contains(
                        DisplayRow.of("Fires when", "openbroker.backlog is above 12.5 for 60 s"),
                        DisplayRow.of("Watches", "subscriptions orders.*"),
                        DisplayRow.of("Notifies", name));
        approve(bob, create);
        awaitState(create, HeldState.SUCCEEDED);
        UUID rule = jdbc.queryForObject("SELECT id FROM alert_rule WHERE name = ?", UUID.class, name);
        assertThat(stored(rule).threshold()).isEqualTo(12.5);
        assertThat(stored(rule).channelIds()).containsExactly(channel);

        UUID update = hold(alice, () -> rules.update(cluster, rule, threshold(20, true, List.of(channel))));
        assertTraits("alert-rule.update", Trait.SETTINGS, Trait.DESTRUCTIVE);
        assertThat(lastRequest("alert-rule.update").display())
                .contains(new DisplayRow(
                        "Fires when",
                        "openbroker.backlog is above 12.5 for 60 s",
                        "openbroker.backlog is above 20 for 60 s"));
        approve(bob, update);
        awaitState(update, HeldState.SUCCEEDED);
        assertThat(stored(rule).threshold()).isEqualTo(20);
        assertThat(stored(rule).channelIds()).containsExactly(channel);

        UUID delete = hold(alice, () -> rules.delete(cluster, rule));
        assertTraits("alert-rule.delete", Trait.SETTINGS, Trait.DESTRUCTIVE);
        approve(bob, delete);
        awaitState(delete, HeldState.SUCCEEDED);
        assertThat(exists("alert_rule")).isFalse();

        assertThat(recorded(alice))
                .containsExactly(
                        "notification-channel.create SUCCEEDED",
                        "alert-rule.create SUCCEEDED",
                        "alert-rule.update SUCCEEDED",
                        "alert-rule.delete SUCCEEDED");
        assertThat(outcomeOf("DELETE_ALERT_RULE")).isEqualTo("SUCCESS");
    }

    @Test
    void silencingARuleIsDestructive() {
        UUID channel = channels.create(webhook(SIGNING, true)).id();
        UUID rule = rules.create(cluster, threshold(1, true, List.of(channel))).id();
        arm();

        hold(alice, () -> rules.update(cluster, rule, threshold(1, false, List.of(channel))));
        assertTraits("alert-rule.update", Trait.SETTINGS, Trait.DESTRUCTIVE);
        assertThat(lastRequest("alert-rule.update").summary()).isEqualTo("Turn off alert rule " + name + " on " + name);
        hold(alice, () -> rules.update(cluster, rule, threshold(1, true, List.of())));
        assertTraits("alert-rule.update", Trait.SETTINGS, Trait.DESTRUCTIVE);
    }

    @Test
    void anotherConditionIsDestructiveAndARenameOrAnotherSeverityIsNot() {
        UUID rule = rules.create(cluster, threshold(1, true, List.of())).id();
        UUID off = rules.create(cluster, threshold(1, true, List.of())).id();
        rules.update(cluster, off, threshold(1, false, List.of()));
        String scope = "{\"subscriptionPattern\":\"orders.*\"}";
        arm();

        for (AlertRuleRequest other : List.of(
                condition("GTE", 1, 60, scope),
                condition("GT", 2, 60, scope),
                condition("GT", 1, 61, scope),
                condition("GT", 1, 60, "{\"subscriptionPattern\":\"orders.eu.*\"}"))) {
            hold(alice, () -> rules.update(cluster, rule, other));
            assertTraits("alert-rule.update", Trait.SETTINGS, Trait.DESTRUCTIVE);
        }
        hold(alice, () -> rules.update(cluster, rule, condition("GT", 1, 60, scope)));
        assertTraits("alert-rule.update", Trait.SETTINGS);
        hold(alice, () -> rules.update(cluster, off, threshold(2, false, List.of())));
        assertTraits("alert-rule.update", Trait.SETTINGS);
    }

    /** Another name and severity than {@link #threshold}, with this condition. */
    private AlertRuleRequest condition(String comparator, double value, int forSeconds, String scope) {
        return new AlertRuleRequest(
                name + "-b",
                "METRIC_THRESHOLD",
                "openbroker.backlog",
                comparator,
                value,
                null,
                forSeconds,
                "INFO",
                scope,
                true,
                List.of());
    }

    @Test
    void anUnknownSeverityIsRefusedBeforeTheGate() {
        arm();
        AlertRuleRequest request =
                new AlertRuleRequest(name, "STATE", null, null, null, "NODE_DOWN", 0, "LOUD", null, true, List.of());

        assertThatThrownBy(() -> rules.create(cluster, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("severity");

        assertThat(provider.decisions.get()).isZero();
    }

    @Test
    void aRuleCreatedTurnedOffSaysSoAndIsNotDestructive() {
        arm();

        UUID id = hold(alice, () -> rules.create(cluster, threshold(1, false, List.of())));

        assertTraits("alert-rule.create", Trait.SETTINGS);
        assertThat(lastRequest("alert-rule.create").summary())
                .isEqualTo("Add alert rule " + name + " on " + name + ", turned off");
        assertThat(lastRequest("alert-rule.create").display()).contains(DisplayRow.of("State", "off"));
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);
        assertThat(jdbc.queryForObject("SELECT enabled FROM alert_rule WHERE name = ?", Boolean.class, name))
                .isFalse();
    }

    @Test
    void aChangeThatNamesNoChannelKeepsThemAndSaysNothingOfThem() {
        UUID channel = channels.create(webhook(SIGNING, true)).id();
        UUID rule = rules.create(cluster, threshold(1, true, List.of(channel))).id();
        AlertRuleRequest renamed = new AlertRuleRequest(
                name + "-b",
                "METRIC_THRESHOLD",
                "openbroker.backlog",
                "GT",
                1.0,
                null,
                60,
                "WARNING",
                "{\"subscriptionPattern\": \"orders.*\"}",
                true,
                null);
        arm();

        UUID id = hold(alice, () -> rules.update(cluster, rule, renamed));
        assertTraits("alert-rule.update", Trait.SETTINGS);
        assertThat(lastRequest("alert-rule.update").display())
                .extracting(DisplayRow::label)
                .containsExactly("Applies to", "Rule");
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);
        assertThat(stored(rule).name()).isEqualTo(name + "-b");
        assertThat(stored(rule).channelIds()).containsExactly(channel);

        UUID stale = hold(alice, () -> rules.update(cluster, rule, threshold(1, true, null)));
        jdbc.update("DELETE FROM alert_rule_channel WHERE rule_id = ?", rule);
        approve(bob, stale);
        awaitState(stale, HeldState.REFUSED);
    }

    @Test
    void aRuleOfTheInstallationIsInstallationWideThroughAnyCluster() {
        UUID rule = jdbc.queryForObject(
                "SELECT id FROM alert_rule WHERE cluster_id IS NULL AND state_condition = 'STORAGE_QUOTA'", UUID.class);
        AlertRuleRequest request = new AlertRuleRequest(
                "Quota", "STATE", null, null, null, "STORAGE_QUOTA", 0, "CRITICAL", null, true, List.of());
        arm();

        hold(alice, () -> rules.update(cluster, rule, request));
        assertThat(lastRequest("alert-rule.update").scope()).isEqualTo(OperationScope.GLOBAL);
        hold(alice, () -> rules.delete(cluster, rule));
        assertThat(lastRequest("alert-rule.delete").scope()).isEqualTo(OperationScope.GLOBAL);
        assertThat(lastRequest("alert-rule.delete").summary()).endsWith("of the installation");
    }

    @Test
    void aHeldRuleChangeIsRefusedWhenTheRuleChangedSince() {
        UUID rule = rules.create(cluster, threshold(1, true, List.of())).id();
        arm();
        UUID id = hold(alice, () -> rules.update(cluster, rule, threshold(5, true, List.of())));
        jdbc.update("UPDATE alert_rule SET severity = 'CRITICAL' WHERE id = ?", rule);

        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
        assertThat(stored(rule).threshold()).isEqualTo(1);
    }

    @Test
    void aRuleThatNamesAnUnknownChannelIsRefusedBeforeTheGate() {
        arm();
        AlertRuleRequest request = threshold(1, true, List.of(UUID.randomUUID()));

        assertThatThrownBy(() -> rules.create(cluster, request)).isInstanceOf(NotFoundException.class);

        assertThat(provider.decisions.get()).isZero();
    }

    // ---- channels -----------------------------------------------------------------------------------

    @Test
    void aHeldChannelWorksOnceApprovedAndItsSecretIsShownNowhere() {
        arm();
        UUID create = hold(alice, () -> channels.create(webhook(SIGNING, true)));
        assertThat(exists("notification_channel")).isFalse();
        assertThat(lastRequest("notification-channel.create").scope()).isEqualTo(OperationScope.GLOBAL);
        assertThat(lastRequest("notification-channel.create").display()).contains(DisplayRow.of("Sends to", "8.8.8.8"));
        approve(bob, create);
        awaitState(create, HeldState.SUCCEEDED);

        UUID channel = jdbc.queryForObject("SELECT id FROM notification_channel WHERE name = ?", UUID.class, name);
        assertThat(secretOf(channel)).isEqualTo(SIGNING);

        String replaced = base64("another signing value of it");
        UUID update = hold(alice, () -> channels.update(channel, webhook(replaced, false)));
        assertTraits("notification-channel.update", Trait.SETTINGS, Trait.DESTRUCTIVE);
        assertThat(lastRequest("notification-channel.update").effect().detail())
                .contains("alerts waiting to be sent are dropped");
        approve(bob, update);
        awaitState(update, HeldState.SUCCEEDED);
        assertThat(secretOf(channel)).isEqualTo(replaced);

        UUID delete = hold(alice, () -> channels.delete(channel));
        approve(bob, delete);
        awaitState(delete, HeldState.SUCCEEDED);
        assertThat(exists("notification_channel")).isFalse();

        for (String secret : List.of(SIGNING, replaced, PATH_HELD)) {
            assertThat(provider.requests.toString()).doesNotContain(secret);
            for (String table : List.of("held_operation", "operation_run", "audit_event", "held_operation_event")) {
                assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM " + table + " t WHERE t::text LIKE ?",
                                Long.class,
                                "%" + secret + "%"))
                        .as(table)
                        .isZero();
            }
        }
    }

    private String secretOf(UUID channel) {
        return secretOf(channel, "WEBHOOK");
    }

    private String secretOf(UUID channel, String kind) {
        return vault.open(
                channel + "|" + kind,
                jdbc.queryForObject("SELECT sealed FROM notification_channel WHERE id = ?", byte[].class, channel));
    }

    @Test
    void aHeldDeleteIsRefusedWhenAnotherRuleNotifiesTheChannelSince() {
        UUID channel = channels.create(webhook(SIGNING, true)).id();
        arm();
        UUID id = hold(alice, () -> channels.delete(channel));
        UUID rule = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO alert_rule (id, cluster_id, name, kind, state_condition, for_seconds, severity)"
                        + " VALUES (?, ?, ?, 'STATE', 'NODE_DOWN', 0, 'INFO')",
                rule,
                cluster,
                name);
        jdbc.update("INSERT INTO alert_rule_channel (rule_id, channel_id) VALUES (?, ?)", rule, channel);

        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
        assertThat(exists("notification_channel")).isTrue();
    }

    @Test
    void aHeldChangeIsRefusedWhenTheSecretWasReplacedSince() {
        NotificationChannelView channel = channels.create(webhook(SIGNING, true));
        arm();
        UUID id = hold(alice, () -> channels.update(channel.id(), webhook(null, false)));
        jdbc.update(
                "UPDATE notification_channel SET sealed = ? WHERE id = ?",
                vault.seal(channel.id() + "|WEBHOOK", SIGNING),
                channel.id());

        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
    }

    private NotificationChannelRequest slack(String host) {
        return new NotificationChannelRequest(name, "SLACK", "{}", "https://" + host + "/services/" + PATH_HELD, true);
    }

    @Test
    void aChannelWhoseSecretIsItsAddressShowsTheHostAndNothingElse() {
        arm();
        UUID create = hold(alice, () -> channels.create(slack("8.8.8.8")));
        assertThat(lastRequest("notification-channel.create").display()).contains(DisplayRow.of("Sends to", "8.8.8.8"));
        approve(bob, create);
        awaitState(create, HeldState.SUCCEEDED);
        UUID channel = jdbc.queryForObject("SELECT id FROM notification_channel WHERE name = ?", UUID.class, name);

        hold(alice, () -> channels.update(channel, slack("1.1.1.1")));
        assertThat(lastRequest("notification-channel.update").display())
                .contains(new DisplayRow("Sends to", "the stored address, which is not shown", "1.1.1.1"));
        hold(alice, () -> channels.delete(channel));
        assertThat(lastRequest("notification-channel.delete").display())
                .contains(new DisplayRow("Sends to", "the stored address, which is not shown", null));

        assertThat(provider.requests.toString()).doesNotContain(PATH_HELD);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM held_operation h WHERE h::text LIKE ?",
                        Long.class,
                        "%" + PATH_HELD + "%"))
                .isZero();
    }

    @Test
    void onlyWhatTheKindReadsIsShownAndCountsAsAnotherPlace() {
        NotificationChannelRequest plain = slack("8.8.8.8");
        UUID channel = channels.create(plain).id();
        String unread =
                "{\"url\": \"https://1.1.1.1/unread\", \"host\": \"mail.example.test\", \"to\": [\"a@example.test\"]}";
        jdbc.update("UPDATE notification_channel SET config = ?::jsonb WHERE id = ?", unread, channel);
        arm();

        hold(
                alice,
                () -> channels.update(
                        channel, new NotificationChannelRequest(plain.name(), "SLACK", "{}", null, true)));

        assertThat(lastRequest("notification-channel.update").display().toString())
                .doesNotContain("1.1.1.1", "mail.example.test", "a@example.test");
        assertTraits("notification-channel.update", Trait.SETTINGS);
    }

    @Test
    void sendingToAnotherPlaceIsDestructiveAndARenameIsNot() {
        UUID channel = channels.create(webhook(SIGNING, true)).id();
        arm();

        hold(
                alice,
                () -> channels.update(
                        channel,
                        new NotificationChannelRequest(
                                name, "WEBHOOK", "{\"url\": \"https://1.1.1.1/hooks\"}", null, true)));
        assertTraits("notification-channel.update", Trait.SETTINGS, Trait.DESTRUCTIVE);
        hold(alice, () -> channels.update(channel, webhook(SIGNING, true)));
        assertTraits("notification-channel.update", Trait.SETTINGS, Trait.DESTRUCTIVE);
        hold(
                alice,
                () -> channels.update(
                        channel,
                        new NotificationChannelRequest(name + "-b", "WEBHOOK", CONFIG.replace(": ", ":"), null, true)));
        assertTraits("notification-channel.update", Trait.SETTINGS);
    }

    @Test
    void aMailPasswordIsStoredAsItWasSentHeldOrNot() {
        String typed = "held mail value a\u0301 ";
        String config =
                "{\"host\":\"smtp.example.com\",\"port\":587,\"from\":\"a@example.com\",\"to\":[\"b@example.com\"]}";
        UUID atOnce = channels.create(new NotificationChannelRequest(name + "-now", "EMAIL", config, typed, true))
                .id();
        arm();
        UUID id =
                hold(alice, () -> channels.create(new NotificationChannelRequest(name, "EMAIL", config, typed, true)));
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);

        UUID held = jdbc.queryForObject("SELECT id FROM notification_channel WHERE name = ?", UUID.class, name);
        assertThat(secretOf(atOnce, "EMAIL")).isEqualTo(typed);
        assertThat(secretOf(held, "EMAIL")).isEqualTo(typed);
    }

    @Test
    void aNameInUseIsRefusedBeforeTheGate() {
        channels.create(webhook(SIGNING, true));
        UUID other = channels.create(new NotificationChannelRequest(name + "-b", "WEBHOOK", CONFIG, SIGNING, true))
                .id();
        arm();
        NotificationChannelRequest taken = webhook(SIGNING, true);

        assertThatThrownBy(() -> channels.create(taken))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining(name);
        assertThatThrownBy(() -> channels.update(other, taken)).isInstanceOf(ConflictException.class);

        assertThat(provider.decisions.get()).isZero();
    }

    @Test
    void aHeldDeleteNamesItsRulesAndIsRefusedWhenOneIsSwappedForAnother() {
        UUID channel = channels.create(webhook(SIGNING, true)).id();
        UUID first = rules.create(cluster, threshold(1, true, List.of(channel))).id();
        arm();
        UUID id = hold(alice, () -> channels.delete(channel));
        assertThat(lastRequest("notification-channel.delete").display())
                .contains(new DisplayRow("Rules that notify it", name + " on " + name, null));
        UUID second = anotherRule();
        jdbc.update("UPDATE alert_rule_channel SET rule_id = ? WHERE rule_id = ?", second, first);

        approve(bob, id);

        awaitState(id, HeldState.REFUSED);
        assertThat(exists("notification_channel")).isTrue();
    }

    private UUID anotherRule() {
        UUID rule = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO alert_rule (id, cluster_id, name, kind, state_condition, for_seconds, severity)"
                        + " VALUES (?, ?, ?, 'STATE', 'NODE_DOWN', 0, 'INFO')",
                rule,
                cluster,
                name);
        return rule;
    }

    // ---- what the gate writes down, and who gets there first -------------------------------------------

    @Test
    void aHeldChangeRunsOnADecomposedNameAndKeepsHowItIsSpelled() {
        String decomposed = name + "-cafe\u0301";
        UUID channel = channels.create(new NotificationChannelRequest(decomposed, "WEBHOOK", CONFIG, SIGNING, true))
                .id();
        UUID rule = rules.create(cluster, decomposedRule(decomposed, "WARNING")).id();
        arm();

        UUID ruleChange = hold(alice, () -> rules.update(cluster, rule, decomposedRule(decomposed, "CRITICAL")));
        assertTraits("alert-rule.update", Trait.SETTINGS);
        approve(bob, ruleChange);
        awaitState(ruleChange, HeldState.SUCCEEDED);
        UUID channelChange = hold(
                alice,
                () -> channels.update(
                        channel, new NotificationChannelRequest(decomposed, "WEBHOOK", CONFIG, null, false)));
        approve(bob, channelChange);
        awaitState(channelChange, HeldState.SUCCEEDED);

        AlertRuleView changed = stored(rule);
        assertThat(changed.severity()).isEqualTo("CRITICAL");
        assertThat(changed.name()).isEqualTo(decomposed);
        assertThat(changed.scope()).contains("cafe\u0301.*");
        assertThat(jdbc.queryForObject("SELECT name FROM notification_channel WHERE id = ?", String.class, channel))
                .isEqualTo(decomposed);
    }

    private static AlertRuleRequest decomposedRule(String name, String severity) {
        return new AlertRuleRequest(
                name,
                "METRIC_THRESHOLD",
                "openbroker.backlog",
                "GT",
                1.0,
                null,
                0,
                severity,
                "{\"subscriptionPattern\":\"cafe\u0301.*\"}",
                true,
                List.of());
    }

    @Test
    void aChangeThatMeetsAnotherOneIsRefusedInsteadOfOverwritingIt() {
        UUID channel = channels.create(webhook(SIGNING, true)).id();
        UUID rule = rules.create(cluster, threshold(1, true, List.of())).id();

        assertThat(RowRace.against(
                        transactions,
                        jdbc,
                        () -> jdbc.update("UPDATE alert_rule SET severity = 'CRITICAL' WHERE id = ?", rule),
                        () -> rules.update(cluster, rule, threshold(2, true, List.of()))))
                .isInstanceOf(StalePreviewException.class);
        assertThat(RowRace.against(
                        transactions,
                        jdbc,
                        () -> jdbc.update("UPDATE notification_channel SET enabled = false WHERE id = ?", channel),
                        () -> channels.update(channel, webhook(null, true))))
                .isInstanceOf(StalePreviewException.class);
        assertThat(RowRace.against(
                        transactions,
                        jdbc,
                        () -> jdbc.update(
                                "INSERT INTO alert_rule_channel (rule_id, channel_id) VALUES (?, ?)", rule, channel),
                        () -> channels.delete(channel)))
                .isInstanceOf(StalePreviewException.class);

        assertThat(exists("notification_channel")).isTrue();
        assertThat(stored(rule).threshold()).isEqualTo(1);
    }

    // ---- by type ------------------------------------------------------------------------------------

    @Test
    void theyRunByTheirTypeAgainstTheStateThatWasPreviewed() {
        Map<String, Object> rule = new HashMap<>(Map.of(
                "name", name,
                "kind", "METRIC_THRESHOLD",
                "metric", "openbroker.backlog",
                "comparator", "GT",
                "threshold", 3,
                "severity", "INFO",
                "scope", Map.of("subscriptionPattern", "orders.*")));
        Map<String, Object> create = Map.of("clusterId", cluster.toString(), "rule", rule);
        types.run(
                "alert-rule.create",
                create,
                types.preview("alert-rule.create", create).etag());
        UUID id = jdbc.queryForObject("SELECT id FROM alert_rule WHERE name = ?", UUID.class, name);
        Map<String, Object> delete = Map.of("clusterId", cluster.toString(), "ruleId", id.toString());

        String etag = types.preview("alert-rule.delete", delete).etag();
        jdbc.update("UPDATE alert_rule SET severity = 'CRITICAL' WHERE id = ?", id);
        assertThatThrownBy(() -> types.run("alert-rule.delete", delete, etag))
                .isInstanceOf(StalePreviewException.class);
        types.run(
                "alert-rule.delete",
                delete,
                types.preview("alert-rule.delete", delete).etag());

        assertThat(exists("alert_rule")).isFalse();
        assertThat(recorded(alice)).containsExactly("alert-rule.create SUCCEEDED", "alert-rule.delete SUCCEEDED");
    }

    @Test
    void whoMayOnlyReadIsRefusedBeforeTheGate() {
        UUID rule = rules.create(cluster, threshold(1, true, List.of())).id();
        UUID channel = channels.create(webhook(SIGNING, true)).id();
        Person reader = newUser(AlertPermissions.ALERT_READ, Permissions.CLUSTER_READ, Permissions.SUBSCRIPTION_READ);
        signIn(reader);
        AlertRuleRequest request = threshold(2, true, List.of());
        NotificationChannelRequest change = webhook(null, false);
        Map<String, Object> byType = Map.of("channelId", channel.toString());

        assertThatThrownBy(() -> rules.create(cluster, request)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> rules.update(cluster, rule, request)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> rules.delete(cluster, rule)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> channels.create(change)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> channels.update(channel, change)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> channels.delete(channel)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> types.preview("notification-channel.delete", byType))
                .isInstanceOf(AccessDeniedException.class);

        assertThat(recorded(reader)).isEmpty();
    }
}
