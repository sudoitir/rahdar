package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSetKind.AlertRuleEntry;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSetKind.RuleScope;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSetKind.Severity;
import io.github.sudoitir.rahdar.feature.alerting.ChannelSetKind.ChannelConfig;
import io.github.sudoitir.rahdar.feature.alerting.ChannelSetKind.ChannelEntry;
import io.github.sudoitir.rahdar.feature.alerting.ChannelSetKind.Kind;
import io.github.sudoitir.rahdar.feature.alerting.ChannelSetKind.SecretReference;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.NotificationChannelRequest;
import io.github.sudoitir.rahdar.feature.sets.Declared;
import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.Planned.SetState;
import io.github.sudoitir.rahdar.feature.sets.SetPlace;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/** Notification channels and alert rules in a set, against what is stored. */
@ExtendWith(AdminAuthenticationExtension.class)
class AlertingSetKindsIntegrationTest extends PostgresIntegrationTest {

    /** An address no name server is asked about, and a path that could be a token. */
    private static final String ADDRESS = "https://93.184.216.34/hooks/";

    @Autowired
    ChannelSetKind channelKind;

    @Autowired
    AlertRuleSetKind ruleKind;

    @Autowired
    AlertRuleService service;

    @Autowired
    AlertRuleRepository rules;

    @Autowired
    AlertRuleChannelRepository ruleChannels;

    @Autowired
    NotificationChannelRepository channels;

    @Autowired
    DestinationPolicy destinations;

    @Autowired
    NotificationChannelService channelService;

    @Autowired
    ClusterAccessGuard access;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ObjectMapper json;

    private final String run = UUID.randomUUID().toString();
    private final String pager = "pager-" + run;
    private UUID cluster;
    private UUID channel;

