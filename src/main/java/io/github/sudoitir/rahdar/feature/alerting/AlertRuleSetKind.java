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
import io.github.sudoitir.rahdar.feature.sets.SetKind;
import io.github.sudoitir.rahdar.feature.sets.SetPlace;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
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

    /** What is there on one cluster: the rules the caller may see by name, and the channels each notifies. */
    private record Stored(
            Map<String, List<AlertRuleEntity>> rules, Map<UUID, List<UUID>> notified, Map<UUID, String> channelNames) {}

    @Override
    public List<Planned> plan(SetPlace place, List<Declared<AlertRuleEntry>> entries) {
        UUID clusterId = place.clusterId();
        if (!access.holds(clusterId, AlertPermissions.ALERT_READ)) {
            Planned unread = Planned.forbidden(
                    List.of(),
                    "You may not read the alert rules of this cluster. Ask for " + AlertPermissions.ALERT_READ + ".");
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
        return entries.stream()
                .map(declared -> plan(place, declared, stored, mayWrite))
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
        if (entry.channels() != null && stored.channelNames() == null) {
            return Planned.forbidden(
                    List.of(),
                    "You may not read notification channels. Ask for " + AlertPermissions.ALERT_READ
                            + " on the whole installation, or leave channels out.");
        }
        AlertRuleEntity rule = found.isEmpty() ? null : found.getFirst();
        AlertRuleRequest wanted = merged(declared, rule);
        List<Change> changes = changes(entry, rule, wanted, stored);
        AlertRuleEntity checked;
        try {
            checked = service.checked(place.clusterId(), wanted);
        } catch (IllegalArgumentException | ConflictException e) {
            return mayWrite
                    ? Planned.blocked(changes, "The rule would be refused: " + e.getMessage())
                    : lacking(changes, AlertPermissions.ALERT_WRITE + " on this cluster.");
        }
        if (!service.seen(place.clusterId(), checked)) {
            return lacking(changes, Permissions.SUBSCRIPTION_READ + " on every queue the rule watches.");
        }
        if (changes.isEmpty()) {
            return Planned.unchanged();
        }
        if (!mayWrite) {
            return lacking(changes, AlertPermissions.ALERT_WRITE + " on this cluster.");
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
        return rule == null
                ? Planned.create(changes, List.of(), "alert-rule.create")
                : Planned.change(changes, List.of(), List.of("alert-rule.update"));
    }

    private static Planned lacking(List<Change> changes, String needed) {
        return Planned.forbidden(changes, "You need " + needed);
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
        if (runbook == null && rule != null && !declared.cleared().contains(RUNBOOK)) {
            runbook = rule.getRunbookUrl();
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

    private List<Change> changes(AlertRuleEntry entry, AlertRuleEntity rule, AlertRuleRequest wanted, Stored stored) {
        List<Change> changes = new ArrayList<>();
        boolean fresh = rule == null;
        differ(changes, "kind", fresh ? null : rule.getKind(), wanted.kind());
        differ(changes, "metric", fresh ? null : rule.getMetric(), wanted.metric());
        differ(changes, "comparator", fresh ? null : rule.getComparator(), wanted.comparator());
        differ(changes, "threshold", fresh ? null : shown(rule.getThreshold()), shown(wanted.threshold()));
        differ(changes, "stateCondition", fresh ? null : rule.getStateCondition(), wanted.stateCondition());
        differ(changes, "forSeconds", fresh ? null : rule.getForSeconds(), wanted.forSeconds());
        differ(changes, "severity", fresh ? null : rule.getSeverity(), wanted.severity());
        AlertScope now = AlertScope.parse(fresh ? null : rule.getScope(), json);
        AlertScope then = AlertScope.parse(wanted.scope(), json);
        differ(changes, "scope.destinationPattern", now.destinationPattern(), then.destinationPattern());
        differ(changes, "scope.subscriptionPattern", now.subscriptionPattern(), then.subscriptionPattern());
        differ(changes, "scope.node", now.node(), then.node());
        differ(changes, "scope.subjectPattern", now.subjectPattern(), then.subjectPattern());
        differ(changes, "enabled", fresh ? null : rule.isEnabled(), wanted.enabled());
        if (entry.channels() != null) {
            List<UUID> notified = fresh ? List.of() : stored.notified().getOrDefault(rule.getId(), List.of());
            differ(
                    changes,
                    "channels",
                    listed(notified.stream()
                            .map(stored.channelNames()::get)
                            .filter(Objects::nonNull)
                            .toList()),
                    listed(entry.channels()));
        }
        differ(changes, RUNBOOK, fresh ? null : rule.getRunbookUrl(), wanted.runbookUrl());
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
