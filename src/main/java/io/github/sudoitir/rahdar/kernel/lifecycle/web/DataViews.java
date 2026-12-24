package io.github.sudoitir.rahdar.kernel.lifecycle.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.lifecycle.DatabaseLimit;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleService.Preview;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleService.StoreState;
import io.github.sudoitir.rahdar.kernel.lifecycle.StorageHealthService;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.DetachedPartition;
import io.github.sudoitir.rahdar.kernel.settings.SettingDef;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** The Data page's API. Durations are in the settings' own syntax ({@code 7d}, {@code 72h}, {@code forever}). */
public final class DataViews {

    private DataViews() {}

    /**
     * One store.
     *
     * @param source {@code core}, or the contributing plugin's id
     * @param defaultRetention the packaged retention, {@code forever} when it keeps everything
     * @param maxRetention the longest allowed retention, {@code forever} when keeping everything is allowed
     * @param quotaUnit {@code BYTES} (quota in MiB) or {@code ROWS} (quota in thousands)
     * @param quota 0 when the store has none
     * @param quotaTrims whether the oldest data over the quota is removed; {@code null} when the store can only warn
     * @param rows planner estimate; {@code null} when usage could not be read
     * @param quotaUsedPercent {@code null} without a quota
     */
    public record StoreView(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(requiredMode = REQUIRED) String source,
            @Schema(requiredMode = REQUIRED) List<String> tables,
            @Schema(requiredMode = REQUIRED) String retention,
            @Schema(requiredMode = REQUIRED) String defaultRetention,
            @Schema(requiredMode = REQUIRED) String minRetention,
            @Schema(requiredMode = REQUIRED) String maxRetention,
            @Schema(requiredMode = REQUIRED) String quotaUnit,
            @Schema(requiredMode = REQUIRED) int quota,
            @Schema(requiredMode = REQUIRED) int quotaWarnPercent,
            Boolean quotaTrims,
            Long rows,
            Long bytes,
            String usageError,
            Integer quotaUsedPercent,
            @Schema(requiredMode = REQUIRED) boolean overWarning,
            Instant lastPurgeAt,
            Long lastPurged,
            String lastPurgeError,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Tables that were partitions of this store and are none now. Nothing shows their data or"
                                    + " removes them.")
            List<DetachedPartitionView> detachedPartitions) {

        /** @param mayKnowHolds whether the reader may be told of legal holds */
        static StoreView of(StoreState state, boolean mayKnowHolds) {
            StoreDef def = state.store().def();
            return new StoreView(
                    state.store().id(),
                    def.label(),
                    state.store().source(),
                    def.tables(),
                    state.retention(),
                    def.defaultRetention() == null ? SettingDef.FOREVER : format(def.defaultRetention()),
                    format(def.minRetention()),
                    def.maxRetention() == null ? SettingDef.FOREVER : format(def.maxRetention()),
                    def.quotaUnit().name(),
                    state.quota(),
                    state.quotaWarnPercent(),
                    state.quotaTrims(),
                    state.usage() == null ? null : state.usage().rows(),
                    state.usage() == null ? null : state.usage().bytes(),
                    state.usageError(),
                    state.quotaUsedPercent(),
                    state.overWarning(),
                    state.lastPurge() == null ? null : state.lastPurge().at(),
                    state.lastPurge() == null ? null : state.lastPurge().purged(),
                    state.lastPurge() == null ? null : state.lastPurge().error(),
                    state.detached().stream()
                            .map(table -> DetachedPartitionView.of(table, mayKnowHolds))
                            .toList());
        }

        private static String format(Duration d) {
            if (d.toSeconds() % 86_400 == 0) {
                return d.toDays() + "d";
            }
            if (d.toSeconds() % 3_600 == 0) {
                return d.toHours() + "h";
            }
            return d.toMinutes() + "m";
        }
    }

    public record DetachedPartitionView(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "Its size on disk, indexes included.")
            long bytes,

            @Schema(
                    nullable = true,
                    description =
                            "How many active legal holds cover some of its time. Keep the table while there is one. Null"
                                    + " without the permission audit:hold.")
            Integer legalHolds,

            @Schema(
                    nullable = true,
                    description =
                            "The SQL statement that removes it, for whoever knows that nobody needs it. Null while a legal"
                                    + " hold covers some of its time, or a plugin is installed that may hold its records, and without the"
                                    + " permission audit:hold.")
            String removeStatement) {

        static DetachedPartitionView of(DetachedPartition table, boolean mayKnowHolds) {
            return new DetachedPartitionView(
                    table.name(),
                    table.bytes(),
                    mayKnowHolds ? table.held().legal() : null,
                    // It is missing because of a hold, so its absence would tell of one.
                    mayKnowHolds ? table.removal() : null);
        }
    }

    public record StoresResponse(
            @Schema(requiredMode = REQUIRED) List<StoreView> stores) {}

    /** @param quotaTrims absent leaves it as it is */
    public record UpdatePolicyRequest(
            @NotBlank String retention,
            @Min(0) int quota,
            @Min(1) @Max(100) int quotaWarnPercent,
            Boolean quotaTrims) {}

    public record PreviewRequest(@NotBlank String retention) {}

    public record PreviewResponse(
            @Schema(requiredMode = REQUIRED) long rows,
            @Schema(requiredMode = REQUIRED) long bytes,

            @Schema(
                    nullable = true,
                    description =
                            "How many records are old enough and stay because a hold covers them; null when nothing"
                                    + " can hold records of this store, and without the permission audit:hold.")
            Long heldRows,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Not all of heldRows could be counted, so there are at least that many.")
            boolean heldRowsAtLeast,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Some records that are old enough stay, or may stay. It does not say why.")
            boolean keptLonger) {
        /** @param mayKnowHolds whether the reader may be told of legal holds */
        static PreviewResponse of(Preview preview, boolean mayKnowHolds) {
            HeldRecords.Count found = preview.held();
            HeldRecords.Count held = mayKnowHolds ? found : null;
            return new PreviewResponse(
                    preview.estimate().rows(),
                    preview.estimate().bytes(),
                    held == null ? null : held.rows(),
                    held != null && held.atLeast(),
                    found != null && (found.rows() > 0 || found.atLeast()));
        }
    }

    /**
     * One table's health, its partitions folded in. Row counts are Postgres' estimates.
     *
     * @param growthBytes size now minus a week ago; {@code null} until a week of samples exists
     * @param missingPartitions coming days with no daily partition
     * @param problems why it is unhealthy; empty when healthy
     */
    public record TableView(
            @Schema(requiredMode = REQUIRED) String schema,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) long rows,
            @Schema(requiredMode = REQUIRED) long deadRows,
            @Schema(requiredMode = REQUIRED) int deadPercent,
            Instant lastVacuum,
            @Schema(requiredMode = REQUIRED) long bytes,
            Long growthBytes,
            @Schema(requiredMode = REQUIRED) boolean partitioned,
            @Schema(requiredMode = REQUIRED) List<LocalDate> missingPartitions,
            @Schema(requiredMode = REQUIRED) List<String> problems) {

        static TableView of(StorageHealthService.TableHealth t) {
            return new TableView(
                    t.schema(),
                    t.name(),
                    t.rows(),
                    t.deadRows(),
                    t.deadPercent(),
                    t.lastVacuum(),
                    t.bytes(),
                    t.growthBytes(),
                    t.partitioned(),
                    t.missingPartitions(),
                    t.problems());
        }
    }

    /**
     * The whole database.
     *
     * @param limitBytes the size limit; {@code null} without one
     * @param usedPercent the share of the limit used; {@code null} without one
     * @param growthBytes what its tables grew by in a week; {@code null} until a week of samples exists
     * @param daysToLimit when it reaches the limit at that rate; {@code null} without a limit or growth
     */
    public record DatabaseView(
            @Schema(requiredMode = REQUIRED) long bytes,
            Long limitBytes,
            Integer usedPercent,
            Long growthBytes,
            Long daysToLimit) {

        static DatabaseView of(DatabaseLimit.Size size, List<StorageHealthService.TableHealth> tables) {
            List<Long> grown = tables.stream()
                    .map(StorageHealthService.TableHealth::growthBytes)
                    .filter(Objects::nonNull)
                    .toList();
            Long growth = grown.isEmpty()
                    ? null
                    : grown.stream().mapToLong(Long::longValue).sum();
            Long days = size.limitBytes() == null || growth == null || growth <= 0
                    ? null
                    : Math.max(0, (long) ((size.limitBytes() - size.bytes()) * 7.0 / growth));
            return new DatabaseView(size.bytes(), size.limitBytes(), size.usedPercent(), growth, days);
        }
    }

    public record HealthResponse(
            @Schema(requiredMode = REQUIRED) DatabaseView database,
            @Schema(requiredMode = REQUIRED) List<TableView> tables) {}
}
