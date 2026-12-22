package io.github.sudoitir.rahdar.platform.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureRegistry;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

class McpRunbookPromptsTest {

    private final McpRunbookPrompts prompts =
            new McpRunbookPrompts(mock(McpToolCatalog.class), mock(FeatureRegistry.class));

    /** An expiry queue that lost its consumer is an outage, though the broker sends expired messages there. */
    @Test
    void onlyTheVerdictExcusesAQueueWithoutConsumers() {
        String triage = ((McpSchema.TextContent)
                        prompts.triageCluster(null).messages().getFirst().content())
                .text();

        assertThat(triage.replaceAll("\\s+", " "))
                .contains("is a stuck consumer, not a broker fault, unless diagnose answers NO_CONSUMERS_EXPECTED")
                .doesNotContain("the broker sends");
    }
}
