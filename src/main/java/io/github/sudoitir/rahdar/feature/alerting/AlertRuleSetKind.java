package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSetKind.AlertRuleEntry;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleRequest;
import io.github.sudoitir.rahdar.feature.sets.Declared;
import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.Planned.State;
import io.github.sudoitir.rahdar.feature.sets.SetKind;
import io.github.sudoitir.rahdar.feature.sets.SetPlace;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A cluster's alert rules in a set. Rahdar keeps them, so they are planned also while the cluster does not answer. A
 * rule is known by its name, and one that is there already is taken as it is.
 */
@Component
@RequiredArgsConstructor
class AlertRuleSetKind implements SetKind<AlertRuleEntry> {

    private static final String RUNBOOK = "runbookUrl";
    private static final String SCOPE = "scope";
    private static final String THRESHOLD = "METRIC_THRESHOLD";

    /** Said to everyone who may not read every queue, whether or not there is such a rule. */
    static final String NOT_COMPARED =
            "You may not read every queue of this cluster. A rule with this name on queues you may not read is not"
                    + " compared.";

    enum Kind {
        METRIC_THRESHOLD,
        STATE
    }

    enum Severity {
        INFO,
        WARNING,
        CRITICAL
    }

    /**
     * @param scope what it watches, as a whole: a pattern left out of it matches everything
     * @param channels by name; one can be declared in the same set
     */
    record AlertRuleEntry(
            @NotBlank @Size(max = 200) String name,
            @NotNull Kind kind,
            String metric,
            String comparator,
            Double threshold,
            String stateCondition,
            @Min(0) @Max(2_592_000) Integer forSeconds,
            @NotNull Severity severity,
            RuleScope scope,
            Boolean enabled,
            List<String> channels,
            @Size(max = 2000) String runbookUrl) {}

    record RuleScope(String destinationPattern, String subscriptionPattern, String node, String subjectPattern) {}

    private final AlertRuleService service;
    private final AlertRuleRepository rules;
    private final AlertRuleChannelRepository ruleChannels;
    private final NotificationChannelRepository channels;
    private final ClusterAccessGuard access;
    private final PermissionResolver permissions;
    private final ObjectMapper json;

    @Override
    public String section() {
        return "alertRules";
    }

    @Override
    public String noun() {
        return "alert rule";
    }

    @Override
    public int order() {
        return 50;
    }

    @Override
    public Class<AlertRuleEntry> entryType() {
        return AlertRuleEntry.class;
    }

    @Override
    public Set<String> clearable() {
        return Set.of(RUNBOOK, SCOPE);
    }

    @Override
    public String name(AlertRuleEntry entry) {
        return entry.name();
    }

    @Override
    public void check(AlertRuleEntry entry, Mistakes mistakes) {
        if (entry.kind() == Kind.STATE && entry.scope() != null) {
            mistakes.add(SCOPE, "A state rule watches the whole cluster, so it has no scope. Remove it.");
        }
    }

    /**
     * What is there on one cluster: the rules the caller may see by name, and the channels each notifies.
     *
     * @param channelNames null when the caller may not know them
     */
    private record Stored(
            String system,
            Map<String, List<AlertRuleEntity>> rules,
            Map<UUID, List<UUID>> notified,
            Map<UUID, String> channelNames) {}

    @Override
    public List<Planned> plan(SetPlace place, List<Declared<AlertRuleEntry>> entries) {
        UUID clusterId = place.clusterId();
        if (!access.holds(clusterId, AlertPermissions.ALERT_READ)) {
            Planned unread = Planned.unreadable(
                    "You may not read the alert rules of this cluster, so nothing is said about them.",
                    needs(AlertPermissions.ALERT_READ) + " on this cluster.");
            return entries.stream().map(_ -> unread).toList();
        }
        List<AlertRuleEntity> seen = rules.findByClusterId(clusterId).stream()
                .filter(rule -> service.seen(clusterId, rule))
                .toList();
        // The channels are the installation's, so their names are only for who may read them there.
        Map<UUID, String> names = permissions.can(AlertPermissions.ALERT_READ)
                ? channels.findAllByOrderByName().stream()
                        .collect(Collectors.toMap(NotificationChannelEntity::getId, NotificationChannelEntity::getName))
                : null;
        Stored stored = new Stored(
                service.systemOf(clusterId),
                seen.stream().collect(Collectors.groupingBy(AlertRuleEntity::getName)),
                ruleChannels
                        .findByRuleIdIn(
                                seen.stream().map(AlertRuleEntity::getId).toList())
                        .stream()
                        .collect(Collectors.groupingBy(
                                AlertRuleChannelEntity::getRuleId,
                                Collectors.mapping(AlertRuleChannelEntity::getChannelId, Collectors.toList()))),
                names);
        boolean mayWrite = access.holds(clusterId, AlertPermissions.ALERT_WRITE);
        boolean seesAll = access.mayOnAll(clusterId, ResourceType.SUBSCRIPTION, "#", Permissions.SUBSCRIPTION_READ);
        return entries.stream()
                .map(declared -> plan(place, declared, stored, mayWrite))
                .map(planned -> seesAll ? planned : planned.noting(NOT_COMPARED))
                .toList();
    }

