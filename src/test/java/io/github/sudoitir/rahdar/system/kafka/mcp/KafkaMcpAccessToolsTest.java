package io.github.sudoitir.rahdar.system.kafka.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.system.kafka.KafkaAclChanges;
import io.github.sudoitir.rahdar.system.kafka.KafkaAcls;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaChanges;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotas;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaPreviewView;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclPreview;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclResult;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The ACL tool previews by default and changes nothing without the etag and the confirm word. */
class KafkaMcpAccessToolsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String ACL = "[{\"principal\":\"User:app\",\"host\":\"*\",\"operation\":\"read\","
            + "\"permission\":\"allow\",\"resourceType\":\"topic\",\"pattern\":\"literal\",\"name\":\"orders\"}]";

    private final KafkaAcls acls = mock(KafkaAcls.class);
    private final KafkaAclChanges changes = mock(KafkaAclChanges.class);
    private final KafkaMcpAccessTools tools =
            new KafkaMcpAccessTools(acls, changes, mock(KafkaQuotas.class), mock(KafkaQuotaChanges.class));

    @Test
    void aCallWithoutDryRunFalsePreviewsAndWritesNothing() {
        when(acls.preview(any(), any())).thenReturn(new AclPreview(List.of(), List.of(), List.of(), 1, 0, "etag"));

        McpSchema.CallToolResult result = tools.kafkaChangeAcls(CLUSTER.toString(), ACL, null, null, null, null);

        assertThat(result.isError()).isFalse();
        ArgumentCaptor<AclChangeRequest> request = ArgumentCaptor.forClass(AclChangeRequest.class);
        verify(acls).preview(any(), request.capture());
        assertThat(request.getValue().add()).singleElement().extracting("name").isEqualTo("orders");
        assertThat(request.getValue().etag()).isNull();
        verify(changes, never()).apply(any(), any());
    }

    @Test
    void aRealRunNeedsTheEtagAndTheConfirmWord() {
        assertThatThrownBy(() -> tools.kafkaChangeAcls(CLUSTER.toString(), ACL, null, null, false, "acls"))
                .hasMessageContaining("etag");
        assertThatThrownBy(() -> tools.kafkaChangeAcls(CLUSTER.toString(), ACL, null, "etag", false, "yes"))
                .hasMessageContaining("confirm");
        verify(changes, never()).apply(any(), any());
    }

    @Test
    void aRealRunWithBothGoesThroughTheGatedService() {
        when(changes.apply(any(), any())).thenReturn(new AclResult(1, 0, "applied", List.of()));

        McpSchema.CallToolResult result = tools.kafkaChangeAcls(CLUSTER.toString(), ACL, null, "etag", false, "acls");

        assertThat(result.isError()).isFalse();
        verify(changes).apply(any(), any());
    }

    @Test
    void aQuotaCallPreviewsByDefaultAndARealRunNeedsTheEtagAndTheEntityLabel() {
        KafkaQuotas quotas = mock(KafkaQuotas.class);
        KafkaQuotaChanges quotaChanges = mock(KafkaQuotaChanges.class);
        KafkaMcpAccessTools quotaTools = new KafkaMcpAccessTools(acls, changes, quotas, quotaChanges);
        when(quotas.preview(any(), any()))
                .thenReturn(
                        new QuotaPreviewView(List.of(), List.of(), 1L, null, List.of(), false, true, List.of(), "e"));
        String entity = "[{\"type\":\"user\",\"name\":\"app\"}]";

        assertThat(quotaTools
                        .kafkaSetQuota(
                                CLUSTER.toString(), entity, "{\"producer_byte_rate\":1048576}", null, null, null, null)
                        .isError())
                .isFalse();
        verify(quotas).preview(any(), any());
        verify(quotaChanges, never()).apply(any(), any());

        assertThatThrownBy(() -> quotaTools.kafkaSetQuota(
                        CLUSTER.toString(), entity, "{\"producer_byte_rate\":1}", null, "e", false, "app"))
                .hasMessageContaining("user app");
        assertThatThrownBy(() -> quotaTools.kafkaSetQuota(
                        CLUSTER.toString(), entity, "{\"producer_byte_rate\":\"fast\"}", null, null, null, null))
                .hasMessageContaining("is a number");
        verify(quotaChanges, never()).apply(any(), any());
    }

    @Test
    void aMalformedAclListIsAMalformedCall() {
        assertThatThrownBy(() -> tools.kafkaChangeAcls(CLUSTER.toString(), "{not json", null, null, null, null))
                .hasMessageContaining("add must be");
    }
}
