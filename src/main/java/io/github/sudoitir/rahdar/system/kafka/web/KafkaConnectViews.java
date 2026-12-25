package io.github.sudoitir.rahdar.system.kafka.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** The Kafka Connect request and read shapes (ADR-0265). A secret value is never one of them. */
public final class KafkaConnectViews {

    private KafkaConnectViews() {}

    public record ConnectorRow(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"source", "sink", "unknown"})
            String type,

            @Schema(requiredMode = REQUIRED) String plugin,
            @Schema(requiredMode = REQUIRED) String state,
            @Schema(requiredMode = REQUIRED) String worker,
            @Schema(requiredMode = REQUIRED) int tasksTotal,
            @Schema(requiredMode = REQUIRED) int tasksRunning,
            @Schema(requiredMode = REQUIRED) int tasksFailed,

            @Schema(nullable = true, description = "The first line of the connector's or a task's failure.")
            String error) {}

    public record ConnectorList(
            @Schema(requiredMode = REQUIRED, description = "False when the Connect cluster did not answer.")
            boolean reachable,

            @Schema(nullable = true, description = "Why it is not reachable.")
            String reason,

            @Schema(nullable = true, description = "When this Rahdar last read the Connect cluster.")
            Instant lastSeenAt,

            @Schema(requiredMode = REQUIRED, description = "Failed connectors first, then by name.")
            List<ConnectorRow> data,

            @Schema(requiredMode = REQUIRED, description = "True when the Connect cluster has more than are listed.")
            boolean truncated,

            @Schema(requiredMode = REQUIRED, description = "How many connectors match.")
            int shown) {}

    public record TaskView(
            @Schema(requiredMode = REQUIRED) int id,
            @Schema(requiredMode = REQUIRED) String state,
            @Schema(requiredMode = REQUIRED) String worker,
            @Schema(nullable = true) String trace) {}

    public record ConnectConfigEntry(
            @Schema(requiredMode = REQUIRED) String key,

            @Schema(
                    nullable = true,
                    description = "Null for a secret. A secret inside a value is replaced by [redacted].")
            String value,

            @Schema(requiredMode = REQUIRED, description = "True when the value, or a part of it, is hidden.")
            boolean masked,

            @Schema(requiredMode = REQUIRED, description = "True for a config-provider reference, shown as written.")
            boolean reference) {}

    public record ConnectorDetail(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"source", "sink", "unknown"})
            String type,

            @Schema(requiredMode = REQUIRED) String plugin,
            @Schema(requiredMode = REQUIRED) String state,
            @Schema(requiredMode = REQUIRED) String worker,
            @Schema(requiredMode = REQUIRED) int tasksTotal,
            @Schema(requiredMode = REQUIRED) int tasksRunning,
            @Schema(requiredMode = REQUIRED) int tasksFailed,
            @Schema(nullable = true) String error,
            @Schema(nullable = true) String trace,
            @Schema(requiredMode = REQUIRED) boolean traceTruncated,
            @Schema(requiredMode = REQUIRED) List<TaskView> tasks,
            @Schema(requiredMode = REQUIRED) List<ConnectConfigEntry> config,
            @Schema(requiredMode = REQUIRED) List<String> topics,

            @Schema(nullable = true, description = "Why topics may be incomplete.")
            String topicsNote,

            @Schema(requiredMode = REQUIRED, description = "A change's etag comes from its preview.")
            String etag) {}

    public record ConnectPluginView(
            @JsonProperty("class") @Schema(name = "class", requiredMode = REQUIRED)
            String className,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"source", "sink", "unknown"})
            String type,

            @Schema(requiredMode = REQUIRED) String version) {}

    public record ConnectorCreateRequest(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "The connector's settings, secrets included.")
            Map<String, String> config,

            @Schema(description = "The preview's etag; required to apply.")
            String etag) {

        /** The settings are never printed. */
        @Override
        public String toString() {
            return "ConnectorCreateRequest[name=" + name + ", config=" + (config == null ? null : config.keySet())
                    + ", etag=" + etag + "]";
        }
    }

    public record ConnectorConfigRequest(
            @Schema(
                    description =
                            "Settings to set, secrets included. A hidden value that is left out, or sent as it was read, is kept.")
            Map<String, String> set,

            @Schema(description = "Settings to remove.") List<String> remove,

            @Schema(description = "The preview's etag; required to apply.")
            String etag) {

        /** The values are never printed. */
        @Override
        public String toString() {
            return "ConnectorConfigRequest[set=" + (set == null ? null : set.keySet()) + ", remove=" + remove
                    + ", etag=" + etag + "]";
        }
    }

    public record ConnectorActionRequest(
            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"pause", "resume", "restart", "delete"})
            String action,

            @Schema(description = "With restart: restart the tasks too.")
            Boolean includeTasks,

            @Schema(description = "With restart: only the failed ones.")
            Boolean onlyFailed,

            @Schema(description = "The preview's etag; required to apply.")
            String etag) {}

    public record ConnectorActionResult(
            @Schema(requiredMode = REQUIRED) String action,
            @Schema(requiredMode = REQUIRED) String connector,

            @Schema(nullable = true, description = "The connector as it now reads; null after a delete.")
            ConnectorDetail result,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"applied", "partial", "failed"},
                    description =
                            "Failed when nothing is as the action leaves it, partial when some tasks are, applied when all are.")
            String outcome,

            @Schema(requiredMode = REQUIRED, description = "What is not as the action leaves it, in words.")
            List<String> notes) {}

    public record ConnectorChangeRow(
            @Schema(requiredMode = REQUIRED) String key,
            @Schema(nullable = true) String before,
            @Schema(nullable = true) String after,

            @Schema(requiredMode = REQUIRED, description = "True when a value, or a part of it, is hidden.")
            boolean masked,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"added", "removed", "changed", "unchanged"})
            String change) {}

    public record ConnectorErrorRow(
            @Schema(requiredMode = REQUIRED) String key,
            @Schema(requiredMode = REQUIRED) String message) {}

    public record ConnectorPreviewView(
            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"create", "update", "delete", "pause", "resume", "restart"})
            String action,

            @Schema(requiredMode = REQUIRED) String connector,
            @Schema(requiredMode = REQUIRED) List<ConnectorChangeRow> changes,
            @Schema(requiredMode = REQUIRED) List<ConnectorErrorRow> errors,
            @Schema(requiredMode = REQUIRED) boolean valid,
            @Schema(requiredMode = REQUIRED) List<TaskView> tasks,
            @Schema(requiredMode = REQUIRED) List<String> topics,
            @Schema(requiredMode = REQUIRED) List<String> words,

            @Schema(requiredMode = REQUIRED, description = "True for a delete, an update and a restart.")
            boolean destructive,

            @Schema(requiredMode = REQUIRED) String etag) {}
}
