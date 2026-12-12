package io.github.sudoitir.rahdar.kernel.plugin;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ClusterFeatureIdTest {

    @Test
    void anIdIsLowerCaseWordsJoinedByDotsOrHyphens() {
        assertThat(ClusterFeatureDef.isFeatureId("kafka.schemas.manage")).isTrue();
        assertThat(ClusterFeatureDef.isFeatureId("request-reply")).isTrue();
        assertThat(ClusterFeatureDef.isFeatureId("sql")).isTrue();
        assertThat(ClusterFeatureDef.isFeatureId("resources.destinations")).isTrue();
    }

    @Test
    void anythingElseIsRefused() {
        for (String bad :
                new String[] {null, "", "Kafka.schemas", "1sql", ".sql", "sql.", "a..b", "a.-b", "a b", "a_b", "é"}) {
            assertThat(ClusterFeatureDef.isFeatureId(bad))
                    .as(String.valueOf(bad))
                    .isFalse();
        }
    }
}
