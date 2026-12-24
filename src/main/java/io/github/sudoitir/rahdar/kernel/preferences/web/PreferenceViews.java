package io.github.sudoitir.rahdar.kernel.preferences.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import java.util.UUID;

/** The wire shapes of the preferences API. */
public final class PreferenceViews {

    private PreferenceViews() {}

    public record PreferencesView(
            @Schema(requiredMode = REQUIRED, description = "Whose they are.")
            UUID userId,

            @Schema(requiredMode = REQUIRED, description = "Each preference as the console wrote it.")
            Map<String, String> values) {}

    public record PreferencesRequest(
            @Schema(
                    description = "Whose preferences the caller means. When the session has become another user's, the "
                            + "request is refused instead of changing that user's.")
            UUID userId,

            @Schema(requiredMode = REQUIRED, description = "The preferences to set; the others stay as they are.")
            Map<String, String> values) {}
}
