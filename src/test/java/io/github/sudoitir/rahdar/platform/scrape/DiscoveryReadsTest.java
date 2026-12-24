package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.KindLabel;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Ends;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames.Name;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** What the discovery tier records from a cluster, and what it keeps and says when a read fails. */
class DiscoveryReadsTest {

    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");
    private static final Map<String, Ends> ENDS = Map.of("orders", new Ends("a", List.of(7L), false, false));

    private final UUID clusterId = UUID.randomUUID();
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final DeadLetterCache deadLetters = mock(DeadLetterCache.class);
    private final DestinationNames names = mock(DestinationNames.class);
    private final DeadLetterDestinations own = mock(DeadLetterDestinations.class);
    private final Resources resources = mock(Resources.class);
    private final LogEnds logEnds = mock(LogEnds.class);
    private final LogBounds logs = mock(LogBounds.class);
    private final Clock clock = mock(Clock.class);
    private DiscoveryReads reads;

    @BeforeEach
    void wire() {
        when(clock.instant()).thenReturn(NOW);
        when(logEnds.now()).thenReturn(NOW);
        reads = new DiscoveryReads(
                directory,
                kinds,
                gateway,
                extensions,
                deadLetters,
                names,
                logEnds,
                mock(LastUse.class),
                mock(UnreadLosses.class),
                clock);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(clusterId)).thenReturn(connection);
        when(connection.resources()).thenReturn(resources);
        when(extensions.forCluster(clusterId, DeadLetterDestinations.class)).thenReturn(Optional.empty());
        when(kinds.catalogue(clusterId)).thenReturn(List.of());
    }

    private static ClusterNode node(String url, String error) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(UUID.randomUUID());
        when(node.getManagementUrl()).thenReturn(url);
        when(node.getLastError()).thenReturn(error);
        return node;
    }

    private static Kind destinationKind() {
        Kind kind = mock(Kind.class);
        when(kind.id()).thenReturn(KindId.of("kafka.topic"));
        when(kind.resourceClass()).thenReturn(ResourceClass.DESTINATION);
        when(kind.label()).thenReturn(new KindLabel("topic", "topics"));
        return kind;
    }

    private static Partial<ResourcePage> page(String... topics) {
        ResourcePage page = mock(ResourcePage.class);
        List<Resource> items = Arrays.stream(topics)
                .map(t -> {
                    Resource r = mock(Resource.class);
                    when(r.id()).thenReturn(ResourceId.of("kafka.topic", t));
                    return r;
                })
                .toList();
        when(page.items()).thenReturn(items);
        when(page.continueToken()).thenReturn(Optional.empty());
        @SuppressWarnings("unchecked")
        Partial<ResourcePage> partial = mock(Partial.class);
        when(partial.orThrow()).thenReturn(page);
        return partial;
    }

    @SuppressWarnings("unchecked")
    private List<Name> recorded() {
        ArgumentCaptor<List<Name>> captor = ArgumentCaptor.forClass(List.class);
        verify(names).replace(eq(clusterId), captor.capture());
        return captor.getValue();
    }

    @Test
    void theEndsOfTheTopicsAreRecordedWhenTheLastReadNoLongerHolds() {
        when(extensions.forCluster(clusterId, LogBounds.class)).thenReturn(Optional.of(logs));
        when(logs.ends(clusterId)).thenReturn(Optional.of(ENDS));

        reads.read(clusterId);
        verify(logs, never()).ends(clusterId);

        when(logEnds.due(clusterId)).thenReturn(true);
        reads.read(clusterId);
        verify(logEnds).record(clusterId, ENDS, NOW);
    }

    @Test
    void aFailedReadOfTheEndsRecordsNothing() {
        when(extensions.forCluster(clusterId, LogBounds.class)).thenReturn(Optional.of(logs));
        when(logEnds.due(clusterId)).thenReturn(true);
        when(logs.ends(clusterId)).thenThrow(new IllegalStateException("no broker answers"));

        reads.read(clusterId);

        verify(logEnds, never()).record(any(), any(), any());

        reads.read(clusterId);
        verify(logs, times(1)).ends(clusterId);

        when(clock.instant()).thenReturn(NOW.plus(Duration.ofMinutes(10)));
        reads.read(clusterId);
        verify(logs, times(2)).ends(clusterId);
    }

    @Test
    void warmingLoadsTheKindsAndAFailureIsRetriedLaterNotThrown() {
        reads.warm(clusterId);
        verify(kinds).catalogue(clusterId);

        when(kinds.catalogue(clusterId)).thenThrow(new IllegalStateException("no connection yet"));

        assertThatCode(() -> reads.warm(clusterId)).doesNotThrowAnyException();
    }

    @Test
    void aSystemWithoutDeadLetterSettingsHasNothingRecordedForThem() {
        reads.read(clusterId);

        verifyNoInteractions(deadLetters);
    }

    @Test
    void theDeadLetterSettingsOfTheFirstAnsweringNodeAreRecorded() {
        when(extensions.forCluster(clusterId, DeadLetterDestinations.class)).thenReturn(Optional.of(own));
        ClusterNode down = node("http://a", "refused");
        ClusterNode up = node("http://b", null);
        ClusterNode unmanaged = node(null, null);
        when(directory.nodes(clusterId)).thenReturn(List.of(down, up, unmanaged));
        when(own.defaults(clusterId, up.getId())).thenReturn(Optional.of(Map.of("DLQ", "dead-letter")));

        reads.read(clusterId);

        verify(deadLetters).replace(clusterId, Map.of("DLQ", "dead-letter"));
        verify(deadLetters, never()).failed(any(), anyString());
    }

    @Test
    void aNodeThatCannotReadItsSettingsIsSkippedAndAFailureOnEveryNodeKeepsTheLastRowsAndSaysWhy() {
        when(extensions.forCluster(clusterId, DeadLetterDestinations.class)).thenReturn(Optional.of(own));
        ClusterNode a = node("http://a", null);
        ClusterNode b = node("http://b", null);
        when(directory.nodes(clusterId)).thenReturn(List.of(a, b));
        when(own.defaults(clusterId, a.getId())).thenThrow(new IllegalStateException("timeout"));
        when(own.defaults(clusterId, b.getId())).thenReturn(Optional.empty());

        reads.read(clusterId);

        verify(deadLetters, never()).replace(any(), any());
        verify(deadLetters).failed(clusterId, "The address settings could not be read from any node.");
    }

    @Test
    void aClusterWithNoAnsweringManagedNodeSaysSo() {
        when(extensions.forCluster(clusterId, DeadLetterDestinations.class)).thenReturn(Optional.of(own));
        ClusterNode refused = node("http://a", "refused");
        when(directory.nodes(clusterId)).thenReturn(List.of(refused));

        reads.read(clusterId);

        verify(deadLetters).failed(clusterId, "No node with a management URL answers.");
    }

    @Test
    void aSystemWithNoDestinationKindsRecordsNoNames() {
        reads.read(clusterId);

        assertThat(recorded()).isEmpty();
    }

    @Test
    void aClusterReadAsOneIsListedOnceWithoutANodeScope() {
        Kind topics = destinationKind();
        when(kinds.catalogue(clusterId)).thenReturn(List.of(topics));
        when(kinds.readAsOne(clusterId)).thenReturn(true);
        Partial<ResourcePage> all = page("orders", "payments");
        when(resources.read(any(ResourceQuery.class))).thenReturn(all);

        reads.read(clusterId);

        assertThat(recorded()).extracting(Name::name).containsExactly("orders", "payments");
        assertThat(recorded()).allSatisfy(n -> {
            assertThat(n.kind()).isEqualTo("kafka.topic");
            assertThat(n.kindLabel()).isEqualTo("topic");
        });
    }

    @Test
    void everyNodeThatAnswersAddsItsNamesAndADestinationOfAnotherKindIsIgnored() {
        Kind topics = destinationKind();
        when(kinds.catalogue(clusterId)).thenReturn(List.of(topics));
        ClusterNode a = node("http://a", null);
        ClusterNode b = node("http://b", null);
        when(directory.nodes(clusterId)).thenReturn(List.of(a, b));
        Partial<ResourcePage> first = page("orders");
        Partial<ResourcePage> second = page("orders", "refunds");
        when(resources.read(any(ResourceQuery.class))).thenReturn(first, second);

        reads.read(clusterId);

        assertThat(recorded()).extracting(Name::name).containsExactly("orders", "refunds");
        verify(names, never()).partial(any(), any(), anyString());
    }

    @Test
    void aNodeThatFailsLeavesWhatWasKnownAndRecordsTheFailure() {
        Kind topics = destinationKind();
        when(kinds.catalogue(clusterId)).thenReturn(List.of(topics));
        ClusterNode a = node("http://a", null);
        ClusterNode b = node("http://b", null);
        when(directory.nodes(clusterId)).thenReturn(List.of(a, b));
        Partial<ResourcePage> only = page("orders");
        when(resources.read(any(ResourceQuery.class)))
                .thenReturn(only)
                .thenThrow(new IllegalStateException("node b is down"));

        reads.read(clusterId);

        verify(names, never()).replace(any(), any());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Name>> added = ArgumentCaptor.forClass(List.class);
        verify(names)
                .partial(eq(clusterId), added.capture(), eq("The destinations could not be listed from every node."));
        assertThat(added.getValue()).extracting(Name::name).containsExactly("orders");
    }

    @Test
    void whenNoNodeCanListItTheFailureIsRecordedAndNothingIsReplaced() {
        Kind topics = destinationKind();
        when(kinds.catalogue(clusterId)).thenReturn(List.of(topics));
        ClusterNode only = node("http://a", null);
        when(directory.nodes(clusterId)).thenReturn(List.of(only));
        when(resources.read(any(ResourceQuery.class))).thenThrow(new IllegalStateException("down"));

        reads.read(clusterId);

        verify(names, never()).replace(any(), any());
        verify(names).failed(clusterId, "The destinations could not be listed.");
    }

    @Test
    void aClusterWithNoAnsweringNodeRecordsThatInsteadOfListing() {
        Kind topics = destinationKind();
        when(kinds.catalogue(clusterId)).thenReturn(List.of(topics));
        ClusterNode refused = node("http://a", "refused");
        when(directory.nodes(clusterId)).thenReturn(List.of(refused));

        reads.read(clusterId);

        verify(names).failed(clusterId, "No node with a management URL answers.");
        verify(resources, never()).read(any(ResourceQuery.class));
    }

    @Test
    void kindsThatCannotBeLoadedAreRecordedAsAFailureOfTheListing() {
        when(kinds.catalogue(clusterId)).thenThrow(new IllegalStateException("no connection"));

        reads.read(clusterId);

        verify(names).failed(clusterId, "The destinations could not be listed.");
    }
}
