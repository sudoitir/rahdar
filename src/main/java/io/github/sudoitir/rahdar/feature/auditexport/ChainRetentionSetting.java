package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.settings.EvidenceSetting;
import org.springframework.stereotype.Component;

/** A shorter retention of the chain removes proof, as turning it off does, so it asks for a second person in the same way. */
@Component
class ChainRetentionSetting implements EvidenceSetting {

    static final String KEY = "lifecycle." + ChainRetention.ID + ".retention";

    @Override
    public boolean weakens(String key, String from, String to) {
        return KEY.equals(key) && EvidenceSetting.isShorter(from, to);
    }
}
