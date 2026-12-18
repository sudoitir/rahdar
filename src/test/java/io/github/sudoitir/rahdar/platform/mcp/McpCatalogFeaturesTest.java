package io.github.sudoitir.rahdar.platform.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Access;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterFeaturesView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.FeatureEntryView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.FeatureRemedyView;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A feature the cluster cannot do is listed with its reason and remedy, never dropped (non-negotiable 5). */
class McpCatalogFeaturesTest {

    private final UUID cluster = UUID.randomUUID();
    private final ClusterService clusters = mock(ClusterService.class);
    private final McpCatalogResources resources =
            new McpCatalogResources(clusters, mock(McpToolCatalog.class), mock(PermissionResolver.class));

    @Test
    void anUnavailableAndANotApplicableFeatureAreBothNamedWithTheirReason() {
        when(clusters.features(cluster))
                .thenReturn(new ClusterFeaturesView(
                        3,
                        Instant.parse("2026-12-12T10:00:00Z"),
                        false,
                        false,
                        false,
                        null,
                        List.of(
                                new FeatureEntryView(
                                        "kafka.schemas",
                                        "Schemas",
                                        "configuration",
                                        Access.READ,
                                        FeatureState.UNAVAILABLE,
                                        "No schema registry is configured.",
                                        new FeatureRemedyView(
                                                RemedyKind.CONFIGURATION,
                                                "Set the registry URL.",
                                                "schema.registry.url=...",
                                                "text/plain",
                                                null,
                                                null),
                                        List.of()),
                                new FeatureEntryView(
                                        "routing",
                                        "Routes",
                                        "resources",
                                        Access.READ,
                                        FeatureState.NOT_APPLICABLE,
                                        "Kafka has no routing.",
                                        null,
                                        List.of()))));

        String json = ((McpSchema.TextResourceContents)
                        resources.features(cluster.toString()).contents().getFirst())
                .text();

        assertThat(json).contains("kafka.schemas").contains("No schema registry is configured.");
        assertThat(json).contains("schema.registry.url=...");
        assertThat(json).contains("\"state\":\"NOT_APPLICABLE\"").contains("Kafka has no routing.");
    }
}
