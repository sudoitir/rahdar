package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicConfigChanges.ConfigChangeParams;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigPreview;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A held topic-setting change is checked again when it is released. */
class KafkaTopicConfigChangesTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final KafkaTopicConfigs configs = mock(KafkaTopicConfigs.class);
    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final AuditService audit = mock(AuditService.class);
    private final KafkaTopicConfigChanges changes =
            new KafkaTopicConfigChanges(configs, gateway, mock(OperationGate.class), audit, mock(ActorResolver.class));

    @Test
    void aReleasedChangeWhoseTopicMovedOnIsRefusedAndNothingIsCalled() {
        when(configs.preview(any(), any(), any())).thenReturn(new ConfigPreview(List.of(), true, "moved-on"));
        ConfigChangeParams held =
                new ConfigChangeParams(CLUSTER, "orders", Map.of("retention.ms", "1"), List.of(), "e");

        assertThatThrownBy(() -> changes.replay(held)).isInstanceOf(KafkaStaleException.class);

        verifyNoInteractions(gateway);
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }
}
