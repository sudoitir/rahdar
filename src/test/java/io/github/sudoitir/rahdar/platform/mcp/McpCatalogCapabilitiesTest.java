package io.github.sudoitir.rahdar.platform.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.CapabilitiesView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.CapabilityView;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A capability a system cannot have is listed as not applicable with its reason, never dropped (non-negotiable 5). */
class McpCatalogCapabilitiesTest {

    private final UUID cluster = UUID.randomUUID();
    private final ClusterService clusters = mock(ClusterService.class);
    private final McpCatalogResources resources =
            new McpCatalogResources(clusters, mock(McpToolCatalog.class), mock(PermissionResolver.class));

    private static CapabilityView view(String status) {
        return new CapabilityView(status, "because", null);
    }

    private String text() {
        return ((McpSchema.TextResourceContents)
                        resources.capabilities(cluster.toString()).contents().getFirst())
                .text();
    }

    @Test
    void theFixedCapabilitiesAreApplicableAndAFindingThatCannotExistIsListedAsNotApplicable() {
        when(clusters.capabilities(cluster))
                .thenReturn(new CapabilitiesView(
                        view("AVAILABLE"),
                        view("UNAVAILABLE"),
                        view("AVAILABLE"),
                        view("AVAILABLE"),
                        view("UNKNOWN"),
                        List.of(),
                        List.of(
                                new AccessFinding("routing", "UNAVAILABLE", "Kafka has no routing.", null, null, false),
                                new AccessFinding("produce", "AVAILABLE", "Granted.", null, null))));

        String json = text();

        assertThat(json).contains("managementRead").contains("slowConsumerDetection");
        assertThat(json).contains("\"capability\":\"routing\"").contains("Kafka has no routing.");
        assertThat(json).contains("\"applicable\":false");
        // An applicable finding is already covered by the fixed capabilities and is not listed twice.
        assertThat(json).doesNotContain("\"capability\":\"produce\"");
        assertThat(json.split("\"applicable\":true", -1)).hasSize(6);
    }
}
