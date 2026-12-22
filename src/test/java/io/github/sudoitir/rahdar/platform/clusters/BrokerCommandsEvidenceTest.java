package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ManagementRefusal;
import io.github.sudoitir.rahdar.platform.clusters.BrokerCommands.Command;
import io.github.sudoitir.rahdar.platform.clusters.BrokerCommands.NodeAction;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeStatus;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What a command's answers teach about the account: for the feature it acted through and for no other. */
class BrokerCommandsEvidenceTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String DIVERTS = "routing.manage";

    private final ClusterDirectory nodes = mock(ClusterDirectory.class);
    private final WriteEvidence evidence = mock(WriteEvidence.class);
    private final BrokerCommands commands = new BrokerCommands(
            nodes,
            mock(BrokerConnections.class),
            mock(AuditService.class),
            mock(ActorResolver.class),
            mock(SettingsService.class),
            mock(ClusterAccessGuard.class),
            evidence,
            mock(BrokerGateway.class),
            mock(ClusterFeatureService.class));

    @BeforeEach
    void twoLiveNodes() {
        List<ClusterNode> live = List.of(node("a"), node("b"));
        when(nodes.nodes(CLUSTER)).thenReturn(live);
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

    private LifecycleOutcome run(boolean dryRun, NodeAction action) {
        return commands.run(Command.builder()
                .clusterId(CLUSTER)
                .feature(DIVERTS)
                .permission("route:write")
                .auditAction("CREATE_DIVERT")
                .targetType("DIVERT")
                .targetName("d")
                .dryRun(dryRun)
                .action(action)
                .build());
    }

    private static NodeAction failing(RuntimeException e) {
        return target -> {
            throw e;
        };
    }

    @ParameterizedTest
    @EnumSource(
            value = BrokerConnectionException.Kind.class,
            names = {"CREDENTIALS_REJECTED", "NOT_AUTHORIZED"})
    void aRefusalOfTheAccountIsRecordedOnceForTheCommandsFeature(BrokerConnectionException.Kind kind) {
        run(false, failing(new BrokerConnectionException(kind, "no")));

        verify(evidence).recordWriteRefused(CLUSTER, DIVERTS, "no");
        verifyNoMoreInteractions(evidence);
    }

    @Test
    void oneNodeThatRefusesOutweighsAnotherThatAllowed() {
        AtomicInteger calls = new AtomicInteger();

        LifecycleOutcome outcome = run(false, target -> {
            if (calls.getAndIncrement() == 0) {
                throw new BrokerConnectionException(BrokerConnectionException.Kind.NOT_AUTHORIZED, "no");
            }
            return NodeStatus.APPLIED;
        });

        assertThat(outcome.nodes()).extracting(n -> n.status()).containsExactly(NodeStatus.FAILED, NodeStatus.APPLIED);
        verify(evidence).recordWriteRefused(CLUSTER, DIVERTS, "no");
        verify(evidence, never()).recordWriteSucceeded(any(), anyString());
    }

    @Test
    void aSuccessIsRecordedForTheFeatureAndSoIsAStateAlreadyReached() {
        run(false, target -> NodeStatus.APPLIED);
        run(false, failing(new ManagementRefusal(ManagementRefusal.Kind.ALREADY, "there")));

        verify(evidence, times(2)).recordWriteSucceeded(CLUSTER, DIVERTS);
        verifyNoMoreInteractions(evidence);
    }

    @Test
    void aFailureThatSaysNothingAboutTheAccountRecordsNothing() {
        run(false, failing(new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "reset")));
        run(false, failing(new ManagementRefusal(ManagementRefusal.Kind.ARGUMENT, "bad filter")));

        verifyNoInteractions(evidence);
    }

    @Test
    void aDryRunRecordsNothing() {
        run(true, failing(new IllegalStateException("never called")));

        verifyNoInteractions(evidence);
    }

    @Test
    void aCommandNamesItsFeature() {
        var unnamed = Command.builder().clusterId(CLUSTER);

        assertThatNullPointerException().isThrownBy(unnamed::build).withMessage("feature");
    }
}
