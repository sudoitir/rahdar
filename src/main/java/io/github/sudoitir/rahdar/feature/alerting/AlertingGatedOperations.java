package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.AlertRuleService.AlertRuleCreateParams;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleService.AlertRuleDeleteParams;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleService.AlertRuleUpdateParams;
import io.github.sudoitir.rahdar.feature.alerting.MaintenanceWindows.MaintenanceStartParams;
import io.github.sudoitir.rahdar.feature.alerting.NotificationChannelService.ChannelCreateParams;
import io.github.sudoitir.rahdar.feature.alerting.NotificationChannelService.ChannelDeleteParams;
import io.github.sudoitir.rahdar.feature.alerting.NotificationChannelService.ChannelUpdateParams;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The gated changes to alert rules and notification channels (ADR-0179). A rule's scope is the rule's own: one of the
 * installation is installation-wide, whichever cluster it was reached through. A change is destructive when alerts stop
 * being sent or their history is lost. A channel's secret and its addresses, which can carry a token, are redacted, and
 * only the host of an address is shown.
 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
class AlertingGatedOperations {

    private static final Map<String, String> COMPARATORS = Map.of(
            "GT",
            "above",
            "GTE",
            "at or above",
            "LT",
            "below",
            "LTE",
            "at or below",
            "EQ",
            "equal to",
            "NE",
            "not equal to");

    private static final String CONFIG = "/config";
    private static final String CONFIG_BEFORE = "/before/config";
    private static final String SECRET = "/secret";

    private static final Set<String> ADDRESS_IS_SECRET = Set.of("SLACK", "TEAMS");
    private static final Set<String> HAS_URL = Set.of("WEBHOOK", "PAGERDUTY");
    private static final String EMAIL = "EMAIL";
    private static final String NOT_SHOWN = "the stored address, which is not shown";

    /** How many rules a deleted channel names one by one. */
    static final int MAX_NAMED = 50;

    private final NotificationChannelRepository channels;
    private final AlertRuleRepository rules;
    private final AlertRuleChannelRepository ruleChannels;
    private final ClusterEnvironmentIndex clusters;
    private final ObjectMapper json;
    private final ApprovalRouteStore approvalRoutes;
    private final ApprovalRouteRules approvalRules;

    // ---- rules ---------------------------------------------------------------------------------

    @Bean
    GatedOperation<AlertRuleCreateParams> alertRuleCreateOperation(AlertRuleService rules) {
        return new OperationDeclaration<>(
                "alert-rule.create",
                AlertRuleCreateParams.class,
                _ -> Set.of(Trait.SETTINGS),
                p -> scope(p.clusterId(), false),
                p -> "Add alert rule " + p.rule().name() + where(p.clusterId(), false)
                        + (p.rule().enabled() ? "" : ", turned off"),
                p -> ruleRows(p.clusterId(), false, null, p.rule()),
                p -> new Effect(
                        1,
                        "alert rules",
                        rules.stateNow(p),
                        p.rule().enabled() ? null : "It alerts nobody until it is turned on."),
                rules::replay);
    }

    @Bean
    GatedOperation<AlertRuleUpdateParams> alertRuleUpdateOperation(AlertRuleService rules) {
        return new OperationDeclaration<>(
                "alert-rule.update",
                AlertRuleUpdateParams.class,
                p -> traits(p.before().silencedBy(p.after(), json)),
                p -> scope(p.clusterId(), p.installation()),
                p -> verb(p.before().enabled(), p.after().enabled()) + " alert rule "
                        + p.before().name() + where(p.clusterId(), p.installation()),
                p -> ruleRows(p.clusterId(), p.installation(), p.before(), p.after()),
                p -> new Effect(
                        1,
                        "alert rules",
                        rules.stateNow(p),
                        p.before().silencedBy(p.after(), json)
                                ? "An alert someone gets today may no longer reach them."
                                : null),
                rules::replay);
    }

    @Bean
    GatedOperation<AlertRuleDeleteParams> alertRuleDeleteOperation(AlertRuleService rules) {
        return new OperationDeclaration<>(
                "alert-rule.delete",
                AlertRuleDeleteParams.class,
                _ -> traits(true),
                p -> scope(p.clusterId(), p.installation()),
                p -> "Delete alert rule " + p.before().name() + where(p.clusterId(), p.installation()),
                p -> ruleRows(p.clusterId(), p.installation(), p.before(), null),
                p -> new Effect(
                        1,
                        "alert rules",
                        rules.stateNow(p),
                        "What it has firing ends. The history of its alerts stays."),
                rules::replay);
    }

    // ---- maintenance ---------------------------------------------------------------------------

