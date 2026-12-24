package io.github.sudoitir.rahdar.feature.requests.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** What the requests API takes and answers. */
public interface RequestViews {

    @Schema(name = "NewRequest", description = "Asks for a topic or a queue on a cluster.")
    record NewRequest(
            @Schema(requiredMode = REQUIRED) @NotNull UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The kind's id, such as kafka.topic.")
            @NotBlank @Size(max = 100) String kind,

            @Schema(requiredMode = REQUIRED) @NotBlank @Size(max = 255) @Pattern(regexp = "\\P{Cntrl}*") String name,

            @Schema(requiredMode = REQUIRED, description = "What it is for.") @NotBlank @Size(max = 1000) String reason) {}

    @Schema(name = "RequestAnswer", description = "How a request ends.")
    record AnswerRequest(
            @Schema(requiredMode = REQUIRED, description = "Whether it was created; false declines it.") @NotNull Boolean done,

            @Schema(description = "What the asker should know. A declined request needs it.") @Size(max = 1000) String note) {}

    @Schema(name = "RequestCluster")
    record RequestCluster(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name) {}

    @Schema(name = "RequestView", description = "A request for a topic or a queue.")
    record RequestView(
            @Schema(requiredMode = REQUIRED) long id,
            @Schema(requiredMode = REQUIRED) RequestCluster cluster,
            @Schema(requiredMode = REQUIRED) ResourceType type,

            @Schema(requiredMode = REQUIRED, description = "The kind's id.")
            String kind,

            @Schema(requiredMode = REQUIRED, description = "The kind's name for people.")
            String kindLabel,

            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String reason,
            @Schema(requiredMode = REQUIRED) String requestedBy,
            @Schema(requiredMode = REQUIRED) Instant requestedAt,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"OPEN", "DONE", "DECLINED", "WITHDRAWN"})
            String state,

            String answeredBy,
            Instant answeredAt,
            String answer,

            @Schema(requiredMode = REQUIRED, description = "Whether the caller asked for it.")
            boolean mine,

            @Schema(requiredMode = REQUIRED, description = "Whether the caller may create it, and so may answer.")
            boolean mayAnswer) {}
}
