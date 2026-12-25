package io.github.sudoitir.rahdar.system.kafka.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectors;
import io.github.sudoitir.rahdar.system.kafka.KafkaProblemException;
import io.github.sudoitir.rahdar.system.kafka.KafkaProblems;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorActionResult;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorConfigRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorCreateRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorList;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorPreviewView;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The connector tools preview by default, confirm with the connector's name, and echo no secret. */
class KafkaMcpConnectToolsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String SECRET = "hunter2-correct-horse";

    private final KafkaConnectors connectors = mock(KafkaConnectors.class);
    private final KafkaConnectorChanges changes = mock(KafkaConnectorChanges.class);
    private final KafkaMcpConnectTools tools = new KafkaMcpConnectTools(connectors, changes);

    private static ConnectorPreviewView preview() {
        return new ConnectorPreviewView(
                "create", "s3-sink", List.of(), List.of(), true, List.of(), List.of(), List.of(), false, "e1");
    }

    @Test
    void aChangeWithoutDryRunFalsePreviewsAndAppliesNothing() {
        when(changes.previewCreate(any(), any())).thenReturn(preview());

        McpSchema.CallToolResult result = tools.kafkaChangeConnector(
                CLUSTER.toString(),
                "create",
                "s3-sink",
                "{\"password\":\"" + SECRET + "\"}",
                null,
                null,
                null,
                null,
                null);

        assertThat(result.isError()).isFalse();
        assertThat(result.content().toString()).doesNotContain(SECRET);
        ArgumentCaptor<ConnectorCreateRequest> request = ArgumentCaptor.forClass(ConnectorCreateRequest.class);
        verify(changes).previewCreate(eq(CLUSTER), request.capture());
        assertThat(request.getValue().config()).containsEntry("password", SECRET);
        assertThat(request.getValue().toString()).doesNotContain(SECRET);
        verify(changes, never()).applyCreate(any(), any());
    }

    @Test
    void aRealRunNeedsTheEtagAndTheConnectorsName() {
        assertThatThrownBy(() -> tools.kafkaChangeConnector(
                        CLUSTER.toString(), "delete", "s3-sink", null, null, null, null, false, "s3-sink"))
                .hasMessageContaining("etag");
        assertThatThrownBy(() -> tools.kafkaChangeConnector(
                        CLUSTER.toString(), "delete", "s3-sink", null, null, null, "e1", false, "yes"))
                .hasMessageContaining("s3-sink");
        assertThatThrownBy(() -> tools.kafkaControlConnector(
                        CLUSTER.toString(), "s3-sink", "restart", null, null, "e1", false, "nope"))
                .hasMessageContaining("s3-sink");
        verify(changes, never()).applyAction(any(), any(), any());
    }

    @Test
    void aRealDeleteGoesThroughTheGatedService() {
        when(changes.applyAction(any(), any(), any()))
                .thenReturn(new ConnectorActionResult("delete", "s3-sink", null, "applied", List.of()));

        McpSchema.CallToolResult result = tools.kafkaChangeConnector(
                CLUSTER.toString(), "delete", "s3-sink", null, null, null, "e1", false, "s3-sink");

        assertThat(result.isError()).isFalse();
        verify(changes).applyAction(eq(CLUSTER), eq("s3-sink"), any());
    }

    @Test
    void aMalformedSettingsObjectIsAMalformedCallThatDoesNotEchoTheValue() {
        assertThatThrownBy(() -> tools.kafkaChangeConnector(
                        CLUSTER.toString(), "update", "s3-sink", null, "{password:" + SECRET, null, null, null, null))
                .hasMessageContaining("set must be a JSON object")
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void aMissingConnectorAndAnInvalidConfigAreProblemsTheAgentCanActOn() {
        when(connectors.detail(any(), any()))
                .thenThrow(new KafkaProblemException(KafkaProblems.CONNECTOR_NOT_FOUND, "No connector named gone."));
        when(changes.applyCreate(any(), any()))
                .thenThrow(new KafkaProblemException(KafkaProblems.INVALID_CONNECTOR_CONFIG, "topics: required"));

        McpSchema.CallToolResult missing = tools.kafkaDescribeConnector(CLUSTER.toString(), "gone");
        McpSchema.CallToolResult invalid = tools.kafkaChangeConnector(
                CLUSTER.toString(), "create", "s3-sink", "{}", null, null, "e1", false, "s3-sink");

        assertThat(missing.isError()).isTrue();
        assertThat(missing.content().toString())
                .contains("No connector named gone.")
                .doesNotContain("bug");
        assertThat(invalid.isError()).isTrue();
        assertThat(invalid.content().toString()).contains("topics: required").doesNotContain("bug");
    }

    @Test
    void anInDoubtChangeTellsTheAgentItMayHaveHappenedAndToReadItBeforeRetrying() {
        when(changes.applyAction(any(), any(), any()))
                .thenThrow(
                        new KafkaProblemException(
                                KafkaProblems.CONNECTOR_IN_DOUBT,
                                "The Connect cluster did not confirm the change, so it may or may not have been applied. Connect said: timed out."));

        McpSchema.CallToolResult result = tools.kafkaChangeConnector(
                CLUSTER.toString(), "delete", "s3-sink", null, null, null, "e1", false, "s3-sink");

        assertThat(result.isError()).isTrue();
        assertThat(result.content().toString())
                .contains("Connect said: timed out.")
                .contains("Read the connector again")
                .contains("kafka_describe_connector")
                .doesNotContain("bug");
    }

    @Test
    void anAddressTheEndpointPolicyRefusesIsReportedWithItsReason() {
        when(connectors.list(any(), any(), any(), any()))
                .thenThrow(new EndpointRefusedException(
                        "connectUrl",
                        new EndpointPolicy.Refusal(
                                "link-local", "connect.example", "169.254.169.254", "The address is link-local.")));

        McpSchema.CallToolResult result = tools.kafkaListConnectors(CLUSTER.toString(), null, null, null);

        assertThat(result.isError()).isTrue();
        assertThat(result.content().toString()).contains("link-local").doesNotContain("bug");
    }

    @Test
    void anUnknownActionIsRefused() {
        assertThatThrownBy(() -> tools.kafkaChangeConnector(
                        CLUSTER.toString(), "explode", "s3-sink", null, null, null, null, null, null))
                .hasMessageContaining("create, update or delete");
        assertThatThrownBy(() -> tools.kafkaControlConnector(
                        CLUSTER.toString(), "s3-sink", "delete", null, null, null, null, null))
                .hasMessageContaining("pause, resume or restart");
    }

    @Test
    void theReadToolsAnswerThroughTheService() {
        when(connectors.list(any(), any(), any(), any()))
                .thenReturn(new ConnectorList(false, "unreachable", null, List.of(), false, 0));

        McpSchema.CallToolResult result = tools.kafkaListConnectors(CLUSTER.toString(), null, null, null);

        assertThat(result.isError()).isFalse();
        assertThat(result.content().toString()).contains("unreachable");
    }

    /** A masked setting reads null, and an agent sends back what it read. */
    @Test
    void aNullSettingStaysNullAndIsNotTheWord() {
        when(changes.previewUpdate(any(), any(), any())).thenReturn(preview());

        tools.kafkaChangeConnector(
                CLUSTER.toString(), "update", "s3-sink", null, "{\"password\":null}", null, null, null, null);

        ArgumentCaptor<ConnectorConfigRequest> request = ArgumentCaptor.forClass(ConnectorConfigRequest.class);
        verify(changes).previewUpdate(eq(CLUSTER), eq("s3-sink"), request.capture());
        assertThat(request.getValue().set()).containsEntry("password", null);
    }
}
