package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.AttributeSchema;
import io.github.sudoitir.openbroker.model.Kind;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.KindLabel;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.Resources;
import io.github.sudoitir.openbroker.model.Verb;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KindView;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A kind is named for people by its driver, singular and plural, never by a rule of Rahdar's. */
class ClusterKindsTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final ClusterDirectory directory = mock(ClusterDirectory.class);
    private final ClusterKindStore store = mock(ClusterKindStore.class);
    private final Clock clock = mock(Clock.class);

    @BeforeEach
    void clockStands() {
        when(clock.instant()).thenReturn(Instant.parse("2026-12-05T10:00:00Z"));
    }

    private final ClusterKinds kinds =
            new ClusterKinds(mock(BrokerSystems.class), gateway, extensions, directory, store, clock);

    private static Kind kind(String id, ResourceClass resourceClass, KindLabel label) {
        return new Kind(
                KindId.of(id),
                label,
                resourceClass,
                Set.of(Verb.GET),
                Optional.empty(),
                new AttributeSchema(List.of()),
                Set.of());
    }

    private void driverHas(Kind... driverKinds) {
        ClusterConnection connection = mock(ClusterConnection.class);
        Resources resources = mock(Resources.class);
        when(connection.resources()).thenReturn(resources);
        when(resources.kinds()).thenReturn(List.of(driverKinds));
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
    }

    @Test
    void aSystemThatAcceptsQueueTransfersDeclaresTheExtensionAndOneThatDoesNotDoesNot() {
        when(extensions.forCluster(CLUSTER, TransferAcceptance.class))
                .thenReturn(Optional.of(mock(TransferAcceptance.class)));
        UUID other = UUID.randomUUID();
        when(extensions.forCluster(other, TransferAcceptance.class)).thenReturn(Optional.empty());

        assertThat(kinds.extensionsOf(CLUSTER)).contains("queue-transfers");
        assertThat(kinds.extensionsOf(other)).doesNotContain("queue-transfers");
    }

    @Test
    void kindsCarryTheDriversSingularAndPlural() {
        driverHas(
                kind("kafka.topic", ResourceClass.DESTINATION, KindLabel.of("Topic", "Topics")),
                kind("kafka.group", ResourceClass.SUBSCRIPTION, KindLabel.of("Consumer group", "Consumer groups")));

        assertThat(kinds.kindsOf(CLUSTER))
                .extracting(KindView::label)
                .containsExactly(new KindName("Topic", "Topics"), new KindName("Consumer group", "Consumer groups"));
    }

    @Test
    void anIdTextIsLabelledByTheClustersKind() {
        driverHas(kind("kafka.group", ResourceClass.SUBSCRIPTION, KindLabel.of("Consumer group", "Consumer groups")));

        ResourceIdTexts.Of ids = new ClusterResourceIdTexts(gateway).of(CLUSTER);

        assertThat(ids.kindLabel("kafka.group/billing")).isEqualTo(new KindName("Consumer group", "Consumer groups"));
        assertThat(ids.kindLabel(null)).isNull();
    }

    private static KindInfo registered(String id, ResourceClass resourceClass, String... metrics) {
        return new KindInfo(KindId.of(id), new KindName(id, id), resourceClass, null, Set.of(metrics));
    }

    @Test
    void aSystemReportsOnlyWhatItsSubscriptionKindsDeclare() {
        when(store.load(CLUSTER))
                .thenReturn(List.of(
                        registered("kafka.topic", ResourceClass.DESTINATION, "openbroker.enqueued"),
                        registered("kafka.group", ResourceClass.SUBSCRIPTION, "openbroker.backlog")));

        assertThat(kinds.reports(CLUSTER, "openbroker.backlog")).isTrue();
        assertThat(kinds.reports(CLUSTER, "openbroker.enqueued")).isFalse();
        assertThat(kinds.reports(CLUSTER, "openbroker.in_flight")).isFalse();
    }

    @Test
    void aClusterWhoseKindsAreNotKnownYetReportsEverything() {
        when(store.load(CLUSTER)).thenReturn(List.of());

        assertThat(kinds.reports(CLUSTER, "openbroker.enqueued")).isTrue();
    }

    @Test
    void anEmptyAnswerIsNotAskedAgainWithinTheTtlAndIsAfterIt() {
        Instant start = Instant.parse("2026-12-05T10:00:00Z");
        when(clock.instant()).thenReturn(start);
        when(store.load(CLUSTER)).thenReturn(List.of());

        kinds.registered(CLUSTER);
        when(clock.instant()).thenReturn(start.plus(ClusterKinds.EMPTY_TTL).minusSeconds(1));
        kinds.reports(CLUSTER, "openbroker.enqueued");
        verify(store, times(1)).load(CLUSTER);

        when(clock.instant()).thenReturn(start.plus(ClusterKinds.EMPTY_TTL));
        kinds.registered(CLUSTER);
        verify(store, times(2)).load(CLUSTER);
    }

    @Test
    void whatANewerReleaseStoredIsSeenByAReplicaThatDoesNotReadTheCluster() {
        Instant start = Instant.parse("2026-12-05T10:00:00Z");
        when(store.load(CLUSTER))
                .thenReturn(List.of(registered("kafka.group", ResourceClass.SUBSCRIPTION, "openbroker.backlog")));
        assertThat(kinds.reports(CLUSTER, "openbroker.enqueued")).isFalse();

        when(store.load(CLUSTER))
                .thenReturn(List.of(registered("kafka.group", ResourceClass.SUBSCRIPTION, "openbroker.enqueued")));
        when(clock.instant()).thenReturn(start.plus(ClusterKinds.STORED_TTL).minusSeconds(1));
        assertThat(kinds.reports(CLUSTER, "openbroker.enqueued")).isFalse();
        verify(store, times(1)).load(CLUSTER);

        when(clock.instant()).thenReturn(start.plus(ClusterKinds.STORED_TTL));
        assertThat(kinds.reports(CLUSTER, "openbroker.enqueued")).isTrue();
    }

    @Test
    void whatThisReplicasOwnDriverSaidIsKept() {
        driverHas(kind("kafka.group", ResourceClass.SUBSCRIPTION, KindLabel.of("Consumer group", "Consumer groups")));
        kinds.catalogue(CLUSTER);
        when(clock.instant()).thenReturn(Instant.parse("2026-12-06T10:00:00Z"));

        assertThat(kinds.registered(CLUSTER)).hasSize(1);
        verify(store, never()).load(CLUSTER);
    }

    @Test
    void kindsThatArriveReplaceTheKeptEmptyAnswer() {
        Instant start = Instant.parse("2026-12-05T10:00:00Z");
        when(clock.instant()).thenReturn(start);
        when(store.load(CLUSTER)).thenReturn(List.of());
        assertThat(kinds.registered(CLUSTER)).isEmpty();

        driverHas(kind("kafka.group", ResourceClass.SUBSCRIPTION, KindLabel.of("Consumer group", "Consumer groups")));
        kinds.catalogue(CLUSTER);

        assertThat(kinds.registered(CLUSTER)).extracting(KindInfo::id).containsExactly(KindId.of("kafka.group"));
    }

    private static ClusterNode node(String managementUrl) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getManagementUrl()).thenReturn(managementUrl);
        return node;
    }

    @Test
    void aClusterWhoseNodesHaveNoManagementUrlIsReadAsOne() {
        ClusterNode first = node(null);
        ClusterNode second = node(null);
        when(directory.nodes(CLUSTER)).thenReturn(List.of(first, second));

        assertThat(kinds.readAsOne(CLUSTER)).isTrue();
    }

    @Test
    void aClusterWithAManagementUrlOnANodeIsNot() {
        ClusterNode plain = node(null);
        ClusterNode managed = node("http://a:8161/console/jolokia");
        when(directory.nodes(CLUSTER)).thenReturn(List.of(plain, managed));

        assertThat(kinds.readAsOne(CLUSTER)).isFalse();
    }

    @Test
    void aClusterWithNoStoredNodeIsNot() {
        when(directory.nodes(CLUSTER)).thenReturn(List.of());

        assertThat(kinds.readAsOne(CLUSTER)).isFalse();
    }
}