    @BeforeEach
    void stored() {
        cluster = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "sets-" + run, null, null))
                .getId();
        channel = channels.save(new NotificationChannelEntity(
                        pager, "WEBHOOK", "{\"url\": \"" + ADDRESS + "one\"}", new byte[] {1}))
                .getId();
    }

    @AfterEach
    void gone() {
        clusters.deleteById(cluster);
        channels.deleteById(channel);
    }

    private Planned plan(ChannelSetKind kind, ChannelEntry entry) {
        return kind.plan(new SetPlace(null, (_, _) -> false), List.of(new Declared<>(entry, Set.of())))
                .getFirst();
    }

    private Planned plan(AlertRuleSetKind kind, AlertRuleEntry entry, String... cleared) {
        return kind.plan(
                        new SetPlace(cluster, (section, name) -> section.equals("channels") && name.equals("declared")),
                        List.of(new Declared<>(entry, Set.of(cleared))))
                .getFirst();
    }

    private static ChannelEntry webhook(String name, String path, String secret) {
        return new ChannelEntry(
                name,
                Kind.WEBHOOK,
                null,
                path == null ? null : new ChannelConfig(ADDRESS + path, null, null, null, null, null, null, null),
                secret == null ? null : new SecretReference(secret));
    }

    @Test
    void aNewChannelShowsTheHostAndThatASecretWillBeSet() {
        Planned planned = plan(channelKind, webhook("new-" + run, "token-example", "alerts/pager"));

        assertThat(planned.state()).as(planned.reason()).isEqualTo(SetState.CREATE);
        assertThat(planned.changes())
                .containsExactly(
                        new Change("kind", null, "WEBHOOK"),
                        new Change("config.url", null, "93.184.216.34"),
                        new Change("secret", null, "will be set"));
        assertThat(planned.changes().toString()).doesNotContain("token-example").doesNotContain("alerts/pager");
        assertThat(channels.findByName("new-" + run)).isEmpty();
    }

    @Test
    void aStoredChannelIsComparedByWhatIsDeclared() {
        assertThat(plan(channelKind, webhook(pager, "one", null)).state()).isEqualTo(SetState.UNCHANGED);

        Planned secret = plan(channelKind, webhook(pager, null, "alerts/pager"));
        assertThat(secret.state()).isEqualTo(SetState.UNCHANGED);
        assertThat(secret.notes()).containsExactly(ChannelSetKind.SECRET_STORED);

        Planned moved = plan(channelKind, webhook(pager, "two", null));
        assertThat(moved.state()).as(moved.reason()).isEqualTo(SetState.CHANGE);
        assertThat(moved.changes())
                .containsExactly(new Change("config.url", "93.184.216.34", "93.184.216.34 (another path)"));
        assertThat(moved.observed()).contains("one");
    }

    @Test
    void whatASaveWouldRefuseIsBlocked() {
        assertThat(plan(channelKind, webhook("new-" + run, "x", null)))
                .extracting(Planned::state, Planned::reason)
                .satisfies(found -> {
                    assertThat(found.getFirst()).isEqualTo(SetState.BLOCKED);
                    assertThat(found.getLast().toString()).contains("signing secret is required");
                });
        ChannelEntry other = new ChannelEntry(pager, Kind.SLACK, null, null, null);
        assertThat(plan(channelKind, other).reason()).contains("keeps its kind");
    }

    @Test
    void anAddressWithACredentialAndFieldsOfAnotherKindAreMistakes() {
        List<String> told = new ArrayList<>();
        channelKind.check(
                new ChannelEntry(
                        "a",
                        Kind.WEBHOOK,
                        null,
                        new ChannelConfig(
                                "https://user:example@example.com/?key=example",
                                "mail",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null),
                        null),
                (field, message) -> told.add(field + " " + message));

        assertThat(told).hasSize(2).noneMatch(message -> message.contains("example"));
        assertThat(told).anyMatch(message -> message.startsWith("config.url"));
        assertThat(told).anyMatch(message -> message.startsWith("config.host"));
    }

    @Test
    void channelsNeedAnInstallationWidePermission() {
        PermissionResolver none = mock(PermissionResolver.class);
        Planned unread = plan(new ChannelSetKind(channels, destinations, none, json), webhook(pager, "two", null));
        assertThat(unread.state()).isEqualTo(SetState.UNKNOWN);
        assertThat(unread.allowed()).isFalse();
        assertThat(unread.changes()).isEmpty();

        PermissionResolver reader = mock(PermissionResolver.class);
        when(reader.can(AlertPermissions.ALERT_READ)).thenReturn(true);
        Planned read = plan(new ChannelSetKind(channels, destinations, reader, json), webhook(pager, "two", null));
        assertThat(read.state()).isEqualTo(SetState.CHANGE);
        assertThat(read.changes()).hasSize(1);
        assertThat(read.missing()).contains(AlertPermissions.ALERT_WRITE);
    }

    @Test
    void onlySomebodyWhoMayChangeChannelsMakesTheServerLookUpAHost() {
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        DestinationPolicy inside = new DestinationPolicy() {
            @Override
            InetAddress[] resolve(String host) {
                asked.add(host);
                return new InetAddress[] {InetAddress.getLoopbackAddress()};
            }
        };
        ChannelEntry entry = new ChannelEntry(
                "new-" + run,
                Kind.WEBHOOK,
                null,
                new ChannelConfig("https://intranet.example/x", null, null, null, null, null, null, null),
                new SecretReference("alerts/pager"));
        PermissionResolver reader = mock(PermissionResolver.class);
        when(reader.can(AlertPermissions.ALERT_READ)).thenReturn(true);

        Planned read = plan(new ChannelSetKind(channels, inside, reader, json), entry);
        assertThat(asked).isEmpty();
        assertThat(read.state()).isEqualTo(SetState.CREATE);
        assertThat(read.checked()).isFalse();
        assertThat(read.notes()).containsExactly(ChannelSetKind.NOT_YOURS_TO_CHECK);
        assertThat(read.missing()).contains(AlertPermissions.ALERT_WRITE);

        when(reader.can(AlertPermissions.ALERT_WRITE)).thenReturn(true);
        Planned written = plan(new ChannelSetKind(channels, inside, reader, json), entry);
        assertThat(asked).containsExactly("intranet.example");
        assertThat(written.state()).isEqualTo(SetState.BLOCKED);
        assertThat(written.checked()).isTrue();
    }

    // ---- rules -------------------------------------------------------------------------------------------

    private static AlertRuleEntry degraded(String name, Severity severity, List<String> notified) {
        return new AlertRuleEntry(
                name,
                AlertRuleSetKind.Kind.STATE,
                null,
                null,
                null,
                "CLUSTER_DEGRADED",
                null,
                severity,
                null,
                null,
                notified,
                null);
    }

    private void saveDegraded(String name) {
        service.create(
                cluster,
                new AlertRuleRequest(
                        name,
                        "STATE",
                        null,
                        null,
                        null,
                        "CLUSTER_DEGRADED",
                        60,
                        "WARNING",
                        null,
                        true,
                        List.of(channel),
                        "https://example.com/runbook"));
    }

    @Test
    void aNewRuleNotifiesChannelsOfTheInstallationOrOfTheSet() {
        Planned planned = plan(ruleKind, degraded("down", Severity.CRITICAL, List.of(pager, "declared")));

        assertThat(planned.state()).as(planned.reason()).isEqualTo(SetState.CREATE);
        assertThat(planned.operations()).containsExactly("alert-rule.create");
        assertThat(planned.changes())
                .contains(new Change("severity", null, "CRITICAL"), new Change("channels", null, "declared, " + pager));
        assertThat(rules.findByClusterId(cluster)).isEmpty();

        assertThat(plan(ruleKind, degraded("down", Severity.CRITICAL, List.of("nobody"))))
                .satisfies(missing -> {
                    assertThat(missing.state()).isEqualTo(SetState.BLOCKED);
                    assertThat(missing.reason()).contains("no channel named nobody");
                });
    }

    @Test
    void aStoredRuleIsTakenByItsNameAndKeepsWhatIsLeftOut() {
        saveDegraded("down");

        assertThat(plan(ruleKind, degraded("down", Severity.WARNING, List.of(pager)))
                        .state())
                .isEqualTo(SetState.UNCHANGED);

        Planned planned = plan(ruleKind, degraded("down", Severity.CRITICAL, null), "runbookUrl");
        assertThat(planned.state()).as(planned.reason()).isEqualTo(SetState.CHANGE);
        assertThat(planned.changes())
                .containsExactly(
                        new Change("severity", "WARNING", "CRITICAL"),
                        new Change("runbookUrl", "https://example.com/runbook", null));
    }

    @Test
    void severalRulesWithTheNameAreNotGuessedBetween() {
        saveDegraded("down");
        saveDegraded("down");

        assertThat(plan(ruleKind, degraded("down", Severity.WARNING, null))).satisfies(planned -> {
            assertThat(planned.state()).isEqualTo(SetState.BLOCKED);
            assertThat(planned.reason()).contains("2 rules");
        });
    }

    @Test
    void aRuleTheClusterCannotAnswerIsBlocked() {
        AlertRuleEntry entry = new AlertRuleEntry(
                "split",
                AlertRuleSetKind.Kind.STATE,
                null,
                null,
                null,
                "SPLIT_BRAIN",
                null,
                Severity.CRITICAL,
                new RuleScope(null, null, null, null),
                null,
                null,
                null);

        assertThat(plan(ruleKind, entry)).satisfies(planned -> {
            assertThat(planned.state()).isEqualTo(SetState.BLOCKED);
            assertThat(planned.reason()).contains("CLUSTER_DEGRADED");
        });
    }

    @Test
    void aReaderOfOneClusterLearnsNoChannelNames() {
        saveDegraded("down");
        ClusterAccessGuard reader = mock(ClusterAccessGuard.class);
        when(reader.holds(any(), anyString()))
                .thenAnswer(call -> AlertPermissions.ALERT_READ.equals(call.getArgument(1)));
        PermissionResolver none = mock(PermissionResolver.class);
        AlertRuleSetKind kind = new AlertRuleSetKind(service, rules, ruleChannels, channels, reader, none, json);

        Planned named = plan(kind, degraded("down", Severity.WARNING, List.of("nobody")));
        assertThat(named.state()).isEqualTo(SetState.UNKNOWN);
        assertThat(named.missing()).contains("on the whole installation");
        assertThat(named.toString()).doesNotContain(pager);

        Planned changed = plan(kind, degraded("down", Severity.CRITICAL, null));
        assertThat(changed.state()).isEqualTo(SetState.CHANGE);
        assertThat(changed.notes()).containsExactly(AlertRuleSetKind.NOT_COMPARED);
        assertThat(changed.changes()).containsExactly(new Change("severity", "WARNING", "CRITICAL"));
        assertThat(changed.missing()).contains(AlertPermissions.ALERT_WRITE);

        saveDegraded("down");
        Planned blocked = plan(kind, degraded("down", Severity.CRITICAL, null));
        assertThat(blocked.state()).isEqualTo(SetState.BLOCKED);
        assertThat(blocked.allowed()).isFalse();
    }

    // ---- a second plan is empty --------------------------------------------------------------------------

    private AlertRuleRequest request(AlertRuleEntry entry, String scope, String runbook) {
        return new AlertRuleRequest(
                entry.name(),
                entry.kind().name(),
                entry.metric(),
                entry.comparator(),
                entry.threshold(),
                entry.stateCondition(),
                0,
                entry.severity().name(),
                scope,
                true,
                entry.channels() == null ? null : List.of(channel),
                runbook);
    }

    private static AlertRuleEntry backlog(RuleScope scope, List<String> notified, String runbook) {
        return new AlertRuleEntry(
                "watch",
                AlertRuleSetKind.Kind.METRIC_THRESHOLD,
                MetricKeys.BACKLOG.name(),
                "GT",
                100.0,
                null,
                null,
                Severity.WARNING,
                scope,
                null,
                notified,
                runbook);
    }

    @Test
    void aSecondPlanOfARuleIsEmpty() {
        AlertRuleEntry entry =
                backlog(new RuleScope(null, "orders.*", null, null), List.of(pager), "  https://example.com/runbook  ");
        Planned first = plan(ruleKind, entry);
        assertThat(first.state()).as(first.reason()).isEqualTo(SetState.CREATE);
        assertThat(first.changes()).contains(new Change("runbookUrl", null, "https://example.com/runbook"));

        service.create(cluster, request(entry, "{\"subscriptionPattern\": \"orders.*\"}", entry.runbookUrl()));

        assertThat(plan(ruleKind, entry)).satisfies(second -> {
            assertThat(second.changes()).isEmpty();
            assertThat(second.state()).isEqualTo(SetState.UNCHANGED);
        });
    }

    @Test
    void aRuleThatBecomesAStateRuleShowsThatItsScopeGoesAndIsThenAsDeclared() {
        AlertRuleEntry before = backlog(new RuleScope(null, "orders.*", null, null), null, null);
        service.create(cluster, request(before, "{\"subscriptionPattern\": \"orders.*\"}", null));
        AlertRuleEntry entry = degraded("watch", Severity.WARNING, null);

        Planned first = plan(ruleKind, entry);
        assertThat(first.state()).as(first.reason()).isEqualTo(SetState.CHANGE);
        assertThat(first.changes())
                .contains(
                        new Change("kind", "METRIC_THRESHOLD", "STATE"),
                        new Change("metric", MetricKeys.BACKLOG.name(), null),
                        new Change("scope.subscriptionPattern", "orders.*", null));

        service.update(cluster, rules.findByClusterId(cluster).getFirst().getId(), request(entry, null, null));

        assertThat(plan(ruleKind, entry).changes()).isEmpty();
    }

    @Test
    void aStateRuleHasNoScope() {
        AlertRuleEntry entry = new AlertRuleEntry(
                "down",
                AlertRuleSetKind.Kind.STATE,
                null,
                null,
                null,
                "CLUSTER_DEGRADED",
                null,
                Severity.CRITICAL,
                new RuleScope(null, null, "n1", null),
                null,
                null,
                null);
        List<String> fields = new ArrayList<>();

        ruleKind.check(entry, (field, _) -> fields.add(field));

        assertThat(fields).containsExactly("scope");
    }

    @Test
    void aSecondPlanOfAChannelIsEmpty() {
        ChannelEntry entry = webhook("new-" + run, "x", "alerts/pager");
        assertThat(plan(channelKind, entry).state()).isEqualTo(SetState.CREATE);

        UUID made = channelService
                .create(new NotificationChannelRequest(
                        entry.name(),
                        "WEBHOOK",
                        "{\"url\": \"" + ADDRESS + "x\"}",
                        Base64.getEncoder().encodeToString("example-example-example".getBytes(StandardCharsets.UTF_8)),
                        true))
                .id();
        try {
            assertThat(plan(channelKind, entry)).satisfies(second -> {
                assertThat(second.state()).isEqualTo(SetState.UNCHANGED);
                assertThat(second.changes()).isEmpty();
            });
        } finally {
            channels.deleteById(made);
        }
    }

    @Test
    void eachHostIsLookedUpOnceAndWithinTheTime() {
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        DestinationPolicy slow = new DestinationPolicy() {
            @Override
            InetAddress[] resolve(String host) {
                asked.add(host);
                if (host.startsWith("slow")) {
                    try {
                        Thread.sleep(Duration.ofSeconds(20));
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                }
                return new InetAddress[] {InetAddress.getLoopbackAddress()};
            }
        };

        LookedUpDestinations hosts =
                new LookedUpDestinations(slow, Set.of("a.example", "slow.example"), Duration.ofMillis(500));

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> hosts.requirePublic("url", "https://a.example/x"))
                    .hasMessageContaining("internal address");
        }
        hosts.requirePublic("url", "https://slow.example/x");
        assertThat(hosts.unanswered("slow.example")).isTrue();
        assertThat(hosts.unanswered("a.example")).isFalse();
        assertThat(asked).containsExactlyInAnyOrder("a.example", "slow.example");
    }
}
