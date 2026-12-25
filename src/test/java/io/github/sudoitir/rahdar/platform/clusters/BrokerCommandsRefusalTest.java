package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.BrokerCommands.Command;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeOutcome;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeStatus;
import io.github.sudoitir.rahdar.support.Unanswered;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;

/** A command opens its audit row before it checks access, so a refused one leaves a {@code REFUSED} event. */
class BrokerCommandsRefusalTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final ClusterDirectory nodes = mock(ClusterDirectory.class);
    private final BrokerConnections connections = mock(BrokerConnections.class);
    private final AuditService audit = mock(AuditService.class);
    private final ClusterAccessGuard guard = mock(ClusterAccessGuard.class);
    private final ClusterFeatureService features = mock(ClusterFeatureService.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final BrokerCommands commands = new BrokerCommands(
            nodes,
            connections,
            audit,
            mock(ActorResolver.class),
            mock(SettingsService.class),
            guard,
            mock(WriteEvidence.class),
            gateway,
            features);

    private Command command() {
        return Command.builder()
                .clusterId(CLUSTER)
                .feature("subscriptions.manage")
                .permission("subscription:purge")
                .resources(List.of(ResourceRef.subscription("orders.in")))
                .auditAction("PURGE_QUEUE")
                .targetType("QUEUE")
                .targetName("orders.in")
                .action(node -> NodeStatus.APPLIED)
                .build();
    }

    @Test
    void aForbiddenCommandIsAuditedRefusedAndNeverReachesABroker() {
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), eq(false)))
                .thenReturn(event);
        doThrow(new AccessDeniedException("no subscription:purge")).when(guard).requireAll(eq(CLUSTER), any());

        var command = command();
        assertThatThrownBy(() -> commands.run(command)).isInstanceOf(AccessDeniedException.class);

        InOrder order = inOrder(audit, guard);
        order.verify(audit)
                .begin(any(), eq("PURGE_QUEUE"), eq("QUEUE"), eq("orders.in"), any(), any(), any(), eq(false));
        order.verify(guard).requireAll(eq(CLUSTER), any());
        order.verify(audit).refuse(event, "no subscription:purge");
        verify(audit, never()).fail(any(), any());
        verify(gateway, never()).node(any(UUID.class), any(UUID.class));
    }

    @Test
    void aFeatureTheClusterCannotDoIsRefusedWithItsReasonAfterTheAccessCheckAndNeverReachesABroker() {
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), eq(false)))
                .thenReturn(event);
        when(guard.holds(CLUSTER, "cluster:read")).thenReturn(true);
        doThrow(new io.github.sudoitir.rahdar.kernel.core.ConflictException(
                        ClustersProblems.FEATURE_UNAVAILABLE,
                        "Change subscriptions is not available on this cluster. Read-only."))
                .when(features)
                .require(CLUSTER, "subscriptions.manage", true);

        var command = Command.builder()
                .clusterId(CLUSTER)
                .feature("subscriptions.manage")
                .permission("subscription:purge")
                .resources(List.of(ResourceRef.subscription("orders.in")))
                .auditAction("PURGE_QUEUE")
                .targetType("QUEUE")
                .targetName("orders.in")
                .action(node -> NodeStatus.APPLIED)
                .build();
        assertThatThrownBy(() -> commands.run(command)).hasMessageContaining("Read-only");

        InOrder order = inOrder(guard, features, audit);
        order.verify(guard).requireAll(eq(CLUSTER), any());
        order.verify(features).require(CLUSTER, "subscriptions.manage", true);
        order.verify(audit).fail(eq(event), any());
        verify(gateway, never()).node(any(UUID.class), any(UUID.class));
    }

    /** The driver's failures that are no {@code ManagementRefusal}, such as a change this kind of resource has not. */
    @Test
    void aRefusalThatStopsTheCommandIsAuditedAsFailedWithWhatWasDoneBefore() {
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), eq(false)))
                .thenReturn(event);
        List<ClusterNode> live = List.of(node("a"), node("b"));
        when(nodes.nodes(CLUSTER)).thenReturn(live);
        AtomicInteger calls = new AtomicInteger();
        var command = Command.builder()
                .clusterId(CLUSTER)
                .feature("subscriptions.manage")
                .permission("subscription:purge")
                .auditAction("PURGE_QUEUE")
                .targetType("QUEUE")
                .targetName("orders.in")
                .action(node -> {
                    if (calls.getAndIncrement() == 0) {
                        return NodeStatus.APPLIED;
                    }
                    throw new IllegalArgumentException("not on this kind");
                })
                .build();

        assertThatThrownBy(() -> commands.run(command)).hasMessage("not on this kind");

        verify(audit).failPartial(event, 1, "not on this kind");
    }

    private static ClusterNode node(String name) {
        ClusterNode n = mock(ClusterNode.class);
        when(n.getId()).thenReturn(UUID.randomUUID());
        when(n.getName()).thenReturn(name);
        when(n.getNativeNodeId()).thenReturn(name);
        when(n.getManagementUrl()).thenReturn("http://" + name + ":8161/console/jolokia");
        when(n.getActive()).thenReturn(true);
        return n;
    }

    @Test
    void aHiddenResourceIsAuditedRefusedToo() {
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), eq(false)))
                .thenReturn(event);
        doThrow(new NotFoundException("queue", "orders.in")).when(guard).requireAll(eq(CLUSTER), any());

        var command = command();
        assertThatThrownBy(() -> commands.run(command)).isInstanceOf(NotFoundException.class);

        verify(audit).refuse(eq(event), any());
    }

    @Test
    void aNodeThatDidNotConfirmIsCountedApartFromTheOnesAppliedAndFailed() {
        LifecycleOutcome outcome =
                runOver(NodeStatus.APPLIED, Unanswered.change(), Unanswered.notSent(), NodeStatus.APPLIED);

        assertThat(outcome.nodes())
                .extracting(NodeOutcome::status)
                .containsExactly(NodeStatus.APPLIED, NodeStatus.IN_DOUBT, NodeStatus.FAILED, NodeStatus.APPLIED);
        assertThat(outcome.nodes().get(1).error()).contains(Unanswered.ADVICE);
        verify(audit).inDoubt(eq(event), anyLong(), contains("b: The broker did not confirm"), any());
        verify(audit, never()).finish(any(), anyBoolean(), anyLong(), any(), any());
    }

    @Test
    void aNodeThatWasNeverReachedIsFailed() {
        LifecycleOutcome outcome = runOver(NodeStatus.APPLIED, Unanswered.notSent());

        assertThat(outcome.nodes())
                .extracting(NodeOutcome::status)
                .containsExactly(NodeStatus.APPLIED, NodeStatus.FAILED);
        verify(audit).finish(eq(event), eq(true), anyLong(), contains(Unanswered.WORDS), any());
        verify(audit, never()).inDoubt(any(), anyLong(), any(), any());
    }

    @Test
    void aRefusalThatStopsTheCommandAfterANodeInDoubtLeavesItInDoubt() {
        assertThatThrownBy(() -> runOver(Unanswered.change(), new IllegalArgumentException("not on this kind")))
                .hasMessage("not on this kind");

        verify(audit).inDoubt(eq(event), eq(0L), contains("not on this kind"), any());
        verify(audit, never()).fail(any(), any());
    }

    /** Runs a command over one live node for each answer: a status, or what the node's call throws. */
    private LifecycleOutcome runOver(Object... answers) {
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), eq(false)))
                .thenReturn(event);
        List<ClusterNode> live = Stream.of("a", "b", "c", "d")
                .limit(answers.length)
                .map(BrokerCommandsRefusalTest::node)
                .toList();
        when(nodes.nodes(CLUSTER)).thenReturn(live);
        AtomicInteger calls = new AtomicInteger();
        return commands.run(Command.builder()
                .clusterId(CLUSTER)
                .feature("subscriptions.manage")
                .permission("subscription:purge")
                .auditAction("PURGE_QUEUE")
                .targetType("QUEUE")
                .targetName("orders.in")
                .action(node -> {
                    if (answers[calls.getAndIncrement()] instanceof NodeStatus status) {
                        return status;
                    }
                    throw (RuntimeException) answers[calls.get() - 1];
                })
                .build());
    }
}