    private Planned plan(SetPlace place, Declared<AlertRuleEntry> declared, Stored stored, boolean mayWrite) {
        AlertRuleEntry entry = declared.entry();
        List<AlertRuleEntity> found = stored.rules().getOrDefault(entry.name(), List.of());
        if (found.size() > 1) {
            return Planned.blocked(
                    List.of(),
                    found.size() + " rules on this cluster have this name. Rename all but one, then plan again.");
        }
        AlertRuleEntity rule = found.isEmpty() ? null : found.getFirst();
        AlertRuleRequest wanted = merged(declared, rule);
        List<UUID> notified = rule == null ? List.of() : stored.notified().getOrDefault(rule.getId(), List.of());
        String observed = rule == null
                ? null
                : Facts.of(rule, rule.isEnabled(), json) + " "
                        + notified.stream().sorted().toList();
        AlertRuleEntity checked;
        try {
            checked = service.checked(place.clusterId(), stored.system(), wanted);
        } catch (IllegalArgumentException | ConflictException e) {
            Planned refused = Planned.blocked(
                            changes(entry, rule, Facts.of(wanted, json), notified, stored),
                            "The rule would be refused: " + e.getMessage())
                    .observing(observed);
            return mayWrite ? refused : refused.lacking(needs(AlertPermissions.ALERT_WRITE) + " on this cluster.");
        }
        // What a save would store, which is not always what was asked for.
        List<Change> changes = changes(entry, rule, Facts.of(checked, wanted.enabled(), json), notified, stored);
        Planned planned = compared(place, entry, rule == null, changes, stored).observing(observed);
        if (planned.missing() != null || planned.state() == State.UNCHANGED) {
            return planned;
        }
        if (!mayWrite) {
            return planned.lacking(needs(AlertPermissions.ALERT_WRITE) + " on this cluster.");
        }
        return service.seen(place.clusterId(), checked)
                ? planned
                : planned.lacking(needs(Permissions.SUBSCRIPTION_READ) + " on every queue the rule watches.");
    }

    private static Planned compared(
            SetPlace place, AlertRuleEntry entry, boolean fresh, List<Change> changes, Stored stored) {
        if (entry.channels() != null && stored.channelNames() == null) {
            return new Planned(
                    State.UNKNOWN,
                    changes,
                    "You may not read notification channels, so it is not known which ones the rule has. Leave channels"
                            + " out to plan the rest.",
                    List.of(),
                    List.of(),
                    null,
                    needs(AlertPermissions.ALERT_READ) + " on the whole installation.");
        }
        if (changes.isEmpty()) {
            return Planned.unchanged(List.of());
        }
        List<String> missing = entry.channels() == null
                ? List.of()
                : entry.channels().stream()
                        .filter(name -> !stored.channelNames().containsValue(name))
                        .filter(name -> !place.declares().test(ChannelSetKind.SECTION, name))
                        .distinct()
                        .toList();
        if (!missing.isEmpty()) {
            return Planned.blocked(
                    changes,
                    "There is no channel named " + String.join(", ", missing)
                            + ". Declare it under channels, or correct the name.");
        }
        return fresh
                ? Planned.create(changes, List.of(), "alert-rule.create")
                : Planned.change(changes, List.of(), List.of("alert-rule.update"));
    }

    private static String needs(String permission) {
        return "You need " + permission;
    }

