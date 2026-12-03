package io.github.sudoitir.rahdar.feature.messages.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.messages.MessageService;
import io.github.sudoitir.rahdar.feature.messages.MessageService.LogStart;
import io.github.sudoitir.rahdar.feature.messages.mcp.MessagesMcpReadTools.TopicPage;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessageDetailView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessagePageView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessageSummaryView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ScanRange;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ScanView;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.mcp.McpProperties;
import io.github.sudoitir.rahdar.platform.mcp.McpResourcesFixture;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** browse_messages on a topic: the filter is the SQL WHERE dialect and the page says what it scanned. */
class MessagesMcpReadToolsTest {

    private final MessageService messages = mock(MessageService.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final McpProperties props = mock(McpProperties.class);
    private final MessagesMcpReadTools tools =
            new MessagesMcpReadTools(props, messages, McpResourcesFixture.resolving(), kinds);
    private final UUID cluster = UUID.randomUUID();

    private static MessageSummaryView row(int partition, long offset, String key) {
        return new MessageSummaryView(
                String.valueOf(offset),
                null,
                null,
                null,
                1_000L,
                null,
                12,
                null,
                null,
                null,
                false,
                0,
                List.of(),
                false,
                key,
                "TEXT",
                partition,
                2,
                List.of(),
                null,
                null);
    }

    @Test
    void aTopicIsBrowsedWithItsFilterAndReturnsTheScanBlock() {
        when(kinds.partitioned(any(), eq("kafka.topic"))).thenReturn(true);
        when(props.clamp(any())).thenReturn(10);
        ScanView scan = new ScanView(40, 1, true, List.of(new ScanRange(1, 0, 19)));
        when(messages.browseLog(eq(cluster), any(), any(), any(), eq("key = 'a'"), eq(11)))
                .thenReturn(new MessagePageView(
                        List.of(row(1, 3, "a")), 1, 11, null, false, null, null, null, false, null, "rahdar", scan));

        CallToolResult result = tools.browseMessages(cluster.toString(), "kafka.topic/orders", null, "key = 'a'", null);

        TopicPage page = (TopicPage) result.structuredContent();
        assertThat(page.scan()).isEqualTo(scan);
        assertThat(page.items())
                .extracting(r -> r.position() + "/" + r.key() + "/" + r.headerCount())
                .containsExactly("1:3/a/2");
        verify(messages)
                .browseLog(eq(cluster), any(), eq(LogStart.parse("earliest", null)), any(), eq("key = 'a'"), eq(11));
    }

    @Test
    void aTopicRecordIsReadByPartitionAndOffset() {
        when(kinds.partitioned(any(), eq("kafka.topic"))).thenReturn(true);

        when(messages.detailLog(eq(cluster), any(), eq(1), eq(3L))).thenReturn(mock(MessageDetailView.class));

        tools.browseMessages(cluster.toString(), "kafka.topic/orders", "1:3", null, null);

        verify(messages).detailLog(eq(cluster), any(), eq(1), eq(3L));
    }

    @Test
    void aDestinationThatIsNotATopicIsRefused() {
        assertThatThrownBy(() -> tools.browseMessages(cluster.toString(), "artemis.address/orders", null, null, null))
                .hasMessageContaining("subscription or a topic");
    }
}
