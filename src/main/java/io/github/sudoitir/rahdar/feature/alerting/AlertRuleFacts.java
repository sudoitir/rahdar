package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleRequest;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.ObjectMapper;

/**
 * Everything an alert rule says, as the approval gate holds it.
 *
 * @param threshold as text, because the gate's written form has no floating-point numbers
 * @param scope the stored JSON, or {@code null} when it watches everything
 * @param channelIds sorted, so the same channels are the same facts; {@code null} in what a change asks for when the
 *     rule keeps the channels it has
 * @param runbookUrl {@code null} when it has none; in what a change asks for, {@code null} keeps the one it has and an
 *     empty one removes it
 */
record AlertRuleFacts(
        String name,
        String kind,
        String metric,
        String comparator,
        String threshold,
        String stateCondition,
        int forSeconds,
        String severity,
        String scope,
        boolean enabled,
        List<UUID> channelIds,
        String runbookUrl) {

    static AlertRuleFacts of(AlertRuleEntity rule, boolean enabled, List<UUID> channelIds) {
        return new AlertRuleFacts(
                rule.getName(),
                rule.getKind(),
                rule.getMetric(),
                rule.getComparator(),
                rule.getThreshold() == null
                        ? null
                        : BigDecimal.valueOf(rule.getThreshold())
                                .stripTrailingZeros()
                                .toPlainString(),
                rule.getStateCondition(),
                rule.getForSeconds(),
                rule.getSeverity(),
                rule.getScope(),
                enabled,
                channelIds == null
                        ? null
                        : channelIds.stream().distinct().sorted().toList(),
                rule.getRunbookUrl());
    }

    AlertRuleRequest toRequest() {
        return new AlertRuleRequest(
                name,
                kind,
                metric,
                comparator,
                threshold == null ? null : Double.valueOf(threshold),
                stateCondition,
                forSeconds,
                severity,
                scope,
                enabled,
                channelIds,
                runbookUrl);
    }

    /** What makes the rule fire, and for what. */
    private record Watch(
            String kind,
            String metric,
            String comparator,
            String threshold,
            String stateCondition,
            int forSeconds,
            AlertScope scope) {}

    /** Whether alerts someone gets with these facts could stop with {@code after}: any other condition can miss one. */
    boolean silencedBy(AlertRuleFacts after, ObjectMapper json) {
        return enabled
                && (!after.enabled || !after.channelsOr(channelIds).containsAll(channelIds) || !watchesAs(after, json));
    }

    /** The channels it notifies, which are {@code kept} when a change does not name any. */
    List<UUID> channelsOr(List<UUID> kept) {
        return channelIds == null ? kept : channelIds;
    }

    /** Whether both fire for the same things, however their JSON and their Unicode are written. */
    boolean watchesAs(AlertRuleFacts other, ObjectMapper json) {
        return CanonicalJson.write(watch(json)).equals(CanonicalJson.write(other.watch(json)));
    }

    private Watch watch(ObjectMapper json) {
        AlertScope parsed = AlertScope.parse(scope, json);
        return new Watch(
                kind,
                metric,
                comparator,
                threshold,
                stateCondition,
                forSeconds,
                new AlertScope(
                        blankToNull(parsed.destinationPattern()),
                        blankToNull(parsed.subscriptionPattern()),
                        blankToNull(parsed.node()),
                        blankToNull(parsed.subjectPattern())));
    }

    private static String blankToNull(String pattern) {
        return pattern == null || pattern.isBlank() ? null : pattern;
    }

    /**
     * These facts with the texts of {@code stored} where only the Unicode form differs. A held change is kept
     * normalised, and must not rename, or stop matching, what it did not mean to change.
     */
    AlertRuleFacts spelledAs(AlertRuleFacts stored, ObjectMapper json) {
        return new AlertRuleFacts(
                Spelling.keep(name, stored.name),
                kind,
                metric,
                comparator,
                threshold,
                stateCondition,
                forSeconds,
                severity,
                scope == null || stored.scope == null ? scope : Spelling.keepJson(scope, stored.scope, json),
                enabled,
                channelIds,
                runbookUrl);
    }
}
