package io.github.sudoitir.rahdar.feature.auditexport;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ChainRetentionSettingTest {

    private final ChainRetentionSetting setting = new ChainRetentionSetting();

    private boolean weakens(String from, String to) {
        return setting.weakens(ChainRetentionSetting.KEY, from, to);
    }

    @Test
    void onlyAShorterRetentionOfTheChainTakesProofAway() {
        assertThat(weakens("90d", "30d")).isTrue();
        assertThat(weakens("90d", "PT48H")).isTrue();
        assertThat(weakens("forever", "365d")).isTrue();
        assertThat(weakens("90d", "2160h")).isFalse();
        assertThat(weakens("30d", "90d")).isFalse();
        assertThat(weakens("30d", "forever")).isFalse();
        assertThat(weakens("forever", "forever")).isFalse();
        assertThat(setting.weakens("lifecycle.audit.retention", "90d", "30d")).isFalse();
    }
}
