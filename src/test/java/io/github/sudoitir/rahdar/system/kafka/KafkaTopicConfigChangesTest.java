package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.operation.Operations;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.internal.AuditRowWriter;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.core.PartitionProvisioner;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.WayBack;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.support.Unanswered;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicConfigChanges.ConfigChangeParams;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigPreview;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

/** A held topic-setting change is checked again when it is released. */
class KafkaTopicConfigChangesTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final KafkaTopicConfigs configs = mock(KafkaTopicConfigs.class);
    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final AuditService audit = mock(AuditService.class);
    private final KafkaTopicConfigChanges changes = new KafkaTopicConfigChanges(
            configs, gateway, mock(OperationGate.class), audit, mock(ActorResolver.class), mock(WayBack.class));

    @Test
    void aSecretInAFailureTheBrokerReportsNeverReachesTheAuditRow() {
        AuditRowWriter writer = mock(AuditRowWriter.class);
        AuditService real = spy(new AuditService(
                writer,
                mock(PartitionProvisioner.class),
                mock(AuditEventRepository.class),
                JsonMapper.builder().build(),
                mock(ScopeHierarchy.class),
                mock(ObjectProvider.class)));
        AuditEvent event = mock(AuditEvent.class);
        when(event.getId()).thenReturn(9L);
        doReturn(event).when(real).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        KafkaTopicConfigChanges viaRealAudit = new KafkaTopicConfigChanges(
                configs, gateway, mock(OperationGate.class), real, mock(ActorResolver.class), mock(WayBack.class));
        when(configs.preview(any(), any(), any())).thenReturn(new ConfigPreview(List.of(), true, "e"));
        when(gateway.cluster(CLUSTER)).thenThrow(new IllegalStateException("The broker said password=hunter2"));
        ConfigChangeParams held =
                new ConfigChangeParams(CLUSTER, "orders", Map.of("retention.ms", "1"), List.of(), "e");

        assertThatThrownBy(() -> viaRealAudit.replay(held)).isInstanceOf(IllegalStateException.class);

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(writer).fail(eq(9L), error.capture());
        assertThat(error.getValue()).doesNotContain("hunter2");
    }

    @Test
    void aReleasedChangeWhoseTopicMovedOnIsRefusedAndNothingIsCalled() {
        when(configs.preview(any(), any(), any())).thenReturn(new ConfigPreview(List.of(), true, "moved-on"));
        ConfigChangeParams held =
                new ConfigChangeParams(CLUSTER, "orders", Map.of("retention.ms", "1"), List.of(), "e");

        assertThatThrownBy(() -> changes.replay(held)).isInstanceOf(KafkaStaleException.class);

        verifyNoInteractions(gateway);
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void aChangeTheClusterDidNotConfirmIsInDoubtAndOneThatNeverLeftIsFailed() {
        ClusterConnection connection = mock(ClusterConnection.class);
        Operations operations = mock(Operations.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.operations()).thenReturn(operations);
        when(configs.preview(any(), any(), any())).thenReturn(new ConfigPreview(List.of(), true, "e"));
        when(operations.execute(any(), any(), any()))
                .thenThrow(Unanswered.timeout(Dispatch.IN_DOUBT), Unanswered.timeout(Dispatch.NOT_SENT));
        ConfigChangeParams held =
                new ConfigChangeParams(CLUSTER, "orders", Map.of("retention.ms", "1"), List.of(), "e");

        assertThatThrownBy(() -> changes.replay(held)).hasMessageContaining(Unanswered.ADVICE);
        verify(audit).inDoubt(any(), contains(Unanswered.WORDS));
        verify(audit, never()).fail(any(), any());

        assertThatThrownBy(() -> changes.replay(held)).isInstanceOf(RuntimeException.class);
        verify(audit).fail(any(), any());
    }
}
