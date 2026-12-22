package io.github.sudoitir.rahdar.feature.overview.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FlowRate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Freshness;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Rate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SilentNode;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SinceKind;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.CredentialRejectionView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * {@code GET /clusters/{id}/overview}: what a cluster needs, in one bounded read assembled from neutral sources. Every
 * section says whether it was read in full; a figure nobody could read is never zero.
 */
public final class OverviewViews {

    private OverviewViews() {}

    /** The verdict in one word. */
    public enum OverviewVerdict {
        HEALTHY,
        DEGRADED,
        CRITICAL,
        UNKNOWN,
        UNREACHABLE,
        NOT_CONTACTED
    }

    /** Whether a section was read in full. */
    public enum OverviewSectionState {
        OK,
        PARTIAL,
        WITHHELD,
        UNAVAILABLE
    }

    /** What one source of a section answered. */
    public enum OverviewSourceState {
        OK,
        WITHHELD,
        UNAVAILABLE
    }

    public enum OverviewSeverity {
        CRITICAL,
        WARNING,
        INFO
    }

    public enum OverviewActionKey {
        CONNECTION_SETTINGS,
        TOPOLOGY
    }

    public enum OverviewUnit {
        COUNT,
        MESSAGES,
        PER_SECOND,
        BYTES,
        RATIO,
        SECONDS,
        RECORDS
    }

    /** How far a figure can be trusted; the value is null unless EXACT or ESTIMATE. */
    public enum OverviewAccuracy {
        EXACT,
        ESTIMATE,
        NOT_REPORTED,
        WITHHELD,
        UNAVAILABLE
    }

    public enum OverviewTone {
        OK,
        WARN,
        DANGER,
        UNKNOWN
    }

    public enum OverviewActivityKind {
        CHANGE,
        ALERT_FIRED,
        ALERT_RESOLVED,
        BROKER_EVENT
    }

    public enum OverviewOutcome {
        SUCCEEDED,
        FAILED,
        PARTIAL,
        PENDING
    }

    public record ClusterOverviewView(
            @Schema(requiredMode = REQUIRED) UUID clusterId,
            @Schema(requiredMode = REQUIRED) SystemView system,

            @Schema(requiredMode = REQUIRED, description = "When this response was assembled.")
            Instant asOf,

            @Schema(requiredMode = REQUIRED, description = "True when a source could not be read in time.")
            boolean partial,

            @Schema(requiredMode = REQUIRED, description = "What could not be read, in words; at most ten.")
            List<String> partialReasons,

            @Schema(requiredMode = REQUIRED) OverviewHealth health,
            @Schema(requiredMode = REQUIRED) OverviewAttention attention,
            @Schema(requiredMode = REQUIRED) OverviewFigures figures,
            @Schema(requiredMode = REQUIRED) OverviewActivity activity,
            @Schema(requiredMode = REQUIRED) OverviewNodes nodes) {}

    public record NodeAnswers(
            @Schema(requiredMode = REQUIRED) int answered,
            @Schema(requiredMode = REQUIRED) int total) {}

    public record OverviewAction(
            @Schema(requiredMode = REQUIRED) OverviewActionKey key,
            @Schema(requiredMode = REQUIRED) String label,

            @Schema(requiredMode = REQUIRED, description = "Relative to the cluster.")
            String path) {}

    public record OverviewHealth(
            @Schema(requiredMode = REQUIRED) OverviewVerdict verdict,
            @Schema(requiredMode = REQUIRED) ClusterHealth.Level level,
            @Schema(requiredMode = REQUIRED) ClusterReach.ReachState reachability,
            @Schema(requiredMode = REQUIRED) NodeAnswers nodes,

            @Schema(requiredMode = REQUIRED, description = "Most severe first; at most five.")
            List<String> notes,

            @Schema(requiredMode = REQUIRED, description = "How many more notes there were.")
            int notesTruncated,

            @Schema(nullable = true) Instant since,

            @Schema(nullable = true, description = "Null exactly when since is null.")
            SinceKind sinceKind,

            @Schema(nullable = true, description = "When a node last answered.")
            Instant lastSeenAt,

            @Schema(nullable = true) Freshness freshness,
            @Schema(nullable = true) OverviewAction action,
            @Schema(requiredMode = REQUIRED) List<CredentialRejectionView> credentialRejections,

            @Schema(requiredMode = REQUIRED, description = "The nodes that do not answer, at most twenty.")
            List<SilentNode> silentNodes) {}

