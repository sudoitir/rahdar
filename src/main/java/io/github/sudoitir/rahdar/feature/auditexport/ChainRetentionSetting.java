package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.settings.EvidenceSetting;
import io.github.sudoitir.rahdar.kernel.settings.SettingDef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** A shorter retention of the chain removes proof, as turning it off does, so it asks for a second person in the same way. */
@Component
class ChainRetentionSetting implements EvidenceSetting {

    static final String KEY = "lifecycle." + ChainRetention.ID + ".retention";

    @Override
    public boolean weakens(String key, String from, String to) {
        return KEY.equals(key) && !forever(to) && (forever(from) || duration(to).compareTo(duration(from)) < 0);
    }

    private static boolean forever(String value) {
        return SettingDef.FOREVER.equalsIgnoreCase(value.trim());
    }

    private static Duration duration(String value) {
        return Duration.parse(SettingsService.toIso(value));
    }
}
