package io.github.sudoitir.rahdar.feature.requests.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** What the requests API takes and answers. */
public interface RequestViews {

    @Schema(
            name = "NewRequest",
            description = "Asks for a new topic or queue on a cluster, or for a team's access to one that is there.")
    record NewRequest(
            @Schema(requiredMode = REQUIRED) @NotNull UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "The kind's id, such as kafka.topic.")
            @NotBlank @Size(max = 100) String kind,

            @Schema(requiredMode = REQUIRED) @NotBlank @Size(max = 255) @Pattern(regexp = "\\P{Cntrl}*") String name,

            @Schema(requiredMode = REQUIRED, description = "What it is for.") @NotBlank @Size(max = 1000) String reason,

            @Schema(
                    description =
                            "Asks for access to what has this name instead of creating it. Whether it exists is not said.")
            Boolean access,

            @Schema(description = "The caller's team the access is for. Needed with access when they are in several.")
            UUID teamId) {}

    @Schema(name = "RequestAccess", description = "Gives the access a request asks for.")
    record AccessRequest(
            @Schema(requiredMode = REQUIRED, description = "The team role to give, on this one name.") @NotNull UUID roleId) {}

    @Schema(name = "RequestAnswer", description = "How a request ends.")
    record AnswerRequest(
            @Schema(requiredMode = REQUIRED, description = "Whether it was created; false declines it.") @NotNull Boolean done,

            @Schema(description = "What the asker should know. A declined request needs it.") @Size(max = 1000) String note) {}

    @Schema(name = "RequestCluster")
    record RequestCluster(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name) {}

    @Schema(name = "RequestView", description = "A request for a topic or a queue, or for access to one.")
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

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether the caller may create it, or share it, and so may answer.")
            boolean mayAnswer,

            @Schema(requiredMode = REQUIRED, description = "Whether it asks for access to what is there already.")
            boolean access,

            @Schema(description = "The team the access is for. Absent once that team is deleted.")
            TeamRef team,

            @Schema(description = "The team that owns the name, for those who may give access. Absent when none does.")
            TeamRef owner) {}
}
