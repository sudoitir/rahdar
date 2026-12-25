package io.github.sudoitir.rahdar.feature.alerting.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The alerting read/write API (alerting spec, ADR-0035, ADR-0036). */
public final class AlertViews {

    private AlertViews() {}

    public record AlertRuleView(
            @Schema(requiredMode = REQUIRED) UUID id,

            @Schema(nullable = true, description = "Null for an installation-scoped rule (ADR-0135)")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String kind,
            @Schema(nullable = true) String metric,
            @Schema(nullable = true) String comparator,
            @Schema(nullable = true) Double threshold,
            @Schema(nullable = true) String stateCondition,
            @Schema(requiredMode = REQUIRED) int forSeconds,
            @Schema(requiredMode = REQUIRED) String severity,
            @Schema(nullable = true) String scope,
            @Schema(requiredMode = REQUIRED) boolean enabled,
            @Schema(requiredMode = REQUIRED) List<UUID> channelIds,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "False when the rule watches a plugin metric whose plugin is not running")
            boolean sourceAvailable,

            @Schema(requiredMode = REQUIRED) Instant createdAt,
            @Schema(requiredMode = REQUIRED) Instant updatedAt,

            @Schema(nullable = true, description = "Where the people it pages find what to do.")
            String runbookUrl) {}

    /** A metric a running plugin publishes, which a threshold rule may watch (ADR-0113). */
    public record PluginMetricView(
            @Schema(requiredMode = REQUIRED) String metric,
            @Schema(requiredMode = REQUIRED) String plugin,
            @Schema(requiredMode = REQUIRED) String description,
            @Schema(requiredMode = REQUIRED) String unit,
            @Schema(requiredMode = REQUIRED) String subject) {}

    /** {@code POST}/{@code PUT} a rule. Exactly one of the threshold fields or {@code stateCondition} must be set. */
    public record AlertRuleRequest(
            @NotBlank String name,
            @NotBlank String kind,
            String metric,
            String comparator,
            Double threshold,
            String stateCondition,
            int forSeconds,
            @NotBlank String severity,
            String scope,
            boolean enabled,

            @Schema(description = "Where its alerts are sent. An update without it keeps the channels the rule has.")
            List<UUID> channelIds,

            @Size(max = 2000) @Schema(
                    description =
                            "An http or https address. An update without it keeps the one the rule has; an empty one removes it.")
            String runbookUrl) {

        public AlertRuleRequest(
                String name,
                String kind,
                String metric,
                String comparator,
                Double threshold,
                String stateCondition,
                int forSeconds,
                String severity,
                String scope,
                boolean enabled,
                List<UUID> channelIds) {
            this(
                    name,
                    kind,
                    metric,
                    comparator,
                    threshold,
                    stateCondition,
                    forSeconds,
                    severity,
                    scope,
                    enabled,
                    channelIds,
                    null);
        }
    }

    /** How a week compares with the one before, the order they are listed in. */
    public enum WeekChange {
        NEW,
        WORSE,
        SAME,
        NOT_KNOWN,
        BETTER,
        GONE
    }

    /**
     * One rule on one subject.
     *
     * @param firingsBefore how often it fired the week before; null when that is not known
     * @param openSeq the alert that still fires; null when none does
     */
    public record AlertWeekRow(
            @Schema(nullable = true, description = "Null for an installation-scoped rule")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) UUID ruleId,
            @Schema(requiredMode = REQUIRED) String ruleName,
            @Schema(requiredMode = REQUIRED) String subjectKey,
            @Schema(requiredMode = REQUIRED) String severity,
            @Schema(requiredMode = REQUIRED) long firings,
            @Schema(nullable = true) Long firingsBefore,
            @Schema(requiredMode = REQUIRED) long seconds,
            @Schema(nullable = true) Long secondsBefore,
            @Schema(nullable = true) Long openSeq,
            @Schema(requiredMode = REQUIRED) WeekChange change) {}

    /**
     * @param comparable whether the history reaches back past the week before
     * @param more whether there were more than are listed
     */
    public record AlertWeekView(
            @Schema(requiredMode = REQUIRED) Instant from,
            @Schema(requiredMode = REQUIRED) Instant to,
            @Schema(requiredMode = REQUIRED) boolean comparable,
            @Schema(requiredMode = REQUIRED) boolean more,
            @Schema(requiredMode = REQUIRED) List<AlertWeekRow> rows) {}

    /** @param subscription the subscription it is about; null when it is about something else */
    public record AlertStartView(
            @Schema(requiredMode = REQUIRED) long seq,

            @Schema(nullable = true, description = "Null for an installation-scoped rule")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String ruleName,
            @Schema(nullable = true) String subscription,
            @Schema(requiredMode = REQUIRED) String severity,
            @Schema(requiredMode = REQUIRED) Instant startedAt) {}

    /**
     * @param more whether more started than are listed
     * @param alerts newest first
     */
    public record AlertStartsView(
            @Schema(requiredMode = REQUIRED) boolean more,
            @Schema(requiredMode = REQUIRED) List<AlertStartView> alerts) {}

    public record AlertFiringView(
            @Schema(requiredMode = REQUIRED) long seq,
            @Schema(requiredMode = REQUIRED) UUID ruleId,

            @Schema(nullable = true, description = "Null for an installation-scoped rule (ADR-0135)")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String ruleName,
            @Schema(requiredMode = REQUIRED) String subjectKey,
            @Schema(requiredMode = REQUIRED) String severity,
            @Schema(nullable = true) Double value,
            @Schema(requiredMode = REQUIRED) Instant startedAt,
            @Schema(nullable = true) Instant resolvedAt,
            @Schema(nullable = true) Instant acknowledgedAt,

            @Schema(nullable = true, description = "Who has it: the last one who acknowledged it.")
            String acknowledgedBy,

            @Schema(
                    nullable = true,
                    description = "Why it ended without its condition ending: RULE_DISABLED or RULE_DELETED.")
            String closedBecause,

            @Schema(
                    nullable = true,
                    description =
                            "Since when it is not sent, because of maintenance; absent once it was, or when it never was held.")
            Instant heldSince) {

        public AlertFiringView(
                long seq,
                UUID ruleId,
                UUID clusterId,
                String ruleName,
                String subjectKey,
                String severity,
                Double value,
                Instant startedAt,
                Instant resolvedAt) {
            this(
                    seq,
                    ruleId,
                    clusterId,
                    ruleName,
                    subjectKey,
                    severity,
                    value,
                    startedAt,
                    resolvedAt,
                    null,
                    null,
                    null,
                    null);
        }
    }

    /** What an alert is about, as far as its key says: a subscription, a node, both, or something else in words. */
    public record AlertSubjectView(
            @Schema(requiredMode = REQUIRED, description = "It in words.")
            String label,

            @Schema(nullable = true) String subscription,
            @Schema(nullable = true) UUID nodeId) {}

    /** One thing somebody did with an alert. {@code kind} is NOTE, ACKNOWLEDGED or RELEASED. */
    public record AlertNoteView(
            @Schema(requiredMode = REQUIRED) long id,
            @Schema(requiredMode = REQUIRED) Instant at,
            @Schema(requiredMode = REQUIRED) String kind,
            @Schema(requiredMode = REQUIRED) String author,
            @Schema(nullable = true) String text) {}

    /**
     * One alert with what the person it woke needs first.
     *
     * @param rule null when the rule is deleted
     * @param owner the team that owns the subscription, or null
     * @param earlier the last times the rule fired for the same subject, newest first
     */
    public record AlertDetailView(
            @Schema(requiredMode = REQUIRED) AlertFiringView alert,
            @Schema(requiredMode = REQUIRED) AlertSubjectView subject,
            @Schema(nullable = true) AlertRuleView rule,
            @Schema(nullable = true) String owner,
            @Schema(requiredMode = REQUIRED) List<AlertNoteView> notes,
            @Schema(requiredMode = REQUIRED) List<AlertFiringView> earlier) {}

    public record AcknowledgeRequest(@Size(max = 4000) String note) {}

    public record NoteRequest(@NotBlank @Size(max = 4000) String text) {}

    /**
     * @param boundRuleCount how many rules route to this channel — what deleting it would silence
     * @param health the channel's recent delivery record, or null before its first delivery
     */
    public record NotificationChannelView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String kind,
            @Schema(requiredMode = REQUIRED) String config,
            @Schema(requiredMode = REQUIRED) boolean enabled,
            @Schema(requiredMode = REQUIRED) boolean hasSecret,
            @Schema(requiredMode = REQUIRED) long boundRuleCount,
            @Schema(nullable = true) ChannelHealthView health) {}

    /**
     * A channel's delivery record (ADR-0105 D6).
     *
     * @param lastState {@code PENDING}, {@code SENT} or {@code DEAD} — of the newest delivery
     * @param lastError the newest delivery's last error, if it has one
     */
    public record ChannelHealthView(
            @Schema(requiredMode = REQUIRED) String lastState,
            @Schema(requiredMode = REQUIRED) Instant lastCreatedAt,
            @Schema(nullable = true) Instant lastDeliveredAt,
            @Schema(nullable = true) String lastError,
            @Schema(requiredMode = REQUIRED) long pending,
            @Schema(requiredMode = REQUIRED) long failedLast24h,
            @Schema(requiredMode = REQUIRED) long sentLast24h) {}

    /** One entry of a channel's delivery log. {@code summary} is the notification's title line. A notice has a
     * {@code source} (the plugin that sent it, or {@code approvals} for one about an approval request) and no rule. */
    public record AlertDeliveryView(
            @Schema(requiredMode = REQUIRED) long seq,
            @Schema(nullable = true) UUID ruleId,
            @Schema(requiredMode = REQUIRED) String kind,
            @Schema(nullable = true) String source,
            @Schema(requiredMode = REQUIRED) String summary,
            @Schema(requiredMode = REQUIRED) String state,
            @Schema(requiredMode = REQUIRED) int attempts,
            @Schema(nullable = true) String lastError,
            @Schema(requiredMode = REQUIRED) Instant createdAt,
            @Schema(requiredMode = REQUIRED) Instant nextAttemptAt,
            @Schema(nullable = true) Instant deliveredAt) {}

    /**
     * A test of a configuration that need not be saved (ADR-0105 D6). With {@code channelId} and a
     * blank {@code secret}, the channel's stored secret is used, so editing a channel never needs
     * its secret re-entered to test it.
     */
    public record ChannelTestRequest(
            @Schema(nullable = true) UUID channelId,
            @NotBlank String kind,
            String config,
            String secret) {}

    /**
     * @param delivered the receiver accepted the notification
     * @param permanent when not delivered: retrying the same configuration would fail the same way
     * @param error the receiver's or the transport's stated cause, when not delivered
     */
    public record ChannelTestResultView(
            @Schema(requiredMode = REQUIRED) boolean delivered,
            @Schema(requiredMode = REQUIRED) boolean permanent,
            @Schema(nullable = true) String error,
            @Schema(requiredMode = REQUIRED) long durationMs) {}

    /** {@code secret} is write-only: omit to leave an existing secret unchanged on update. */
    public record NotificationChannelRequest(
            @NotBlank String name, @NotBlank String kind, String config, String secret, boolean enabled) {}

    public record ClusterFiringCountView(
            @Schema(nullable = true, description = "Null for the installation's own firings (ADR-0135)")
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) long firing,

            @Schema(
                    nullable = true,
                    description = "When the earliest open firing started; null when the caller sees only some of them")
            Instant since) {}

    /** Planned work on a cluster. {@code subscriptionPattern} is null when it covers every alert of the cluster. */
    public record MaintenanceView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) UUID clusterId,
            @Schema(requiredMode = REQUIRED) Instant startsAt,
            @Schema(requiredMode = REQUIRED) Instant endsAt,
            @Schema(nullable = true) String subscriptionPattern,
            @Schema(requiredMode = REQUIRED) String reason,
            @Schema(requiredMode = REQUIRED) String createdBy,
            @Schema(requiredMode = REQUIRED) Instant createdAt) {}

    public record MaintenanceRequest(
            @Schema(description = "When it starts. Now when absent or in the past.")
            Instant startsAt,

            @Min(1) @Max(43_200) @Schema(requiredMode = REQUIRED, description = "How many minutes it lasts, at most 30 days.")
            long minutes,

            @Size(max = 500) @Schema(
                    description =
                            "The subscriptions it covers; * is any run of characters. Every alert of the cluster when absent.")
            String subscriptionPattern,

            @NotBlank @Size(max = 500) String reason) {}
}
