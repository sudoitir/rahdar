package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Requirement;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureRegistry;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Found;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService.Cause;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureStore.Look;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureStore.Stored;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.FeatureEntryView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeReach;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class ClusterFeatureServiceTest {

    private static final ClusterFeatureDef SCHEMAS = ClusterFeatureDef.read(
            "kafka.schemas", "Schemas", "data", new Requirement.HasCapability("kafka.schema-registry"));

    private final UUID cluster = UUID.randomUUID();
    private final FeatureRegistry registry = mock(FeatureRegistry.class);
    private final ClusterFeatureStore store = mock(ClusterFeatureStore.class);
    private final FeatureFactsReader facts = mock(FeatureFactsReader.class);
    private final ClusterOwnership ownership = mock(ClusterOwnership.class);
    private final SseHub hub = mock(SseHub.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);
    private final RahdarBus bus = mock(RahdarBus.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private ClusterFeatureService service;

    @BeforeEach
    void setUp() {
        FeatureDescriptor module = FeatureDescriptor.builder()
                .id("kafka")
                .title("Kafka")
                .kind(FeatureDescriptor.Kind.FEATURE)
                .clusterFeature(SCHEMAS)
                .build();
        when(registry.enabled()).thenReturn(List.of(module));
        when(ownership.owns(cluster)).thenReturn(true);
        service = new ClusterFeatureService(
                registry, store, facts, ownership, mock(CapabilityAssessments.class), hub, bus, extensions, clock);
    }

    @Test
    void previewEvaluatesTheLedgerOverWhatACheckFoundAndStoresNothing() {
        List<AccessFinding> access =
                List.of(new AccessFinding("kafka.schema-registry", "UNAVAILABLE", "No registry.", null, null));
        List<NodeReach> nodes =
                List.of(new NodeReach("1", "h:9092", List.of("BROKER"), "OK", null, null, null, null, "ACTIVE"));
        when(facts.preview("kafka", access, nodes)).thenReturn(factsWith(FeatureState.UNAVAILABLE));

        List<FeatureEntryView> preview = service.preview("kafka", access, nodes);

        assertThat(preview).singleElement().satisfies(entry -> {
            assertThat(entry.id()).isEqualTo("kafka.schemas");
            assertThat(entry.state()).isEqualTo(FeatureState.UNAVAILABLE);
            assertThat(entry.reason()).isEqualTo("r");
        });
        verify(store, never()).save(any(), any(), any(), any());
        verify(facts, never()).live(any());
    }

    private static Facts factsWith(FeatureState registry) {
        Map<String, CapabilityFact> capabilities =
                registry == null ? Map.of() : Map.of("kafka.schema-registry", new CapabilityFact(registry, "r", null));
        return new Facts("kafka", "Kafka", true, Set.of(), Set.of(), Set.of(), capabilities, List.of());
    }

    private void reads(FeatureState registry, boolean reached) {
        when(facts.live(cluster)).thenReturn(new FeatureFactsReader.Read(factsWith(registry), reached));
    }

    private Entry stored(FeatureState state) {
        return FeatureLedger.evaluate(List.of(SCHEMAS), factsWith(state == FeatureState.UNKNOWN ? null : state))
                .getFirst();
    }

    private void storedLedger(FeatureState state, boolean stale) {
        when(store.load(cluster))
                .thenReturn(Optional.of(
                        new Stored(1, Instant.parse("2026-12-12T09:00:00Z"), stale, List.of(stored(state)))));
    }

    @SuppressWarnings("unchecked")
    private List<Entry> saved() {
        ArgumentCaptor<List<Entry>> captor = ArgumentCaptor.forClass(List.class);
        verify(store).save(eq(cluster), captor.capture(), any(), any());
        return captor.getValue();
    }

    @Test
    void aPeriodicDowngradeIsHeldUntilTheNextOneAgrees() {
        storedLedger(FeatureState.AVAILABLE, false);
        reads(FeatureState.UNAVAILABLE, true);
        when(store.save(eq(cluster), any(), any(), any())).thenReturn(false);

        service.assess(cluster, Cause.PERIODIC);
        assertThat(saved().getFirst().state()).isEqualTo(FeatureState.AVAILABLE);

        org.mockito.Mockito.clearInvocations(store);
        storedLedger(FeatureState.AVAILABLE, false);
        service.assess(cluster, Cause.PERIODIC);
        assertThat(saved().getFirst().state()).isEqualTo(FeatureState.UNAVAILABLE);
    }

    @Test
    void anAssessmentWithoutADatabaseEndsQuietlyAndTheNextOneRuns() {
        reads(FeatureState.AVAILABLE, true);
        when(store.load(cluster)).thenThrow(new IllegalStateException("no database"));
        when(store.markStale(cluster)).thenThrow(new IllegalStateException("no database"));

        // It runs on a thread of its own, where nothing would catch what it throws.
        assertThatCode(() -> service.assess(cluster, Cause.EVENT)).doesNotThrowAnyException();

        org.mockito.Mockito.reset(store);
        when(store.load(cluster)).thenReturn(Optional.empty());
        service.assess(cluster, Cause.EVENT);
        assertThat(saved().getFirst().state()).isEqualTo(FeatureState.AVAILABLE);
    }

    @Test
    void anEventThatArrivesDuringAPassRunsOneMorePassWhenItEnds() {
        storedLedger(FeatureState.AVAILABLE, false);
        when(store.save(eq(cluster), any(), any(), any())).thenReturn(false);
        java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        when(facts.live(cluster)).thenAnswer(call -> {
            if (reads.getAndIncrement() == 0) {
                // The refusal lands while the periodic pass is still reading the broker.
                service.assess(cluster, Cause.EVENT);
            }
            return new FeatureFactsReader.Read(factsWith(FeatureState.UNAVAILABLE), true);
        });

        service.assess(cluster, Cause.PERIODIC);

        assertThat(reads).hasValue(2);
    }

    @Test
    void anEventDowngradeAppliesAtOnce() {
        storedLedger(FeatureState.AVAILABLE, false);
        reads(FeatureState.UNAVAILABLE, true);
        when(store.save(eq(cluster), any(), any(), any())).thenReturn(true);

        service.assess(cluster, Cause.EVENT);

        assertThat(saved().getFirst().state()).isEqualTo(FeatureState.UNAVAILABLE);
        verify(hub).publish(cluster, "features");
    }

    @Test
    void anUpgradeAppliesAtOnceEvenWhenPeriodic() {
        storedLedger(FeatureState.UNAVAILABLE, false);
        reads(FeatureState.AVAILABLE, true);
        when(store.save(eq(cluster), any(), any(), any())).thenReturn(true);

        service.assess(cluster, Cause.PERIODIC);

        assertThat(saved().getFirst().state()).isEqualTo(FeatureState.AVAILABLE);
    }

    @Test
    void aClusterThatDoesNotAnswerKeepsItsLedgerAndIsMarkedStale() {
        storedLedger(FeatureState.UNAVAILABLE, false);
        reads(null, false);
        when(store.markStale(cluster)).thenReturn(true);

        service.assess(cluster, Cause.EVENT);

        verify(store, never()).save(any(), any(), any(), any());
        verify(store).markStale(cluster);
        verify(hub).publish(cluster, "features");
    }

    @Test
    void aChangeThatMovesNoRevisionTellsNobody() {
        storedLedger(FeatureState.AVAILABLE, false);
        reads(FeatureState.AVAILABLE, true);
        when(store.save(eq(cluster), any(), any(), any())).thenReturn(false);

        service.assess(cluster, Cause.PERIODIC);

        verify(hub, never()).publish(any(UUID.class), any(String.class));
    }

    @Test
    void onlyTheOwnerAssesses() {
        when(ownership.owns(cluster)).thenReturn(false);

        service.assess(cluster, Cause.EVENT);

        verify(facts, never()).live(any());
    }

    @Test
    void aPeriodicTickWaitsAMinute() {
        storedLedger(FeatureState.AVAILABLE, false);
        reads(FeatureState.AVAILABLE, true);
        when(store.save(eq(cluster), any(), any(), any())).thenReturn(false);

        service.tick(cluster);
        service.tick(cluster);

        verify(facts, org.mockito.Mockito.times(1)).live(cluster);
    }

    @Test
    void beforeTheFirstAssessmentTheLedgerIsPendingAndAsksNoBroker() {
        when(store.load(cluster)).thenReturn(Optional.empty());
        when(facts.quiet(cluster)).thenReturn(factsWith(null));

        ClusterFeatureService.Ledger ledger = service.current(cluster);

        assertThat(ledger.pending()).isTrue();
        assertThat(ledger.entry("kafka.schemas").orElseThrow().state()).isEqualTo(FeatureState.UNKNOWN);
        verify(facts, never()).live(any());
    }

    @Test
    void requirePassesAFeatureTheBrokerRefusedSoTheBrokerHasTheLastWord() {
        when(store.load(cluster)).thenReturn(Optional.of(new Stored(1, Instant.now(), false, List.of(refused()))));

        service.require(cluster, "kafka.schemas");

        assertThat(service.current(cluster).entry("kafka.schemas").orElseThrow().state())
                .isEqualTo(FeatureState.REFUSED);
    }

    private static Entry refused() {
        CapabilityFact fact = new CapabilityFact(
                FeatureState.UNAVAILABLE,
                "r",
                new Remedy(RemedyKind.CREDENTIALS, "Grant it.", null, null, null, "account"));
        return FeatureLedger.evaluate(
                        List.of(SCHEMAS),
                        new Facts(
                                "kafka",
                                "Kafka",
                                true,
                                Set.of(),
                                Set.of(),
                                Set.of(),
                                Map.of("kafka.schema-registry", fact),
                                List.of()))
                .getFirst();
    }

    private static Stored ledgerOf(String assessedAt) {
        return new Stored(1, Instant.parse(assessedAt), false, List.of(refused()));
    }

    @Test
    void aCheckForgetsTheRefusalsHasEveryReplicaReadAgainAndSaysTheyAnswered() {
        when(store.load(cluster))
                .thenReturn(
                        Optional.of(ledgerOf("2026-12-12T09:00:00Z")),
                        Optional.of(ledgerOf("2026-12-12T09:00:00Z")),
                        Optional.of(ledgerOf("2026-12-12T09:00:05Z")));
        when(store.claimCheck(eq(cluster), any(), any())).thenReturn(true);

        assertThat(service.check(cluster)).isTrue();

        InOrder order = inOrder(bus, facts);
        order.verify(bus).publish(new ReplicaSignal(ClusterFeatureService.REREAD, cluster.toString()));
        order.verify(facts).forgetRefusals(cluster);
        order.verify(bus).publish(new ReplicaSignal(CapabilityAssessments.SIGNAL, cluster.toString()));
    }

    @Test
    void aCheckTheBrokersDidNotAnswerSaysSo() {
        Stored fresh = ledgerOf("2026-12-12T09:59:58Z");
        when(store.load(cluster))
                .thenReturn(
                        Optional.of(fresh),
                        Optional.of(new Stored(fresh.revision(), fresh.assessedAt(), true, fresh.entries())));
        when(store.claimCheck(eq(cluster), any(), any())).thenReturn(true);

        assertThat(service.check(cluster)).isFalse();
    }

    @Test
    void aSecondCheckSoonAfterAsksNoBrokerAndSaysWhatCameOfTheFirst() {
        when(store.claimCheck(eq(cluster), any(), any())).thenReturn(false);

        when(store.load(cluster)).thenReturn(Optional.of(ledgerOf("2026-12-12T09:59:55Z")));
        assertThat(service.check(cluster)).isTrue();
        when(store.load(cluster)).thenReturn(Optional.of(ledgerOf("2026-12-12T09:59:00Z")));
        assertThat(service.check(cluster)).isFalse();

        verify(bus, never()).publish(any());
        verify(facts, times(2)).forgetRefusals(cluster);
    }

    @Test
    void requireRefusesAnUnavailableFeatureWithItsReason() {
        storedLedger(FeatureState.UNAVAILABLE, false);
        assertThatThrownBy(() -> service.require(cluster, "kafka.schemas"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Schemas is not available on this cluster")
                .hasMessageContaining("r");
    }

    @Test
    void requirePassesAnUnknownFeatureAndOneNobodyDeclared() {
        storedLedger(FeatureState.UNKNOWN, false);
        service.require(cluster, "kafka.schemas");
        service.require(cluster, "nobody.declared");
    }

    @Test
    void requireAnswersNotFoundForAFeatureThatCannotExistOnTheSystem() {
        ClusterFeatureDef routing =
                ClusterFeatureDef.read("routing", "Routes", "configure", new Requirement.OnSystem("artemis"));
        Entry entry = FeatureLedger.evaluate(List.of(routing), factsWith(null)).getFirst();
        when(store.load(cluster)).thenReturn(Optional.of(new Stored(1, Instant.now(), false, List.of(entry))));
        assertThatThrownBy(() -> service.require(cluster, "routing")).isInstanceOf(NotFoundException.class);
    }

    private final ListVisibility visibility = mock(ListVisibility.class);

    private void hasListVisibility(List<Hidden> hidden) {
        when(extensions.forCluster(cluster, ListVisibility.class)).thenReturn(Optional.of(visibility));
        when(visibility.find(cluster)).thenReturn(new Found(hidden));
        when(store.account(cluster)).thenReturn("digest");
        storedLedger(FeatureState.AVAILABLE, false);
        reads(FeatureState.AVAILABLE, true);
    }

    @SuppressWarnings("unchecked")
    private List<Optional<Look>> looks() {
        ArgumentCaptor<Optional<Look>> captor = ArgumentCaptor.forClass(Optional.class);
        verify(store, org.mockito.Mockito.atLeast(1)).save(eq(cluster), any(), captor.capture(), any());
        return captor.getAllValues();
    }

    @Test
    void whatTheListsLeaveOutIsAskedOnceInAWhileAndAtOnceAfterAChange() {
        Hidden topics = new Hidden(List.of("DESTINATION"), ListGap.missing("Some topics"));
        hasListVisibility(List.of(topics));

        service.assess(cluster, Cause.PERIODIC);
        service.assess(cluster, Cause.PERIODIC);
        service.assess(cluster, Cause.EVENT);

        Optional<Look> found = Optional.of(new Look("digest", List.of(topics)));
        assertThat(looks()).containsExactly(found, Optional.empty(), found);
    }

    @Test
    void whatASilentNodeHidesStandsUntilItAnswersAndTheClusterIsAskedAgain() {
        UUID one = UUID.randomUUID();
        UUID two = UUID.randomUUID();
        Hidden before = new Hidden(List.of("ROUTE"), ListGap.missing("5 routes on broker-1"), one);
        Hidden now = new Hidden(List.of("ROUTE"), ListGap.missing("1 route on broker-1"), one);
        Hidden silent = new Hidden(List.of("ROUTE"), ListGap.missing("5 routes on broker-2"), two);
        hasListVisibility(List.of());
        when(store.gaps(cluster)).thenReturn(List.of(before, silent));
        when(visibility.find(cluster)).thenReturn(new Found(List.of(now), Set.of(two)), new Found(List.of(now)));

        service.assess(cluster, Cause.PERIODIC);
        service.assess(cluster, Cause.PERIODIC);
        service.assess(cluster, Cause.PERIODIC);

        assertThat(looks())
                .containsExactly(
                        Optional.of(new Look("digest", List.of(now, silent))),
                        Optional.of(new Look("digest", List.of(now))),
                        Optional.empty());
    }

    @Test
    void aClusterThatDoesNotSayWhatItLeavesOutKeepsTheLastAnswerAndIsAskedAgain() {
        hasListVisibility(List.of());
        service.assess(cluster, Cause.PERIODIC);
        when(visibility.find(cluster)).thenThrow(new IllegalStateException("no answer"));

        service.assess(cluster, Cause.EVENT);
        service.assess(cluster, Cause.PERIODIC);

        assertThat(looks())
                .containsExactly(Optional.of(new Look("digest", List.of())), Optional.empty(), Optional.empty());
        verify(visibility, times(3)).find(cluster);
    }
}