    public record OverviewSourceStatus(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(requiredMode = REQUIRED) OverviewSourceState state,
            @Schema(nullable = true) String reason,
            @Schema(nullable = true) String permission) {}

    public record OverviewAttentionItem(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String source,
            @Schema(requiredMode = REQUIRED) String sourceLabel,
            @Schema(requiredMode = REQUIRED) OverviewSeverity severity,
            @Schema(requiredMode = REQUIRED) String subject,
            @Schema(requiredMode = REQUIRED) String words,
            @Schema(nullable = true) Instant since,
            @Schema(nullable = true) SinceKind sinceKind,

            @Schema(nullable = true, description = "Relative to the cluster; may carry a query.")
            String path) {}

    public record OverviewAttention(
            @Schema(requiredMode = REQUIRED) OverviewSectionState state,

            @Schema(requiredMode = REQUIRED, description = "Most severe first, then oldest first; at most 20.")
            List<OverviewAttentionItem> items,

            @Schema(requiredMode = REQUIRED, description = "How many more than items holds.")
            int truncated,

            @Schema(requiredMode = REQUIRED) List<OverviewSourceStatus> sources) {}

    public record OverviewFigure(
            @Schema(requiredMode = REQUIRED) String key,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(nullable = true) Double value,

            @Schema(nullable = true, description = "The denominator, for the nodes figure only.")
            Double of,

            @Schema(requiredMode = REQUIRED) OverviewUnit unit,
            @Schema(requiredMode = REQUIRED) OverviewAccuracy accuracy,

            @Schema(requiredMode = REQUIRED, description = "True when the value is a floor, such as at least 2,000.")
            boolean atLeast,

            @Schema(requiredMode = REQUIRED) OverviewTone tone,

            @Schema(nullable = true, description = "Why the figure is an estimate or missing; set unless EXACT.")
            String reason,

            @Schema(nullable = true) String path) {}

    public record OverviewFigures(
            @Schema(requiredMode = REQUIRED) OverviewSectionState state,

            @Schema(requiredMode = REQUIRED, description = "Always the same seven keys, in this order.")
            List<OverviewFigure> shared,

            @Schema(requiredMode = REQUIRED, description = "The system's own figures, at most eight.")
            List<OverviewFigure> system,

            @Schema(requiredMode = REQUIRED) Rate rate,

            @Schema(requiredMode = REQUIRED, description = "What the cluster takes in now.")
            FlowRate arriving,

            @Schema(requiredMode = REQUIRED, description = "What its consumers acknowledge now.")
            FlowRate leaving) {}

    public record OverviewActivityItem(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String source,
            @Schema(requiredMode = REQUIRED) OverviewActivityKind kind,
            @Schema(requiredMode = REQUIRED) Instant at,
            @Schema(requiredMode = REQUIRED) String words,
            @Schema(nullable = true) String actor,
            @Schema(nullable = true) OverviewOutcome outcome,
            @Schema(nullable = true) String path,

            @Schema(nullable = true, description = "A change's action as the audit names it, such as MOVE_MESSAGES.")
            String action,

            @Schema(nullable = true, description = "What the change was made to.")
            String target) {}

    public record OverviewActivity(
            @Schema(requiredMode = REQUIRED) OverviewSectionState state,

            @Schema(requiredMode = REQUIRED, description = "Newest first; at most ten.")
            List<OverviewActivityItem> items,

            @Schema(requiredMode = REQUIRED) List<OverviewSourceStatus> sources) {}

    public record OverviewNode(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String role,
            @Schema(requiredMode = REQUIRED) OverviewTone tone,
            @Schema(requiredMode = REQUIRED) String state,

            @Schema(nullable = true, description = "Null: the node does not report it.")
            String version,

            @Schema(nullable = true) String versionReason,
            @Schema(nullable = true) Boolean answered) {}

    public record OverviewNodes(
            @Schema(requiredMode = REQUIRED) OverviewSectionState state,

            @Schema(nullable = true, description = "Why the list is missing or short.")
            String reason,

            @Schema(requiredMode = REQUIRED, description = "Worst first; at most 50.")
            List<OverviewNode> items,

            @Schema(requiredMode = REQUIRED) int truncated,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when the system answers for the cluster as a whole, so what waits belongs to no"
                            + " node in particular.")
            boolean clusterWide) {}
}
