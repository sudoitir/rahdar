package io.github.sudoitir.rahdar.kernel.lifecycle;

import io.github.sudoitir.rahdar.kernel.settings.EvidenceSetting;
import org.springframework.stereotype.Component;

/** A shorter retention of the audit trail deletes the records of who did what, so it asks for a second person. */
@Component
class AuditRetentionSetting implements EvidenceSetting {

    static final String KEY = "lifecycle." + AuditStore.ID + "." + LifecycleSettings.RETENTION;

    @Override
    public boolean weakens(String key, String from, String to) {
        return KEY.equals(key) && EvidenceSetting.isShorter(from, to);
    }
}