    /** The rule as it would be: what the entry leaves out stays. A rule of another kind keeps no condition. */
    private AlertRuleRequest merged(Declared<AlertRuleEntry> declared, AlertRuleEntity rule) {
        AlertRuleEntry entry = declared.entry();
        String kind = entry.kind().name();
        boolean same = rule != null && kind.equals(rule.getKind());
        boolean threshold = same && THRESHOLD.equals(kind);
        String scope = entry.scope() != null ? json.writeValueAsString(entry.scope()) : null;
        if (entry.scope() == null && rule != null && !declared.cleared().contains(SCOPE)) {
            scope = rule.getScope();
        }
        String runbook = entry.runbookUrl();
        if (runbook == null && rule != null) {
            // To an update, null says to keep it and empty text to take it away.
            runbook = declared.cleared().contains(RUNBOOK) ? "" : rule.getRunbookUrl();
        }
        return new AlertRuleRequest(
                entry.name(),
                kind,
                or(entry.metric(), threshold ? rule.getMetric() : null),
                or(entry.comparator(), threshold ? rule.getComparator() : null),
                or(entry.threshold(), threshold ? rule.getThreshold() : null),
                or(entry.stateCondition(), same && !threshold ? rule.getStateCondition() : null),
                or(entry.forSeconds(), rule == null ? 0 : rule.getForSeconds()),
                entry.severity().name(),
                scope,
                or(entry.enabled(), rule == null || rule.isEnabled()),
                null,
                runbook);
    }

    private static <T> T or(T declared, T stored) {
        return declared == null ? stored : declared;
    }

    /** What a rule says, whether it is stored or would be. */
    private record Facts(
            String kind,
            String metric,
            String comparator,
            String threshold,
            String stateCondition,
            Integer forSeconds,
            String severity,
            AlertScope scope,
            Boolean enabled,
            String runbookUrl) {

        static final Facts NONE = new Facts(null, null, null, null, null, null, null, AlertScope.NONE, null, null);

        static Facts of(AlertRuleEntity rule, boolean enabled, ObjectMapper json) {
            return new Facts(
                    rule.getKind(),
                    rule.getMetric(),
                    rule.getComparator(),
                    shown(rule.getThreshold()),
                    rule.getStateCondition(),
                    rule.getForSeconds(),
                    rule.getSeverity(),
                    AlertScope.parse(rule.getScope(), json),
                    enabled,
                    rule.getRunbookUrl());
        }

        static Facts of(AlertRuleRequest rule, ObjectMapper json) {
            return new Facts(
                    rule.kind(),
                    rule.metric(),
                    rule.comparator(),
                    shown(rule.threshold()),
                    rule.stateCondition(),
                    rule.forSeconds(),
                    rule.severity(),
                    AlertScope.parse(rule.scope(), json),
                    rule.enabled(),
                    rule.runbookUrl());
        }
    }

    private List<Change> changes(
            AlertRuleEntry entry, AlertRuleEntity rule, Facts then, List<UUID> notified, Stored stored) {
        Facts now = rule == null ? Facts.NONE : Facts.of(rule, rule.isEnabled(), json);
        List<Change> changes = new ArrayList<>();
        differ(changes, "kind", now.kind(), then.kind());
        differ(changes, "metric", now.metric(), then.metric());
        differ(changes, "comparator", now.comparator(), then.comparator());
        differ(changes, "threshold", now.threshold(), then.threshold());
        differ(changes, "stateCondition", now.stateCondition(), then.stateCondition());
        differ(changes, "forSeconds", now.forSeconds(), then.forSeconds());
        differ(changes, "severity", now.severity(), then.severity());
        differ(
                changes,
                "scope.destinationPattern",
                now.scope().destinationPattern(),
                then.scope().destinationPattern());
        differ(
                changes,
                "scope.subscriptionPattern",
                now.scope().subscriptionPattern(),
                then.scope().subscriptionPattern());
        differ(changes, "scope.node", now.scope().node(), then.scope().node());
        differ(
                changes,
                "scope.subjectPattern",
                now.scope().subjectPattern(),
                then.scope().subjectPattern());
        differ(changes, "enabled", now.enabled(), then.enabled());
        if (entry.channels() != null && stored.channelNames() != null) {
            differ(
                    changes,
                    "channels",
                    listed(notified.stream()
                            .map(stored.channelNames()::get)
                            .filter(Objects::nonNull)
                            .toList()),
                    listed(entry.channels()));
        }
        differ(changes, RUNBOOK, now.runbookUrl(), then.runbookUrl());
        return changes;
    }

    private static void differ(List<Change> changes, String field, Object before, Object after) {
        String was = text(before);
        String is = text(after);
        if (!Objects.equals(was, is)) {
            changes.add(new Change(field, was, is));
        }
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }

    private static String shown(Double number) {
        return number == null
                ? null
                : BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
    }

    private static String listed(List<String> names) {
        return names.stream().distinct().sorted().collect(Collectors.joining(", "));
    }
}