    @Bean
    GatedOperation<MaintenanceStartParams> maintenanceStartOperation(MaintenanceWindows windows) {
        return new OperationDeclaration<>(
                "maintenance.start",
                MaintenanceStartParams.class,
                _ -> traits(true),
                p -> scope(p.clusterId(), false),
                p -> "Start maintenance" + where(p.clusterId(), false),
                p -> List.of(
                        DisplayRow.of("Applies to", clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Covers", p.pattern() == null ? "every alert" : "subscriptions " + p.pattern()),
                        DisplayRow.of(
                                "Starts",
                                p.startsAt() == null
                                        ? "when it is allowed"
                                        : p.startsAt().toString()),
                        DisplayRow.of("Lasts", lasts(p.minutes())),
                        DisplayRow.of("Reason", p.reason())),
                p -> new Effect(
                        1,
                        "clusters",
                        SeenState.key(null),
                        "Alerts it covers are recorded and not sent. What still fires when it ends is sent then."),
                windows::replay);
    }

    // ---- channels ------------------------------------------------------------------------------

    @Bean
    GatedOperation<ChannelCreateParams> notificationChannelCreateOperation(NotificationChannelService service) {
        return new OperationDeclaration<>(
                "notification-channel.create",
                ChannelCreateParams.class,
                Set.of(SECRET, CONFIG),
                _ -> Set.of(Trait.SETTINGS),
                _ -> OperationScope.GLOBAL,
                p -> "Add notification channel " + p.name(),
                p -> {
                    List<DisplayRow> rows = new ArrayList<>();
                    rows.add(DisplayRow.of("Channel", p.name()));
                    rows.add(DisplayRow.of("Kind", words(p.kind())));
                    rows.addAll(configRows(p.kind(), null, p.config()));
                    addSecretAddress(rows, p.kind(), null, p.plainSecret());
                    rows.add(DisplayRow.of("Sends", onOff(p.enabled())));
                    return rows;
                },
                p -> new Effect(1, "notification channels", service.stateNow(p), null),
                service::replay);
    }

    @Bean
    GatedOperation<ChannelUpdateParams> notificationChannelUpdateOperation(NotificationChannelService service) {
        return new OperationDeclaration<>(
                "notification-channel.update",
                ChannelUpdateParams.class,
                Set.of(SECRET, CONFIG, CONFIG_BEFORE),
                p -> traits(silences(p)),
                _ -> OperationScope.GLOBAL,
                p -> verb(p.before().enabled(), p.enabled()) + " notification channel "
                        + p.before().name(),
                p -> {
                    List<DisplayRow> rows = new ArrayList<>();
                    rows.add(new DisplayRow("Channel", p.before().name(), p.name()));
                    rows.addAll(configRows(p.before().kind(), p.before().config(), p.config()));
                    if (p.secret() != null
                            && ADDRESS_IS_SECRET.contains(p.before().kind())) {
                        addSecretAddress(rows, p.before().kind(), NOT_SHOWN, p.plainSecret());
                    } else if (p.secret() != null) {
                        rows.add(DisplayRow.of("Sign-in", "replaced; the new value is not shown"));
                    }
                    addChange(rows, "Sends", onOff(p.before().enabled()), onOff(p.enabled()));
                    return rows;
                },
                p -> new Effect(1, "notification channels", service.stateNow(p), effectOf(p)),
                service::replay);
    }

    @Bean
    GatedOperation<ChannelDeleteParams> notificationChannelDeleteOperation(NotificationChannelService service) {
        return new OperationDeclaration<>(
                "notification-channel.delete",
                ChannelDeleteParams.class,
                Set.of(CONFIG_BEFORE),
                _ -> traits(true),
                _ -> OperationScope.GLOBAL,
                p -> "Delete notification channel " + p.before().name(),
                p -> {
                    List<DisplayRow> rows = new ArrayList<>();
                    rows.add(new DisplayRow("Channel", p.before().name(), null));
                    rows.add(DisplayRow.of("Kind", words(p.before().kind())));
                    rows.addAll(configRows(p.before().kind(), p.before().config(), null));
                    addSecretAddress(rows, p.before().kind(), NOT_SHOWN, null);
                    rows.add(new DisplayRow("Rules that notify it", rulesNotifying(p.channelId()), null));
                    approvalRoutes
                            .find(p.channelId())
                            .ifPresent(routed -> rows.add(new DisplayRow(
                                    "Told about approval requests",
                                    approvalRules.says(routed.route().facts()),
                                    null)));
                    return rows;
                },
                p -> new Effect(
                        p.boundRules(),
                        "alert rules",
                        service.stateNow(p),
                        "These rules no longer notify it, and its delivery log is deleted with it."
                                + (hearsApprovals(p.channelId())
                                        ? " Nobody hears about approval requests there."
                                        : "")),
                service::replay);
    }

    // ---- words ---------------------------------------------------------------------------------

    private String effectOf(ChannelUpdateParams p) {
        if (p.before().enabled() && !p.enabled()) {
            return "It delivers no alerts, and alerts waiting to be sent are dropped."
                    + (hearsApprovals(p.channelId()) ? " Nobody hears about approval requests there." : "");
        }
        return silences(p) ? "An alert it delivers today may no longer arrive." : null;
    }

    private boolean hearsApprovals(UUID channelId) {
        return approvalRoutes.find(channelId).isPresent();
    }

    /** A length as people say it: "2 hours", "90 minutes". */
    private static String lasts(long minutes) {
        if (minutes % 1440 == 0) {
            return counted(minutes / 1440, "day");
        }
        return minutes % 60 == 0 ? counted(minutes / 60, "hour") : counted(minutes, "minute");
    }

    private static String counted(long n, String unit) {
        return n + " " + unit + (n == 1 ? "" : "s");
    }

    private static Set<Trait> traits(boolean silences) {
        return silences ? Set.of(Trait.SETTINGS, Trait.DESTRUCTIVE) : Set.of(Trait.SETTINGS);
    }

    private OperationScope scope(UUID clusterId, boolean installation) {
        return installation
                ? OperationScope.GLOBAL
                : OperationScope.cluster(clusterId, clusters.environmentOf(clusterId));
    }

    private String where(UUID clusterId, boolean installation) {
        return installation ? " of the installation" : " on " + clusters.labelOf(clusterId);
    }

    private static String verb(boolean before, boolean after) {
        if (before == after) {
            return "Change";
        }
        return after ? "Turn on" : "Turn off";
    }

    /** What the rule says before and after; of a change, only what differs, below what names the rule. */
    private List<DisplayRow> ruleRows(
            UUID clusterId, boolean installation, AlertRuleFacts before, AlertRuleFacts after) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of("Applies to", installation ? "the installation" : clusters.labelOf(clusterId)));
        rows.add(new DisplayRow("Rule", of(before, AlertRuleFacts::name), of(after, AlertRuleFacts::name)));
        addChange(
                rows,
                "Fires when",
                of(before, AlertingGatedOperations::condition),
                of(after, AlertingGatedOperations::condition));
        addChange(rows, "Watches", of(before, this::watched), of(after, this::watched));
        addChange(rows, "Severity", of(before, r -> words(r.severity())), of(after, r -> words(r.severity())));
        List<UUID> kept = before == null ? List.of() : before.channelIds();
        addChange(rows, "Notifies", of(before, r -> notified(kept)), of(after, r -> notified(r.channelsOr(kept))));
        String runbook = before == null ? null : runbook(before.runbookUrl(), "none");
        addChange(
                rows,
                "Runbook",
                runbook,
                of(
                        after,
                        r -> r.runbookUrl() == null
                                ? runbook
                                : runbook(r.runbookUrl(), before == null ? null : "none")));
        addChange(rows, "State", of(before, r -> onOff(r.enabled())), of(after, r -> onOff(r.enabled())));
        return rows;
    }

    private static String runbook(String url, String none) {
        return url == null || url.isBlank() ? none : url;
    }

    private static String of(AlertRuleFacts rule, Function<AlertRuleFacts, String> words) {
        return rule == null ? null : words.apply(rule);
    }

    private static void addChange(List<DisplayRow> rows, String label, String before, String after) {
        if (!Objects.equals(before, after)) {
            rows.add(new DisplayRow(label, before, after));
        }
    }

    private static String condition(AlertRuleFacts rule) {
        String condition = rule.stateCondition() != null
                ? words(rule.stateCondition())
                : rule.metric() + " is " + COMPARATORS.getOrDefault(rule.comparator(), rule.comparator()) + " "
                        + rule.threshold();
        return rule.forSeconds() == 0 ? condition : condition + " for " + rule.forSeconds() + " s";
    }

    private String watched(AlertRuleFacts rule) {
        AlertScope scope = AlertScope.parse(rule.scope(), json);
        List<String> parts = new ArrayList<>();
        addPart(parts, "destinations ", scope.destinationPattern());
        addPart(parts, "subscriptions ", scope.subscriptionPattern());
        addPart(parts, "node ", scope.node());
        addPart(parts, "subjects ", scope.subjectPattern());
        return parts.isEmpty() ? "everything" : String.join(", ", parts);
    }

    private static void addPart(List<String> parts, String label, String value) {
        if (value != null && !value.isBlank()) {
            parts.add(label + value);
        }
    }

    private String notified(List<UUID> channelIds) {
        if (channelIds.isEmpty()) {
            return "nobody";
        }
        Map<UUID, String> names = channels.findAllById(channelIds).stream()
                .collect(Collectors.toMap(NotificationChannelEntity::getId, NotificationChannelEntity::getName));
        return channelIds.stream()
                .map(id -> names.getOrDefault(id, id.toString()))
                .sorted()
                .collect(Collectors.joining(", "));
    }

    private static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    private static String words(String constant) {
        return constant.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /** Whether a channel that is on could deliver less: it is turned off, or sends to another place or as another. */
    private boolean silences(ChannelUpdateParams p) {
        return p.before().enabled()
                && (!p.enabled()
                        || p.secret() != null
                        || !delivery(p.before().kind(), p.before().config())
                                .equals(delivery(p.before().kind(), p.config())));
    }

    /** What decides where a channel sends, so without what only words the message. */
    private String delivery(String kind, String config) {
        if (!EMAIL.equals(kind)) {
            return HAS_URL.contains(kind) ? String.valueOf(url(config)) : "";
        }
        EmailChannelConfig mail = email(config);
        return CanonicalJson.write(new Delivery(
                mail.host(),
                mail.port(),
                mail.security(),
                mail.username(),
                mail.from(),
                mail.to().stream().sorted().toList()));
    }

    private record Delivery(String host, int port, String security, String username, String from, List<String> to) {}

    /** The destination of a kind whose secret is its address: the host of the new one, and nothing of the stored one. */
    private static void addSecretAddress(List<DisplayRow> rows, String kind, String before, String address) {
        if (ADDRESS_IS_SECRET.contains(kind)) {
            rows.add(new DisplayRow("Sends to", before, host(address)));
        }
    }

    /** The rules that notify the channel, each with its cluster: the ones the state key pins. */
    private String rulesNotifying(UUID channelId) {
        List<String> names = rules
                .findAllById(ruleChannels.findByChannelId(channelId).stream()
                        .map(AlertRuleChannelEntity::getRuleId)
                        .toList())
                .stream()
                .map(rule -> rule.getName() + where(rule.getClusterId(), rule.getClusterId() == null))
                .sorted()
                .toList();
        if (names.isEmpty()) {
            return "none";
        }
        String first = names.stream().limit(MAX_NAMED).collect(Collectors.joining(", "));
        return names.size() <= MAX_NAMED ? first : first + " and " + (names.size() - MAX_NAMED) + " more";
    }

    /** Where a channel sends, before and after: of an address only its host, and that the rest changed. */
    private List<DisplayRow> configRows(String kind, String before, String after) {
        if (EMAIL.equals(kind)) {
            return mailRows(email(before), email(after));
        }
        List<DisplayRow> rows = new ArrayList<>();
        // A stored field the kind does not read says nothing about where the channel sends.
        String urlBefore = HAS_URL.contains(kind) ? url(before) : null;
        String urlAfter = HAS_URL.contains(kind) ? url(after) : null;
        if (!Objects.equals(urlBefore, urlAfter)) {
            String from = host(urlBefore);
            String to = host(urlAfter);
            rows.add(new DisplayRow(
                    "Sends to", from, from != null && from.equals(to) ? to + ", at another address" : to));
        }
        return rows;
    }

    private static List<DisplayRow> mailRows(EmailChannelConfig was, EmailChannelConfig is) {
        List<DisplayRow> rows = new ArrayList<>();
        addMail(rows, "Mail server", was, is, m -> m.host() == null ? null : m.host() + ":" + m.port());
        addMail(rows, "Encryption", was, is, m -> m.host() == null ? null : m.security());
        addMail(rows, "Username", was, is, EmailChannelConfig::username);
        addMail(rows, "From", was, is, EmailChannelConfig::from);
        addMail(rows, "Recipients", was, is, m -> m.to().isEmpty() ? null : String.join(", ", m.to()));
        addMail(rows, "Subject prefix", was, is, EmailChannelConfig::subjectPrefix);
        return rows;
    }

    private static void addMail(
            List<DisplayRow> rows,
            String label,
            EmailChannelConfig before,
            EmailChannelConfig after,
            Function<EmailChannelConfig, String> value) {
        addChange(rows, label, before == null ? null : value.apply(before), after == null ? null : value.apply(after));
    }

    private EmailChannelConfig email(String config) {
        return config == null ? null : EmailChannelConfig.parse(config, json);
    }

    private String url(String config) {
        JsonNode url = config == null ? null : json.readTree(config).get("url");
        return url == null || url.isNull() || url.asString().isBlank()
                ? null
                : url.asString().trim();
    }

    private static String host(String url) {
        if (url == null) {
            return null;
        }
        try {
            String host = URI.create(url).getHost();
            return host == null ? "an address that is not valid" : host;
        } catch (IllegalArgumentException _) {
            return "an address that is not valid";
        }
    }
}
