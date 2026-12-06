package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
    private final DeadLetterDestinations own = mock(DeadLetterDestinations.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final DeadLetterMappings mappings = mock(DeadLetterMappings.class);
    private DlqService service;

    private static KindInfo kind(String id, ResourceClass resourceClass, String singular) {
        return new KindInfo(KindId.of(id), new KindName(singular, singular + "s"), resourceClass, null);
    }

    @BeforeEach
    void setUp() {
        service = new DlqService(
                snapshots,
                nodes,
                cache,
                kinds,
                mock(ClusterAccessGuard.class),
                permissions,
                mappings,
                mock(SystemExtensions.class));
        ResourceFilter everything = mock(ResourceFilter.class);
        when(everything.readable(any())).thenReturn(true);
        when(permissions.filter(eq(clusterId), any(ResourceType.class))).thenReturn(everything);
        when(nodes.nodes(clusterId)).thenReturn(List.of());
        when(snapshots.forCluster(clusterId)).thenReturn(List.of());
        KindInfo address = kind("artemis.address", ResourceClass.DESTINATION, "address");
        KindInfo queue = kind("artemis.queue", ResourceClass.SUBSCRIPTION, "queue");
        when(kinds.registered(clusterId)).thenReturn(List.of(address, queue));
    }

    @Test
    void theAddressesComeFromTheCacheAndNoSettingsAreReadFromABroker() {
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(Map.of("custom.dla", "dead-letter"), Instant.now(), null, true));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isTrue();
        assertThat(view.destinations()).singleElement().satisfies(d -> {
            assertThat(d.name()).isEqualTo("custom.dla");
            assertThat(d.purpose()).isEqualTo("dead-letter");
            assertThat(d.kind()).isEqualTo("artemis.address");
        });
        verify(own, never()).defaults(any(), any());
        // Kinds come from what the replicas registered, never from a broker connection.
        verify(kinds, never()).catalogue(any());
    }

    @Test
    void settingsThatWereNeverReadAreUnavailableAndNothingIsInferredFromNames() {
        when(cache.of(clusterId)).thenReturn(new DeadLetterCache.Entry(Map.of(), null, "No node answers.", true));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isFalse();
        assertThat(view.destinations()).isEmpty();
        verify(own, never()).defaults(any(), any());
    }

    @Test
    void aSystemWithoutDeadLetterDestinationsHasNothingToShow() {
        when(cache.of(clusterId)).thenReturn(new DeadLetterCache.Entry(Map.of(), null, null, false));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isFalse();
        assertThat(view.destinations()).isEmpty();
        verifyNoInteractions(own);
    }

    @Test
    void anOperatorMappingIsListedWithItsSourceAndAnUnmappedBrokerDeclarationIsNot() {
        when(cache.of(clusterId))
                .thenReturn(
                        new DeadLetterCache.Entry(Map.of("declared.dlt", "dead-letter"), Instant.now(), null, true));
        DeadLetterMappingEntity mapping = new DeadLetterMappingEntity(
                clusterId, "artemis.address/mapped.dlt", List.of("artemis.address/orders"), "operator");
        when(mappings.entities(clusterId)).thenReturn(List.of(mapping));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.destinations())
                .extracting(d -> d.name() + ":" + d.source() + ":" + d.origins())
                .containsExactlyInAnyOrder("declared.dlt:broker:[]", "mapped.dlt:operator:[artemis.address/orders]");
    }
}
