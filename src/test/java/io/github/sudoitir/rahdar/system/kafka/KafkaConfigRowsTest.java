package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigPreview;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KafkaConfigRowsTest {

    private static final ConfigChangeRequest REQUEST =
            new ConfigChangeRequest(Map.of("retention.ms", "3600000"), List.of("segment.bytes"), null);

    @Test
    void eachSettingIsSaidWithItsValueNowAndAfterAndARemovalWithWhatItFallsBackTo() {
        ConfigPreview preview = new ConfigPreview(
                List.of(
                        new ConfigChangeRow("retention.ms", "604800000", "3600000", null, null),
                        new ConfigChangeRow("segment.bytes", "1048576", null, "1073741824", null),
                        new ConfigChangeRow("cleanup.policy", "delete", "compact", null, null)),
                true,
                "etag");

        assertThat(KafkaConfigRows.of(REQUEST, () -> preview))
                .containsExactly(
                        new DisplayRow("retention.ms", "604800000 (7 days)", "3600000 (1 hour)"),
                        new DisplayRow("segment.bytes", "1048576 (1 MiB)", "1073741824 (1 GiB), the default"),
                        new DisplayRow("cleanup.policy", "delete", "compact"));
    }

    @Test
    void anOverrideWithTheValueItHasNowIsStillAChange() {
        ConfigPreview preview = new ConfigPreview(
                List.of(new ConfigChangeRow("retention.ms", "604800000", "604800000", null, null)), true, "etag");

        assertThat(KafkaConfigRows.of(REQUEST, () -> preview))
                .containsExactly(new DisplayRow(
                        "retention.ms", "604800000 (7 days)", "604800000 (7 days), whatever the default becomes"));
    }

    @Test
    void whenTheSettingsCannotBeReadOnlyTheirNamesAreSaid() {
        assertThat(KafkaConfigRows.of(REQUEST, () -> {
                    throw new IllegalStateException("no answer");
                }))
                .extracting(DisplayRow::label)
                .containsExactly("retention.ms", "segment.bytes");
        assertThat(KafkaConfigRows.of(REQUEST, () -> {
                    throw new IllegalStateException("no answer");
                }))
                .extracting(DisplayRow::to)
                .noneMatch(to -> to.contains("3600000"));
    }

    @Test
    void aValueThatIsNoWholeUnitIsLeftAsItIs() {
        assertThat(KafkaConfigRows.said("retention.ms", "-1")).isEqualTo("-1");
        assertThat(KafkaConfigRows.said("retention.ms", "1500")).isEqualTo("1500");
        assertThat(KafkaConfigRows.said("retention.ms", null)).isNull();
    }
}
