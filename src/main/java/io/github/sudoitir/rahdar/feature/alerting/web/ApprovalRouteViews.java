package io.github.sudoitir.rahdar.feature.alerting.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalNoticeContent;
import io.github.sudoitir.rahdar.feature.alerting.ApprovalNoticeEvent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The wire shapes of which channel is told about approval requests. */
public final class ApprovalRouteViews {

    private ApprovalRouteViews() {}

    /** Whether a route tells its channel now. A channel that is off is told nothing in any state. */
    public enum RouteState {
        SENDING,
        /** A plugin handed it over and still decides. It starts when the plugin is disabled. */
        WAITING,
        /** The plugin that decides now is left to tell the channel itself. */
        STANDS_ASIDE,
        /** The route is silent for a plugin that decides and does not run, so nobody tells the channel until it does. */
        PLUGIN_NOT_RUNNING
    }

    public record ApprovalNoticeRouteView(
            @Schema(requiredMode = REQUIRED) UUID channelId,
            @Schema(requiredMode = REQUIRED) String channel,
            @Schema(requiredMode = REQUIRED) String channelKind,

            @Schema(requiredMode = REQUIRED, description = "A channel that is off is told nothing.")
            boolean channelEnabled,

            @Schema(requiredMode = REQUIRED) List<ApprovalNoticeEvent> events,
            @Schema(requiredMode = REQUIRED) ApprovalNoticeContent content,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Only about clusters in these environments; empty means any.")
            List<UUID> environmentIds,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Only about these clusters; empty means any. Both have to match when both are set.")
            List<UUID> clusterIds,

            @Schema(requiredMode = REQUIRED) RouteState state,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether what the channel is told has a link to the request. It has none while this"
                            + " installation does not know its public address.")
            boolean linked,

            @Schema(
                    nullable = true,
                    description = "The plugin that tells this channel itself. The route is silent while it decides.")
            String standsAsideFor,

            @Schema(
                    nullable = true,
                    description =
                            "The plugin that decides now and has sent something to this channel in the last 30 days, although"
                                    + " the route does not stand aside for it. The channel is probably told twice. Null also when"
                                    + " the delivery log is kept for a shorter time and shows nothing.")
            String alsoToldBy,

            @Schema(requiredMode = REQUIRED) Instant updatedAt,
            @Schema(requiredMode = REQUIRED) String updatedBy) {}

    /** What the channel's route says afterwards, in full. */
    public record ApprovalNoticeRouteRequest(
            @NotEmpty List<ApprovalNoticeEvent> events,

            @NotNull @Schema(
                    description =
                            "SUMMARY says what is asked, by whom, where and until when. MINIMAL says only that there is a request"
                                    + " and what became of it. Both have a link.")
            ApprovalNoticeContent content,

            @Schema(description = "Only about clusters in these environments. Any when absent or empty.")
            List<UUID> environmentIds,

            @Schema(
                    description =
                            "Only about these clusters. Any when absent or empty. A request that also acts on another cluster is"
                                    + " told as MINIMAL, and one for the whole installation is not told to a limited route.")
            List<UUID> clusterIds,

            @Schema(
                    description =
                            "The id of a plugin that tells this channel about approval requests itself. When absent, a changed"
                                    + " route keeps what it has, and a new one stands aside for the plugin that decides now if the"
                                    + " delivery log shows something it sent to this channel in the last 30 days. The log is kept as"
                                    + " long as alert history. Empty for none. When that plugin is disabled, what it had not sent"
                                    + " yet is lost, however much it is; only what is cancelled then is told by the route.")
            String standsAsideFor) {}
}
