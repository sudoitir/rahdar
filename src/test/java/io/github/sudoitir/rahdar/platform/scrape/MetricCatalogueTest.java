package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.alerting.AlertRuleSpec;
import io.github.sudoitir.rahdar.feature.alerting.GaugeCondition;
import io.github.sudoitir.rahdar.feature.alerting.RateCondition;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The console reads the same catalogue; CI's {@code git diff --exit-code} catches an uncommitted change. */
class MetricCatalogueTest {

    private static final Path CONSOLE = Path.of("web", "src", "kernel", "metrics", "catalogue.json");

    @Test
    void theConsoleHasTheSameCatalogue() throws Exception {
        String json = MetricCatalogue.all().stream()
                .map(MetricCatalogueTest::entry)
                .collect(Collectors.joining(",\n", "[\n", "\n]\n"));
        if (!Files.exists(CONSOLE) || !json.equals(Files.readString(CONSOLE, StandardCharsets.UTF_8))) {
            Files.writeString(CONSOLE, json, StandardCharsets.UTF_8);
        }
        assertThat(Files.readString(CONSOLE, StandardCharsets.UTF_8)).isEqualTo(json);
    }

    /** The rule form offers every metric of the catalogue, so each needs a condition that can watch it. */
    @Test
    void anAlertRuleCanWatchEveryMetric() {
        GaugeCondition levels = new GaugeCondition(null, null);
        RateCondition rates = new RateCondition(null, null, null);
        assertThat(MetricCatalogue.all()).allSatisfy(m -> {
            AlertRuleSpec rule = new AlertRuleSpec(null, true, m.id(), "GT", 1.0, null, null);
            assertThat(levels.supports(rule)).isEqualTo(m.gauge());
            assertThat(rates.supports(rule)).isEqualTo(!m.gauge());
        });
    }

    @Test
    void whatIsNotStoredHasNoChart() {
        assertThat(MetricCatalogue.hasHistory("openbroker.scheduled")).isFalse();
        assertThat(MetricCatalogue.hasHistory("nothing")).isFalse();
        assertThat(MetricCatalogue.hasHistory(null)).isFalse();
        assertThat(MetricCatalogue.withHistory()).hasSize(6);
    }

    /** As Prettier writes it. */
    private static String entry(MetricCatalogue.Metric m) {
        return List.of(
                        "\"id\": \"" + m.id() + '"',
                        "\"label\": \"" + m.label() + '"',
                        "\"description\": \"" + m.description() + '"',
                        "\"unit\": \"" + m.unit().id() + '"',
                        "\"history\": " + m.history(),
                        "\"fewerIsWorse\": " + m.fewerIsWorse())
                .stream()
                .collect(Collectors.joining(",\n    ", "  {\n    ", "\n  }"));
    }
}
