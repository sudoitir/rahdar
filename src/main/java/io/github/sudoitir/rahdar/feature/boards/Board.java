package io.github.sudoitir.rahdar.feature.boards;

import io.github.sudoitir.rahdar.kernel.security.TeamRef;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Audience;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A board as one reader sees it.
 *
 * @param range the time it opens with, as the console names it, such as {@code 24h}
 * @param panels in the order they are drawn
 */
public record Board(
        UUID id,
        String name,
        String range,
        List<Panel> panels,
        Audience audience,
        TeamRef team,
        String ownerName,
        boolean mine,
        Instant updatedAt) {

    /** What the caller asks to keep. */
    public record Draft(String name, String range, List<Panel> panels, Audience audience, UUID teamId) {}
}
