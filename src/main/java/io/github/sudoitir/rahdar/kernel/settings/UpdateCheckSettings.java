package io.github.sudoitir.rahdar.kernel.settings;

import io.github.sudoitir.rahdar.kernel.settings.SettingDef.Kind;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Whether an admin's browser looks for a newer release. The check runs in the browser only; the server never
 * contacts the release list (ADR-0257).
 */
@Component
public class UpdateCheckSettings implements SettingsContribution {

    public static final String CHECK_FOR_RELEASES = "updates.check-for-releases";

    @Override
    public String featureId() {
        return SettingsModule.DESCRIPTOR.id();
    }

    @Override
    public List<SettingDef> settings() {
        return List.of(new SettingDef(
                CHECK_FOR_RELEASES,
                "Updates",
                "Check for new releases",
                "Once a day, the browser of each admin asks the project's site (rahdar.dev) whether a newer release"
                        + " is out. This server never contacts it.",
                Kind.BOOLEAN,
                () -> "true",
                null));
    }
}
