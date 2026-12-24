package io.github.sudoitir.rahdar.feature.transfer.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.sudoitir.rahdar.feature.transfer.TransferState;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.Finding;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The transfer API for a partitioned log (ADR-0243): copy to a topic and re-drive of a dead-letter topic. */
public final class LogTransferViews {

    private LogTransferViews() {}

    public enum LogPurpose {
        COPY,
        REDRIVE
    }

    /** One record of a topic. */
    public record RecordId(
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long offset) {}

    /**
     * A range of one topic: every partition when {@code partition} is null, from an offset (inclusive) or a time to
     * an offset (exclusive) or a time. Offsets and times are alternatives for a bound.
     */
    public record RecordRange(
            @Schema(nullable = true) Integer partition,
            @Schema(nullable = true) Long fromOffset,
            @Schema(nullable = true) Long untilOffset,
            @Schema(nullable = true) Instant fromTime,
            @Schema(nullable = true) Instant untilTime) {}

    /** Exactly one of {@code ids} and {@code range}; {@code filter} is the WHERE dialect and goes with a range. */
    public record LogSelection(
            @Schema(nullable = true) @Size(min = 1, max = 1000) List<@Valid RecordId> ids,

            @Schema(nullable = true) @Valid RecordRange range,
            @Schema(nullable = true) String filter) {}

    public record LogTransferPreviewRequest(
            @Schema(requiredMode = REQUIRED) @NotNull LogPurpose purpose,

            @Schema(requiredMode = REQUIRED, description = "COPY. MOVE is refused as append-only.") @NotNull io.github.sudoitir.rahdar.feature.transfer.TransferMode mode,

            @Schema(requiredMode = REQUIRED, description = "The topic's canonical id.") @NotBlank String source,

            @Schema(requiredMode = REQUIRED) @NotNull @Valid LogSelection selection,

            @Schema(requiredMode = REQUIRED, description = "The source cluster for a copy within it.") @NotNull UUID targetClusterId,

            @Schema(nullable = true, description = "The topic's canonical id; null for a re-drive.")
            String targetTopic,

            @Schema(requiredMode = REQUIRED, description = "Honoured only when the partition counts match.")
            boolean keepPartitions)
            implements TransferPreviewBody {}

    public record LogEnd(
            @Schema(requiredMode = REQUIRED) UUID clusterId,
            @Schema(requiredMode = REQUIRED) String clusterName,
            @Schema(nullable = true) String topic) {}

    public enum Resolution {
        HEADER,
        MAPPING,
        NAME
    }

    public record LogTarget(
            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) long count,
            @Schema(nullable = true) Resolution resolution) {}

    public enum PartitionRule {
        KEEP,
        BY_KEY
    }

    public record LogSpan(
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long from,
            @Schema(requiredMode = REQUIRED) long until) {}

    public record LogProgress(
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long next,
            @Schema(requiredMode = REQUIRED) long until,
            @Schema(requiredMode = REQUIRED) long copied,
            @Schema(requiredMode = REQUIRED) long missing,
            @Schema(nullable = true) Long inDoubtUntil,
            @Schema(nullable = true) Long targetEndBefore,
            @Schema(nullable = true) Long targetEndAfter) {}

    /** A log run, as the preview and every read of it show it. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record LogTransferRunView(
            @Schema(requiredMode = REQUIRED) UUID id,

            @Schema(requiredMode = REQUIRED, allowableValues = "LOG")
            String engine,

            @Schema(requiredMode = REQUIRED) LogPurpose purpose,
            @Schema(requiredMode = REQUIRED) TransferState state,
            @Schema(requiredMode = REQUIRED) LogEnd source,
            @Schema(requiredMode = REQUIRED) LogEnd target,
            @Schema(requiredMode = REQUIRED) List<LogTarget> targets,

            @Schema(requiredMode = REQUIRED, description = "A re-drive only: records with no origin, never sent.")
            long unresolved,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "A re-drive only: dead letters that hold only headers, not the original record, never sent.")
            long headersOnly,

            @Schema(nullable = true, description = "Exact, or null for not known.")
            Long estimate,

            @Schema(nullable = true) Long estimateBytes,
            @Schema(requiredMode = REQUIRED) PartitionRule partitionRule,
            @Schema(requiredMode = REQUIRED) String partitionRuleWords,
            @Schema(requiredMode = REQUIRED) List<LogSpan> spans,
            @Schema(requiredMode = REQUIRED) String planHash,
            @Schema(requiredMode = REQUIRED) String username,
            @Schema(requiredMode = REQUIRED) Instant createdAt,
            @Schema(requiredMode = REQUIRED) Instant expiresAt,
            @Schema(nullable = true) Instant startedAt,
            @Schema(nullable = true) Instant finishedAt,
            @Schema(requiredMode = REQUIRED) List<Finding> findings,
            @Schema(requiredMode = REQUIRED) List<LogProgress> progress,
            @Schema(requiredMode = REQUIRED) long copied,
            @Schema(requiredMode = REQUIRED) long missing,

            @Schema(requiredMode = REQUIRED, description = "Up to this many records are possibly duplicated.")
            long inDoubt,

            @Schema(requiredMode = REQUIRED) boolean resumable,
            @Schema(requiredMode = REQUIRED) boolean returnable,
            @Schema(requiredMode = REQUIRED) String returnableReason,
            @Schema(nullable = true) Long auditEventId,
            @Schema(nullable = true) Long targetAuditEventId,
            @Schema(nullable = true) String lastError,
            @Schema(requiredMode = REQUIRED) boolean stale)
            implements TransferRun {}

    /** The {@code transfer} stream topic's payload for a log run. */
    public record LogTransferProgress(
            @Schema(requiredMode = REQUIRED) UUID runId,
            @Schema(requiredMode = REQUIRED) TransferState state,
            @Schema(requiredMode = REQUIRED) long copied,
            @Schema(requiredMode = REQUIRED) long missing,
            @Schema(requiredMode = REQUIRED) long inDoubt,
            @Schema(nullable = true) Long estimate) {}
}
