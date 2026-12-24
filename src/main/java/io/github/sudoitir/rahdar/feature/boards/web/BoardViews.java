package io.github.sudoitir.rahdar.feature.boards.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.boards.Panel;
import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Audience;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The boards API. */
public final class BoardViews {

    private BoardViews() {}

    public record BoardView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "The time it opens with, such as 24h.")
            String range,

            @Schema(requiredMode = REQUIRED, description = "In the order they are drawn.")
            List<Panel> panels,

            @Schema(requiredMode = REQUIRED, description = "Who sees it besides its owner.")
            Audience audience,

            @Schema(nullable = true, description = "TEAM only: the team.")
            TeamRef team,

            @Schema(requiredMode = REQUIRED, description = "The username of its owner.")
            String owner,

            @Schema(requiredMode = REQUIRED, description = "Whether the caller owns it, and so may change it.")
            boolean mine,

            @Schema(requiredMode = REQUIRED) Instant updatedAt) {}

    public record BoardRequest(
            @Schema(requiredMode = REQUIRED, description = "1 to 80 characters, one of its kind per owner.")
            String name,

            @Schema(requiredMode = REQUIRED) String range,
            @Schema(requiredMode = REQUIRED) List<Panel> panels,

            @Schema(description = "PRIVATE when left out.") Audience audience,

            @Schema(description = "The team to share with; only with TEAM, and only one the caller belongs to.")
            UUID teamId,

            @Schema(
                    nullable = true,
                    description =
                            "On a change: the updatedAt of the board that was read. The change is refused when the"
                                    + " board has been changed since. Left out, it is written over whatever is there.")
            Instant updatedAt) {}
}
