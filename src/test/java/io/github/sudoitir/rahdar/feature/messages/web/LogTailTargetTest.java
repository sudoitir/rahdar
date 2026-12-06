package io.github.sudoitir.rahdar.feature.messages.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.rabbitmq.admin.RabbitMqKinds;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets.Target;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What a tail may follow, checked by the real {@link ResourceTargets} over RabbitMQ's real kinds: a stream is a
 * subscription that is itself a log, and following it must not be refused as "not a destination".
 */
class LogTailTargetTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final ResourceTargets targets = targets();

    private static ResourceTargets targets() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        Resources resources = mock(Resources.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.resources()).thenReturn(resources);
        when(resources.kinds()).thenReturn(RabbitMqKinds.all());
        return new ResourceTargets(mock(ClusterAccessGuard.class), gateway);
    }

    @Test
    void aStreamIsAcceptedAsTheSubscriptionItIs() {
        Target target = targets.require(
                CLUSTER, "rabbitmq.stream", "%2F/audit-log", ResourceClass.DESTINATION, ResourceClass.SUBSCRIPTION);

        assertThat(target.resourceClass()).isEqualTo(ResourceClass.SUBSCRIPTION);
        assertThat(target.name()).isEqualTo("audit-log");
    }
}
