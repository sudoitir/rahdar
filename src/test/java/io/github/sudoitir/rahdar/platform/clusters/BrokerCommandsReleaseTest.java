package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import io.github.sudoitir.rahdar.platform.clusters.BrokerCommands.Command;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeStatus;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A command that needs a release waits for every node that takes it (ADR-0258). */
class BrokerCommandsReleaseTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final BrokerVersion NEEDED = new BrokerVersion(2, 38, 0);

    private final ClusterDirectory nodes = mock(ClusterDirectory.class);
    private final BrokerConnections connections = mock(BrokerConnections.class);
    BrokerGateway gateway = mock(BrokerGateway.class);
    private final BrokerCommands commands = new BrokerCommands(
            nodes,
            connections,
            mock(AuditService.class),
            mock(ActorResolver.class),
            mock(SettingsService.class),
            mock(ClusterAccessGuard.class),
            mock(WriteEvidence.class),
            gateway,
            mock(ClusterFeatureService.class));

    private static ClusterNode node(String name, String version) {
        ClusterNode n = mock(ClusterNode.class);
        when(n.getId()).thenReturn(UUID.randomUUID());
        when(n.getName()).thenReturn(name);
        when(n.getNativeNodeId()).thenReturn(name);
        when(n.getManagementUrl()).thenReturn("http://" + name + ":8161/console/jolokia");
        when(n.getActive()).thenReturn(true);
        when(n.getVersion()).thenReturn(version);
        return n;
    }

    private Command.CommandBuilder command(boolean dryRun) {
        return Command.builder()
                .clusterId(CLUSTER)
                .feature("x.manage")
                .permission("x:write")
                .auditAction("X")
                .targetType("X")
                .targetName("x")
                .dryRun(dryRun)
                .requires(NEEDED)
                .action(node -> NodeStatus.APPLIED);
    }

    @Test
    void anOlderNodeRefusesTheWholeCommandAndIsNamedWithItsRelease() {
        List<ClusterNode> cluster = List.of(node("new", "2.57.0"), node("old", "2.35.0"));
        when(nodes.nodes(CLUSTER)).thenReturn(cluster);

        assertThatThrownBy(() -> commands.run(command(false).build()))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Artemis 2.38.0")
                .hasMessageContaining("old (2.35.0)")
                .hasMessageNotContaining("new (");
    }

    @Test
    void aDryRunIsRefusedTheSameWay() {
        List<ClusterNode> cluster = List.of(node("old", "2.35.0"));
        when(nodes.nodes(CLUSTER)).thenReturn(cluster);

        assertThatThrownBy(() -> commands.run(command(true).build())).isInstanceOf(ConflictException.class);
    }

    @Test
    void aNodeWithoutAReleaseDoesNotBlockTheCommand() {
        List<ClusterNode> cluster = List.of(node("new", "2.57.0"), node("unknown", null));
        when(nodes.nodes(CLUSTER)).thenReturn(cluster);

        var outcome = commands.run(command(true).build());

        assertThat(outcome.nodes()).extracting("status").containsOnly(NodeStatus.WOULD_APPLY);
    }
}
