package io.github.sudoitir.rahdar.feature.alerting;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.alerting.AlertRuleService.AlertRuleCreateParams;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleService.AlertRuleDeleteParams;
import io.github.sudoitir.rahdar.feature.alerting.AlertRuleService.AlertRuleUpdateParams;
import io.github.sudoitir.rahdar.feature.alerting.MaintenanceWindows.MaintenanceStartParams;
import io.github.sudoitir.rahdar.feature.alerting.NotificationChannelService.ChannelCreateParams;
import io.github.sudoitir.rahdar.feature.alerting.NotificationChannelService.ChannelDeleteParams;
import io.github.sudoitir.rahdar.feature.alerting.NotificationChannelService.ChannelUpdateParams;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.MaintenanceRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.NotificationChannelRequest;
import io.github.sudoitir.rahdar.kernel.gate.InputRules;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** The changes to alert rules and notification channels that can be run by their type. */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
class AlertingPublishedOperations {

    private static final String REACHED =
            "The id of the cluster of the rule, or of any cluster for a rule of the installation.";
    private static final String RULE = "The id of the rule.";
    private static final String CHANNEL = "The id of the channel.";
    private static final String CONFIG =
            "A JSON object with what the kind needs, such as url, or host, port, from and to.";

    enum RuleKind {
        METRIC_THRESHOLD,
        STATE
    }

    enum Comparator {
        GT,
        GTE,
        LT,
        LTE,
        EQ,
        NE
    }

    enum Severity {
        INFO,
        WARNING,
        CRITICAL
    }

    enum ChannelKind {
        WEBHOOK,
        SLACK,
        EMAIL,
        TEAMS,
        PAGERDUTY
    }

    record RuleInput(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "METRIC_THRESHOLD needs metric, comparator and threshold." + " STATE needs stateCondition.")
            RuleKind kind,

            String metric,
            Comparator comparator,
            Double threshold,
            String stateCondition,

            @Schema(description = "How long it must hold before the alert fires. 0 when absent.")
            Integer forSeconds,

            @Schema(requiredMode = REQUIRED) Severity severity,

            @Schema(description = "What a threshold rule watches. Everything when absent.")
            AlertScope scope,

            @Schema(
                    description = "The ids of the channels it notifies. When absent, a new rule notifies none and a"
                            + " changed one keeps those it has.")
            List<UUID> channelIds,

