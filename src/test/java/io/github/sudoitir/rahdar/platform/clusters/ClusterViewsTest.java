package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KindView;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A cluster lists the views its system declares, and a system that declares none lists none (ADR-0244). */
class ClusterViewsTest {

    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final ClusterKinds kinds = new ClusterKinds(
            mock(BrokerSystems.class),
            mock(BrokerGateway.class),
            extensions,
            mock(ClusterDirectory.class),
            mock(ClusterKindStore.class),
            Clock.systemUTC());
    private final UUID cluster = UUID.randomUUID();

    private static KindView kind(String... verbs) {
        return new KindView("k", "SUBSCRIPTION", new KindName("Kind", "Kinds"), false, List.of(verbs));
    }

    @Test
    void artemisDeclaresDeadLettersAndTransfers() {
        when(extensions.forCluster(eq(cluster), eq(DeadLetterDestinations.class)))
                .thenReturn(Optional.of(mock(DeadLetterDestinations.class)));
        when(extensions.forCluster(eq(cluster), eq(DeadLetterTopics.class))).thenReturn(Optional.empty());

        assertThat(kinds.viewsOf(cluster, List.of(kind("move-messages")))).containsExactly("dead-letters", "transfers");
    }

    @Test
    void kafkaDeclaresDeadLettersFromItsTopicsAndTransfersFromTheCopyVerb() {
        when(extensions.forCluster(eq(cluster), eq(DeadLetterDestinations.class)))
                .thenReturn(Optional.empty());
        when(extensions.forCluster(eq(cluster), eq(DeadLetterTopics.class)))
                .thenReturn(Optional.of(mock(DeadLetterTopics.class)));

        assertThat(kinds.viewsOf(cluster, List.of(kind("copy-messages")))).containsExactly("dead-letters", "transfers");
    }

    @Test
    void rabbitmqDeclaresNeither() {
        when(extensions.forCluster(eq(cluster), any())).thenReturn(Optional.empty());

        assertThat(kinds.viewsOf(cluster, List.of(kind("browse")))).isEmpty();
    }
}
