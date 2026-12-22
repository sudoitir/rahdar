package io.github.sudoitir.rahdar.feature.alerting.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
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
            @Schema(requiredMode = REQUIRED) Instant updatedAt) {}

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
            List<UUID> channelIds) {}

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
            @Schema(nullable = true) Instant resolvedAt) {}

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
     * {@code source} (the plugin that sent it) and no rule. */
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
}
