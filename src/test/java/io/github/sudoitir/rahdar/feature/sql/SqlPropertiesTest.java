package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SqlPropertiesTest {

    @EnableConfigurationProperties(SqlProperties.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void defaultsAreTheDocumentedOnes() {
        runner.run(context -> {
            SqlProperties p = context.getBean(SqlProperties.class);
            assertThat(p.maxTargets()).isEqualTo(50);
            assertThat(p.scanCap()).isEqualTo(50_000L);
            assertThat(p.maxRows()).isEqualTo(2_000);
            assertThat(p.costCeiling()).isEqualTo(250_000L);
            assertThat(p.timeout()).isEqualTo(Duration.ofSeconds(30));
            assertThat(p.maxConcurrentQueries()).isEqualTo(2);
            assertThat(p.clustersAtOnce()).isEqualTo(4);
            assertThat(p.permitsPerCluster()).isEqualTo(3);
            assertThat(p.maxGroups()).isEqualTo(1_000);
            assertThat(p.histogramBuckets()).isEqualTo(120);
            assertThat(p.tailMaxRate()).isEqualTo(50);
            assertThat(p.tailLifetime()).isEqualTo(Duration.ofMinutes(30));
            assertThat(p.historyRetention()).isEqualTo(Duration.ofDays(30));
            assertThat(p.maxSavedPerUser()).isEqualTo(200);
            assertThat(p.sampleCacheEntries()).isEqualTo(2_000);
            assertThat(p.sampleTtl()).isEqualTo(Duration.ofSeconds(60));
        });
    }

    @Test
    void tailIntervalBelowTheFloorIsRaisedToIt() {
        runner.withPropertyValues("rahdar.sql.tail-interval=100ms", "rahdar.sql.min-tail-interval=2s")
                .run(context -> assertThat(context.getBean(SqlProperties.class).tailInterval())
                        .isEqualTo(Duration.ofSeconds(2)));
    }

    @Test
    void valuesCanBeOverridden() {
        runner.withPropertyValues("rahdar.sql.clusters-at-once=8", "rahdar.sql.history-retention=7d")
                .run(context -> {
                    SqlProperties p = context.getBean(SqlProperties.class);
                    assertThat(p.clustersAtOnce()).isEqualTo(8);
                    assertThat(p.historyRetention()).isEqualTo(Duration.ofDays(7));
                });
    }
}
