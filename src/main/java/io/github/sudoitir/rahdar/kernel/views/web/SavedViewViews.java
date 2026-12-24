package io.github.sudoitir.rahdar.kernel.views.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Audience;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** The wire shapes of the saved views API. */
public final class SavedViewViews {

    private SavedViewViews() {}

    public record SavedViewView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "The page it opens: cluster/ or estate/ and the page's path. No cluster is part of it.")
            String page,

            @Schema(requiredMode = REQUIRED, description = "What the page is asked for: its filter, sort and time.")
            Map<String, Object> search,

            @Schema(requiredMode = REQUIRED, description = "The columns of the page's tables, by the table's key.")
            Map<String, Object> tables,

            @Schema(requiredMode = REQUIRED, description = "Who sees it besides its owner.")
            Audience audience,

            @Schema(nullable = true, description = "TEAM only: the team.")
            TeamRef team,

            @Schema(requiredMode = REQUIRED, description = "The username of its owner.")
            String owner,

            @Schema(requiredMode = REQUIRED, description = "Whether the caller owns it, and so may change it.")
            boolean mine,

            @Schema(requiredMode = REQUIRED) Instant updatedAt) {}

    public record SavedViewRequest(
            @Schema(requiredMode = REQUIRED, description = "1 to 80 characters, one of its kind per owner and page.")
            String name,

            @Schema(requiredMode = REQUIRED) String page,
            Map<String, Object> search,
            Map<String, Object> tables,

            @Schema(description = "PRIVATE when left out.") Audience audience,

            @Schema(description = "The team to share with; only with TEAM, and only one the caller belongs to.")
            UUID teamId) {}
}
