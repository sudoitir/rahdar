package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.KindLabel;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterView;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The dead-letter view answers from the discovery cache and never reads the brokers' settings. */
class DlqServiceTest {

    private final UUID clusterId = UUID.randomUUID();
    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final ClusterDirectory nodes = mock(ClusterDirectory.class);
    private final DeadLetterCache cache = mock(DeadLetterCache.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final DeadLetterDestinations own = mock(DeadLetterDestinations.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private DlqService service;

    private static Kind kind(String id, ResourceClass resourceClass, String singular) {
        Kind kind = mock(Kind.class);
        when(kind.id()).thenReturn(KindId.of(id));
        when(kind.resourceClass()).thenReturn(resourceClass);
        when(kind.label()).thenReturn(new KindLabel(singular, singular + "s"));
        return kind;
    }

    @BeforeEach
    void setUp() {
        service =
                new DlqService(snapshots, nodes, cache, kinds, mock(ClusterAccessGuard.class), permissions, extensions);
        ResourceFilter everything = mock(ResourceFilter.class);
        when(everything.readable(any())).thenReturn(true);
        when(permissions.filter(eq(clusterId), any(ResourceType.class))).thenReturn(everything);
        when(nodes.nodes(clusterId)).thenReturn(List.of());
        when(snapshots.forCluster(clusterId)).thenReturn(List.of());
        Kind address = kind("artemis.address", ResourceClass.DESTINATION, "address");
        Kind queue = kind("artemis.queue", ResourceClass.SUBSCRIPTION, "queue");
        when(kinds.catalogue(clusterId)).thenReturn(List.of(address, queue));
    }

    @Test
    void theAddressesComeFromTheCacheAndNoSettingsAreReadFromABroker() {
        when(extensions.forCluster(clusterId, DeadLetterDestinations.class)).thenReturn(Optional.of(own));
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(Map.of("custom.dla", "dead-letter"), Instant.now(), null));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isTrue();
        assertThat(view.destinations()).singleElement().satisfies(d -> {
            assertThat(d.name()).isEqualTo("custom.dla");
            assertThat(d.purpose()).isEqualTo("dead-letter");
            assertThat(d.kind()).isEqualTo("artemis.address");
        });
        verify(own, never()).defaults(any(), any());
    }

    @Test
    void settingsThatWereNeverReadAreUnavailableAndNothingIsInferredFromNames() {
        when(extensions.forCluster(clusterId, DeadLetterDestinations.class)).thenReturn(Optional.of(own));
        when(cache.of(clusterId)).thenReturn(new DeadLetterCache.Entry(Map.of(), null, "No node answers."));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isFalse();
        assertThat(view.destinations()).isEmpty();
        verify(own, never()).defaults(any(), any());
    }

    @Test
    void aSystemWithoutDeadLetterDestinationsHasNothingToShowAndTheCacheIsNotAsked() {
        when(extensions.forCluster(clusterId, DeadLetterDestinations.class)).thenReturn(Optional.empty());

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isFalse();
        assertThat(view.destinations()).isEmpty();
        verifyNoInteractions(cache);
    }
}
