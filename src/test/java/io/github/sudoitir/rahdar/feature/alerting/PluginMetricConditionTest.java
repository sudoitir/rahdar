package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.platform.scrape.PluginMetrics;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PluginMetricConditionTest {

    private static final String METRIC = "acme:edits";
    private static final UUID CLUSTER = UUID.randomUUID();

    private final PluginMetrics metrics = mock(PluginMetrics.class);
    private final ScrapeCadence cadence = mock(ScrapeCadence.class);
    private final PluginMetricCondition condition =
            new PluginMetricCondition(metrics, cadence, JsonMapper.builder().build());
    private final AlertRuleSpec rule = new AlertRuleSpec(UUID.randomUUID(), true, METRIC, "GT", 5.0, null, null);

    @BeforeEach
    void aRunningPlugin() {
        PluginDescriptor.Metric metric = mock(PluginDescriptor.Metric.class);
        when(metric.subject()).thenReturn("note");
        when(metrics.declared(METRIC)).thenReturn(Optional.of(new PluginMetrics.Declared("acme", metric)));
        when(metrics.latest(CLUSTER, METRIC)).thenReturn(Map.of("daily", 9.0));
        when(cadence.everyPassFreshFor()).thenReturn(Duration.ofMinutes(1));
    }

    @Test
    void aReplicaThatNeverSampledTheClusterDecidesNothing() {
        when(metrics.sampledAt(CLUSTER, METRIC)).thenReturn(Optional.empty());

        assertThat(condition.evaluate(CLUSTER, rule).undecided()).isTrue();
    }

    @Test
    void valuesFromAClusterThatMovedAwayDecideNothing() {
        when(metrics.sampledAt(CLUSTER, METRIC))
                .thenReturn(Optional.of(Instant.now().minusSeconds(300)));

        assertThat(condition.evaluate(CLUSTER, rule).undecided()).isTrue();
    }

    @Test
    void freshValuesAreJudged() {
        when(metrics.sampledAt(CLUSTER, METRIC)).thenReturn(Optional.of(Instant.now()));

        assertThat(condition.evaluate(CLUSTER, rule).active()).containsEntry("note:daily", 9.0);
    }
}
