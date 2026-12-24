package io.github.sudoitir.rahdar.feature.transfer.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.transfer.TransferService;
import io.github.sudoitir.rahdar.feature.transfer.TransferState;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferRunView;
import io.github.sudoitir.rahdar.platform.mcp.McpResources;
import io.modelcontextprotocol.spec.McpError;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** copy_records previews by default, and runs only with the preview's plan hash. */
class TransferMcpToolsTest {

    private static final String SELECTION = "{\"ids\":[{\"partition\":0,\"offset\":3}]}";

    private final UUID cluster = UUID.randomUUID();
    private final TransferService transfers = mock(TransferService.class);
    private final McpResources resources = mock(McpResources.class);
    private final TransferMcpTools tools = new TransferMcpTools(transfers, resources);

    private static LogTransferRunView run() {
        return new LogTransferRunView(
                UUID.randomUUID(),
                "LOG",
                LogPurpose.COPY,
                TransferState.PREVIEWED,
                null,
                null,
                List.of(),
                0,
                0,
                null,
                null,
                null,
                "",
                List.of(),
                "hash",
                "u",
                Instant.now(),
                Instant.now(),
                null,
                null,
                List.of(),
                List.of(),
                0,
                0,
                0,
                false,
                false,
                "",
                null,
                null,
                null,
                false);
    }

    @Test
    void withoutDryRunItOnlyPreviewsAndCopiesNothing() {
        when(transfers.previewLog(any(), any())).thenReturn(run());
        when(resources.require(any(), any(), any(), any(ResourceClass[].class)))
                .thenReturn(new McpResources.Target(ResourceId.of("kafka.topic", "orders"), ResourceClass.DESTINATION));

        tools.copyRecords(
                cluster.toString(), "kafka.topic/orders", SELECTION, null, "kafka.topic/copy", null, null, null);

        ArgumentCaptor<LogTransferPreviewRequest> request = ArgumentCaptor.forClass(LogTransferPreviewRequest.class);
        verify(transfers).previewLog(any(), request.capture());
        assertThat(request.getValue().purpose()).isEqualTo(LogPurpose.COPY);
        assertThat(request.getValue().targetClusterId()).isEqualTo(cluster);
        verify(transfers, never()).executeByPlan(any(), any());
    }

    @Test
    void aRealRunWithoutAPlanHashIsRefused() {
        assertThatThrownBy(() -> tools.copyRecords(
                        cluster.toString(), "kafka.topic/orders", SELECTION, null, null, null, false, null))
                .isInstanceOf(McpError.class);
        verify(transfers, never()).executeByPlan(any(), any());
    }

    @Test
    void aRealRunWithTheHashStartsThatPlan() {
        when(transfers.executeByPlan(any(), any())).thenReturn(run());

        tools.copyRecords(cluster.toString(), "kafka.topic/orders", SELECTION, null, null, null, false, "abc");

        verify(transfers).executeByPlan(cluster, "abc");
    }
}
