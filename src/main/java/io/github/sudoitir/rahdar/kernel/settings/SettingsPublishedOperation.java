package io.github.sudoitir.rahdar.kernel.settings;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.SettingsPermissions;
import io.github.sudoitir.rahdar.kernel.settings.SettingsPublishedOperation.ChangeSetInput;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** {@code settings.apply} by its type (ADR-0282). */
@Component
class SettingsPublishedOperation implements PublishedOperation<ChangeSetInput, SettingsChangeSet> {

    record ChangeInput(
            @Schema(requiredMode = REQUIRED, description = "The key of the setting.")
            String key,

            @Schema(description = "Its new value. Send this or reset.")
            String value,

            @Schema(description = "Go back to the default.") Boolean reset) {

        SettingChange toChange() {
            boolean resetting = Boolean.TRUE.equals(reset);
            if (resetting == (value != null)) {
                throw new IllegalArgumentException(
                        "The change to " + key + " needs either a value or reset, not both and not neither.");
            }
            return resetting ? SettingChange.reset(key) : SettingChange.set(key, value);
        }
    }

    record ChangeSetInput(
            @Schema(requiredMode = REQUIRED, description = "They are applied together or not at all.")
            List<ChangeInput> changes) {}

    private final SettingsService settings;
    private final PermissionResolver permissions;

    SettingsPublishedOperation(SettingsService settings, PermissionResolver permissions) {
        this.settings = settings;
        this.permissions = permissions;
    }

    @Override
    public Class<SettingsChangeSet> paramsType() {
        return SettingsChangeSet.class;
    }

    @Override
    public Class<ChangeSetInput> inputType() {
        return ChangeSetInput.class;
    }

    @Override
    public String description() {
        return "Changes settings of this server, or puts them back to their defaults.";
    }

    @Override
    public boolean reversible() {
        return true;
    }

    @Override
    public SettingsChangeSet resolve(ChangeSetInput input) {
        // A preview shows the value a setting has now.
        if (!permissions.can(SettingsPermissions.SETTINGS_READ)) {
            throw new AccessDeniedException(
                    "Changing settings by type needs the " + SettingsPermissions.SETTINGS_READ + " permission too.");
        }
        return settings.prepare(
                input.changes().stream().map(ChangeInput::toChange).toList());
    }
}
