package io.github.sudoitir.rahdar.platform.clusters.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import org.junit.jupiter.api.Test;

/** A quota or connector change is refused with its feature when the cluster's ledger says it is unavailable. */
class ClusterFeatureRoutesTest {

    private static final String BASE = "/api/v1/clusters/c1/kafka";

    @Test
    void aQuotaPreviewAndApplyActThroughTheQuotaFeature() {
        assertThat(ClusterFeatureRoutes.featureOf("POST", BASE + "/quotas:preview"))
                .contains(ClusterFeatureIds.KAFKA_QUOTAS_MANAGE);
        assertThat(ClusterFeatureRoutes.featureOf("POST", BASE + "/quotas:apply"))
                .contains(ClusterFeatureIds.KAFKA_QUOTAS_MANAGE);
        assertThat(ClusterFeatureRoutes.featureOf("GET", BASE + "/quotas")).isEmpty();
    }

    @Test
    void everyConnectorWriteActsThroughTheConnectorFeature() {
        for (String path : new String[] {
            "/connect/connectors:preview",
            "/connect/connectors:apply",
            "/connect/connectors/s3-sink/config:apply",
            "/connect/connectors/s3-sink:apply"
        }) {
            assertThat(ClusterFeatureRoutes.featureOf("POST", BASE + path))
                    .as(path)
                    .contains(ClusterFeatureIds.KAFKA_CONNECTORS_MANAGE);
        }
        assertThat(ClusterFeatureRoutes.featureOf("GET", BASE + "/connect/connectors"))
                .isEmpty();
    }
}
