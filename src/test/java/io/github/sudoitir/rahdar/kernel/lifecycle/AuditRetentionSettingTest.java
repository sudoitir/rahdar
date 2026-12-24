package io.github.sudoitir.rahdar.kernel.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AuditRetentionSettingTest {

    private final AuditRetentionSetting setting = new AuditRetentionSetting();

    private boolean weakens(String from, String to) {
        return setting.weakens("lifecycle.audit.retention", from, to);
    }

    @Test
    void onlyAShorterRetentionOfTheTrailTakesEvidenceAway() {
        assertThat(weakens("forever", "365d")).isTrue();
        assertThat(weakens("90d", "30d")).isTrue();
        assertThat(weakens("90d", "2160h")).isFalse();
        assertThat(weakens("30d", "90d")).isFalse();
        assertThat(weakens("90d", "forever")).isFalse();
        assertThat(setting.weakens("lifecycle.events.retention", "90d", "30d")).isFalse();
    }
}