            @Schema(
                    description =
                            "The http or https address of what to do about its alerts. When absent, a changed rule"
                                    + " keeps the one it has; an empty one removes it.")
            String runbookUrl) {}

    record MaintenanceStartInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the cluster.")
            UUID clusterId,

            @Schema(description = "When it starts. Now when absent.")
            Instant startsAt,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many minutes it lasts, at most 43200, which is 30 days.")
            long minutes,

            @Schema(description = "The subscriptions it covers; * is any run of characters. Every alert when absent.")
            String subscriptionPattern,

            @Schema(requiredMode = REQUIRED) String reason) {}

    record RuleCreateInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the cluster.")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) RuleInput rule,

            @Schema(description = "Whether it is on. True when absent.")
            Boolean enabled) {}

    record RuleUpdateInput(
            @Schema(requiredMode = REQUIRED, description = REACHED)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = RULE)
            UUID ruleId,

            @Schema(requiredMode = REQUIRED, description = "The whole rule as it is afterwards.")
            RuleInput rule,

            @Schema(requiredMode = REQUIRED) Boolean enabled) {}

    record RuleDeleteInput(
            @Schema(requiredMode = REQUIRED, description = REACHED)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = RULE)
            UUID ruleId) {}

    record ChannelCreateInput(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED) ChannelKind kind,

            @Schema(description = CONFIG) String config,

            @Schema(description = "The webhook address, signing secret, routing key or password of the kind.")
            String secret,

            @Schema(requiredMode = REQUIRED) Boolean enabled) {}

    record ChannelUpdateInput(
            @Schema(requiredMode = REQUIRED, description = CHANNEL)
            UUID channelId,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "The kind it has, which cannot change.")
            ChannelKind kind,

            @Schema(description = CONFIG) String config,

            @Schema(description = "The stored one stays when absent.")
            String secret,

            @Schema(requiredMode = REQUIRED) Boolean enabled) {}

    record ChannelDeleteInput(
            @Schema(requiredMode = REQUIRED, description = CHANNEL)
            UUID channelId) {}

    private final ObjectMapper json;
    private final Validator validator;

    @Bean
    PublishedOperation<RuleCreateInput, AlertRuleCreateParams> publishedAlertRuleCreate(AlertRuleService rules) {
        return new PublishedDeclaration<>(
                AlertRuleCreateParams.class,
                RuleCreateInput.class,
                "Adds an alert rule to a cluster.",
                i -> rules.planCreate(i.clusterId(), request(i.rule(), !Boolean.FALSE.equals(i.enabled()))));
    }

    @Bean
    PublishedOperation<RuleUpdateInput, AlertRuleUpdateParams> publishedAlertRuleUpdate(AlertRuleService rules) {
        return new PublishedDeclaration<>(
                AlertRuleUpdateParams.class,
                RuleUpdateInput.class,
                "Replaces an alert rule, or turns it on or off. A rule that is off alerts nobody.",
                i -> rules.planUpdate(i.clusterId(), i.ruleId(), request(i.rule(), i.enabled())));
    }

    @Bean
    PublishedOperation<RuleDeleteInput, AlertRuleDeleteParams> publishedAlertRuleDelete(AlertRuleService rules) {
        return new PublishedDeclaration<>(
                AlertRuleDeleteParams.class,
                RuleDeleteInput.class,
                "Deletes an alert rule. What it has firing ends; the history of its alerts stays.",
                i -> rules.planDelete(i.clusterId(), i.ruleId()));
    }

    @Bean
    PublishedOperation<MaintenanceStartInput, MaintenanceStartParams> publishedMaintenanceStart(
            MaintenanceWindows windows) {
        return new PublishedDeclaration<>(
                MaintenanceStartParams.class,
                MaintenanceStartInput.class,
                "Starts maintenance on a cluster: its alerts are recorded and not sent until it ends.",
                i -> windows.planStart(
                        i.clusterId(),
                        InputRules.checked(
                                validator,
                                new MaintenanceRequest(
                                        i.startsAt(), i.minutes(), i.subscriptionPattern(), i.reason()))));
    }

    @Bean
    PublishedOperation<ChannelCreateInput, ChannelCreateParams> publishedNotificationChannelCreate(
            NotificationChannelService channels) {
        return new PublishedDeclaration<>(
                ChannelCreateParams.class,
                ChannelCreateInput.class,
                "Adds a notification channel that alert rules can notify.",
                i -> channels.planCreate(InputRules.checked(
                        validator,
                        new NotificationChannelRequest(
                                i.name(), i.kind().name(), i.config(), i.secret(), i.enabled()))));
    }

    @Bean
    PublishedOperation<ChannelUpdateInput, ChannelUpdateParams> publishedNotificationChannelUpdate(
            NotificationChannelService channels) {
        return new PublishedDeclaration<>(
                ChannelUpdateParams.class,
                ChannelUpdateInput.class,
                "Replaces what a notification channel is called and where it sends, or turns it on or off.",
                i -> channels.planUpdate(
                        i.channelId(),
                        InputRules.checked(
                                validator,
                                new NotificationChannelRequest(
                                        i.name(), i.kind().name(), i.config(), i.secret(), i.enabled()))));
    }

    @Bean
    PublishedOperation<ChannelDeleteInput, ChannelDeleteParams> publishedNotificationChannelDelete(
            NotificationChannelService channels) {
        return new PublishedDeclaration<>(
                ChannelDeleteParams.class,
                ChannelDeleteInput.class,
                "Deletes a notification channel and its delivery log. The rules that notify it no longer do.",
                i -> channels.planDelete(i.channelId()));
    }

    private AlertRuleRequest request(RuleInput rule, boolean enabled) {
        return InputRules.checked(
                validator,
                new AlertRuleRequest(
                        rule.name(),
                        rule.kind().name(),
                        rule.metric(),
                        rule.comparator() == null ? null : rule.comparator().name(),
                        rule.threshold(),
                        rule.stateCondition(),
                        rule.forSeconds() == null ? 0 : rule.forSeconds(),
                        rule.severity().name(),
                        rule.scope() == null ? null : json.writeValueAsString(rule.scope()),
                        enabled,
                        rule.channelIds(),
                        rule.runbookUrl()));
    }
}
