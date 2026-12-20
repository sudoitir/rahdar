package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.SendMessageRequest;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.MessageExpiry;
import io.github.sudoitir.rahdar.platform.broker.MessageKind;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.WholeClusterOperations;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A send to a Kafka topic is refused in the service, before anything is audited or sent (ADR-0240). */
class MessageServiceSendTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);

    @Test
    void aSendToATopicIsRefusedNamingProduce() {
        when(kinds.partitioned(CLUSTER, "kafka.topic")).thenReturn(true);
        MessageService service = new MessageService(
                mock(QueueLocator.class),
                mock(ClusterDirectory.class),
                messages,
                mock(MessageExpiry.class),
                mock(AuditService.class),
                mock(ActorResolver.class),
                mock(SettingsService.class),
                mock(SseHub.class),
                mock(ClusterAccessGuard.class),
                mock(ContentPolicy.class),
                mock(ClearViewAudit.class),
                mock(OperationGate.class),
                mock(SystemExtensions.class),
                new WholeClusterPurge(mock(WholeClusterOperations.class)),
                mock(LogFilterScan.class),
                new MessageProperties(5000, Duration.ofSeconds(1)),
                kinds,
                mock(DeadLetterQueues.class));
        ResourceId topic = ResourceId.of("kafka.topic", "orders");

        assertThatThrownBy(() -> service.sendById(
                        CLUSTER,
                        topic,
                        ResourceClass.DESTINATION,
                        new SendMessageRequest(MessageKind.TEXT, true, "x", Map.of(), Map.of()),
                        false))
                .isInstanceOf(SendIsNotProduceException.class)
                .hasMessageContaining("produce");

        verify(messages, never()).sendById(any(), any(), any(), any(), any());
    }
}
