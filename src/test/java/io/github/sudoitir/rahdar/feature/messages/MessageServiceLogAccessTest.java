package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.BacklogBreakdown;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.MessageExpiry;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.WholeClusterOperations;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * A caller who can read a group's subscription but not the topic behind it is told so (403, naming the permission),
 * not that the topic does not exist; a topic read directly stays hidden from a caller who cannot see it.
 */
class MessageServiceLogAccessTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final ResourceId GROUP = ResourceId.of("kafka.group-topic", "billing/orders");
    private static final ResourceId TOPIC = ResourceId.of("kafka.topic", "orders");

    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private MessageService service;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        SystemExtensions extensions = mock(SystemExtensions.class);
        BacklogBreakdown backlog = mock(BacklogBreakdown.class);
        when(backlog.read(CLUSTER, GROUP)).thenReturn(new BacklogBreakdown.Breakdown(Instant.now(), List.of(), TOPIC));
        when(extensions.require(CLUSTER, BacklogBreakdown.class)).thenReturn(backlog);
        LogBounds bounds = mock(LogBounds.class);
        when(bounds.partitions(any(), any())).thenReturn(new TreeMap<>());
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(bounds);
        // The subscription is readable; the topic is not, so the guard hides it.
        doThrow(new NotFoundException("destination", "orders"))
                .when(access)
                .requireResource(CLUSTER, ResourceRef.destination("orders"), "message:read");
        service = new MessageService(
                mock(QueueLocator.class),
                mock(ClusterDirectory.class),
                messages,
                mock(MessageExpiry.class),
                mock(AuditService.class),
                mock(ActorResolver.class),
                mock(SettingsService.class),
                mock(SseHub.class),
                access,
                mock(ContentPolicy.class),
                mock(ClearViewAudit.class),
                mock(OperationGate.class),
                extensions,
                new WholeClusterPurge(mock(WholeClusterOperations.class)),
                mock(LogFilterScan.class),
                new MessageProperties(5000, Duration.ofSeconds(1)),
                mock(ClusterKinds.class),
                mock(DeadLetterQueues.class));
    }

    private static void forbiddenOnDestinationRead(Throwable e) {
        assertThat(e).isInstanceOf(ResourceForbiddenException.class);
        assertThat(((ResourceForbiddenException) e).permission()).isEqualTo("destination:read");
        assertThat(((ResourceForbiddenException) e).name()).isEqualTo("orders");
    }

    @Test
    void everyPartitionThroughAGroupIsForbiddenNamingThePermission() {
        assertThatThrownBy(() -> service.browseSubscriptionLog(
                        CLUSTER, GROUP, MessageService.LogStart.parse("earliest", null), null, null, 10))
                .satisfies(MessageServiceLogAccessTest::forbiddenOnDestinationRead);
        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
    }

    @Test
    void onePartitionThroughAGroupIsForbiddenNamingThePermission() {
        assertThatThrownBy(() -> service.browseSubscriptionLog(
                        CLUSTER, GROUP, 0, MessageService.LogStart.parse("earliest", null), null, 10))
                .satisfies(MessageServiceLogAccessTest::forbiddenOnDestinationRead);
        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
    }

    @Test
    void oneRecordThroughAGroupIsForbiddenNamingThePermission() {
        assertThatThrownBy(() -> service.detailSubscriptionLog(CLUSTER, GROUP, 0, 3))
                .satisfies(MessageServiceLogAccessTest::forbiddenOnDestinationRead);
        verify(messages, never()).browseLog(any(), any(), anyInt(), any(), anyInt(), any());
    }

    @Test
    void aTopicReadDirectlyStaysHiddenFromACallerWhoCannotSeeIt() {
        assertThatThrownBy(() -> service.browseLog(
                        CLUSTER, TOPIC, MessageService.LogStart.parse("earliest", null), null, null, 10))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.detailLog(CLUSTER, TOPIC, 0, 3)).isInstanceOf(NotFoundException.class);
    }
}
