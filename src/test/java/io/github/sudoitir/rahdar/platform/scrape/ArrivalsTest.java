package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.Arrivals.Arrived;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Move;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What arrived in a queue over a day, through everything that makes a counter lie. */
class ArrivalsTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID LEFT = UUID.randomUUID();
    private static final UUID RIGHT = UUID.randomUUID();
    private static final String ENQUEUED = MetricKeys.ENQUEUED.name();
    private static final String BACKLOG = MetricKeys.BACKLOG.name();

    private final MetricSamples samples = mock(MetricSamples.class);
    private final ScrapeCadence cadence = mock(ScrapeCadence.class);
    private final ClusterDirectory clusters = mock(ClusterDirectory.class);
    private final Arrivals arrivals = new Arrivals(samples, cadence, clusters, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void fiveMinuteSweeps() {
        when(cadence.sweep()).thenReturn(Duration.ofMinutes(5));
        when(cadence.rateLookback()).thenReturn(Duration.ofMinutes(15));
        nodes("a", "b");
    }

    private void nodes(String left, String right) {
        List<ClusterNode> nodes = List.of(node(LEFT, left), node(RIGHT, right));
        doReturn(nodes).when(clusters).nodes(CLUSTER);
    }

    private static ClusterNode node(UUID id, String nativeId) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(id);
        when(node.getNativeNodeId()).thenReturn(nativeId);
        return node;
    }

    /** One sweep of one node: the counter and what waited, as the scrape stores them together. */
    private static Stream<Move> sweep(UUID node, Duration ago, double added, double waiting) {
        return Stream.of(move(node, ENQUEUED, ago, added), move(node, BACKLOG, ago, waiting));
    }

    private static Move move(UUID node, String metric, Duration ago, double value) {
        return new Move("DLQ", node, metric, NOW.minus(ago), value);
    }

    private static Duration h(double hours) {
        return Duration.ofMinutes(Math.round(hours * 60));
    }

    @SafeVarargs
    private Arrived read(Set<UUID> nodes, Stream<Move>... sweeps) {
        List<Move> moves = Stream.of(sweeps)
                .flatMap(s -> s)
                .sorted(Comparator.comparing(Move::at))
                .toList();
        when(samples.moves(eq(CLUSTER), anyCollection(), anyCollection(), any(), eq(NOW)))
                .thenReturn(moves);
        return arrivals.lastDay(CLUSTER, Map.of("DLQ", nodes)).get("DLQ");
    }

    private void sampledSince(Map<UUID, Duration> first) {
        Map<UUID, Instant> at =
                first.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> NOW.minus(e.getValue())));
        when(samples.firstSampled(eq(CLUSTER), eq(BACKLOG), any(), eq(NOW))).thenReturn(at);
    }

    private void nodeWasSampledBefore() {
        sampledSince(Map.of(LEFT, h(24.2)));
    }

    @Test
    void aNewQueueWhoseFirstSampleIsNotEmptyArrivedWithAllItHeld() {
        nodeWasSampledBefore();

        Arrived arrived = read(Set.of(LEFT), sweep(LEFT, h(3), 5_000, 5_000), sweep(LEFT, h(0), 5_000, 5_000));

        assertThat(arrived).isEqualTo(new Arrived(5_000, NOW.minus(h(3)), Arrivals.WINDOW, true));
    }

    @Test
    void aNewQueueIsAnsweredFromItsVeryFirstSample() {
        nodeWasSampledBefore();

        assertThat(read(Set.of(LEFT), sweep(LEFT, h(0), 12, 12)).count()).isEqualTo(12);
    }

    @Test
    void theFirstSampleOfANewClusterIsNotAnArrival() {
        // The first sweep reaches its queues one after the other.
        sampledSince(Map.of(LEFT, h(3.05)));

        Arrived arrived = read(Set.of(LEFT), sweep(LEFT, h(3), 5_000, 5_000), sweep(LEFT, h(0), 5_000, 5_000));

        assertThat(arrived.count()).isZero();
        assertThat(arrived.over()).isEqualTo(h(3));
    }

    /** RIGHT took over two minutes ago and has no older samples, but its pair was sampled all day. */
    @Test
    void aQueueCreatedRightAfterAFailoverArrivedWithAllItHeld() {
        nodes("pair", "pair");
        sampledSince(Map.of(LEFT, h(24.2), RIGHT, h(0.05)));

        Arrived arrived = read(Set.of(RIGHT), sweep(RIGHT, h(0.05), 5_000, 5_000), sweep(RIGHT, h(0), 5_000, 5_000));

        assertThat(arrived.count()).isEqualTo(5_000);
    }

    /** Nothing was sampled for an hour, and the sweep that ends the silence finds the new queue. */
    @Test
    void aQueueCreatedDuringAnOutageArrivedWithAllItHeld() {
        nodeWasSampledBefore();

        Arrived arrived = read(Set.of(LEFT), sweep(LEFT, h(1), 5_000, 5_000), sweep(LEFT, h(0), 5_000, 5_000));

        assertThat(arrived.count()).isEqualTo(5_000);
        verify(samples).firstSampled(CLUSTER, BACKLOG, NOW.minus(h(24.25)), NOW);
    }

    @Test
    void whatANewBrokerBringsIsNotAnArrivalBecauseAnotherWasSampledBefore() {
        sampledSince(Map.of(LEFT, h(24.2), RIGHT, h(1)));

        Arrived arrived = read(Set.of(RIGHT), sweep(RIGHT, h(1), 5_000, 5_000), sweep(RIGHT, h(0), 5_000, 5_000));

        assertThat(arrived.count()).isZero();
    }

    @Test
    void theNodesAreAskedOnceHoweverManyQueuesAreNew() {
        sampledSince(Map.of(LEFT, h(3)));
        List<Move> moves = Stream.of("a", "b", "c")
                .flatMap(q -> Stream.of(h(3), h(0)).map(ago -> new Move(q, LEFT, BACKLOG, NOW.minus(ago), 9)))
                .sorted(Comparator.comparing(Move::at))
                .toList();
        when(samples.moves(eq(CLUSTER), anyCollection(), anyCollection(), any(), eq(NOW)))
                .thenReturn(moves);

        assertThat(arrivals.lastDay(CLUSTER, Map.of("a", Set.of(LEFT), "b", Set.of(LEFT), "c", Set.of(LEFT))))
                .hasSize(3);
        verify(samples, times(1)).firstSampled(any(), anyString(), any(), any());
    }

    @Test
    void oneSampleOfANewClusterSaysNothing() {
        assertThat(read(Set.of(LEFT), sweep(LEFT, h(0), 5_000, 5_000))).isNull();
    }

    @Test
    void aBurstSixHoursAgoStillCountsAndSaysWhen() {
        Arrived arrived = read(
                Set.of(LEFT),
                sweep(LEFT, h(24.1), 100, 100),
                sweep(LEFT, h(6), 10_100, 10_100),
                sweep(LEFT, h(0), 10_100, 10_100));

        assertThat(arrived).isEqualTo(new Arrived(10_000, NOW.minus(h(6)), Arrivals.WINDOW, true));
    }

    @Test
    void whatCameBeforeTheDayIsNotCounted() {
        Arrived arrived =
                read(Set.of(LEFT), sweep(LEFT, h(24.2), 0, 0), sweep(LEFT, h(24.1), 90, 90), sweep(LEFT, h(0), 90, 90));

        assertThat(arrived.count()).isZero();
        assertThat(arrived.last()).isNull();
    }

    /** The backup loads the journal and counts what it loaded: neither the backlog nor the counter arrived. */
    @Test
    void aFailoverAndTheWayBackCountOnlyWhatArrived() {
        nodes("pair", "pair");

        Arrived arrived = read(
                Set.of(LEFT, RIGHT),
                sweep(LEFT, h(24.1), 9_000, 4_200),
                sweep(LEFT, h(10), 9_000, 4_200),
                sweep(RIGHT, h(9.9), 4_203, 4_203),
                sweep(RIGHT, h(5), 4_210, 4_210),
                sweep(LEFT, h(4.9), 4_212, 4_212),
                sweep(LEFT, h(0), 4_212, 4_212));

        assertThat(arrived.count()).isEqualTo(3 + 7 + 2);
    }

    /** Both of a pair answering is a split brain, and the difference of the two is not an arrival each time. */
    @Test
    void aPairThatAnswersTwiceIsNotCountedBackAndForth() {
        nodes("pair", "pair");

        Arrived arrived = read(
                Set.of(LEFT, RIGHT),
                sweep(LEFT, h(24.1), 4_210, 4_210),
                sweep(RIGHT, h(3), 10, 10),
                sweep(LEFT, h(2), 4_210, 4_210),
                sweep(RIGHT, h(1), 10, 10),
                sweep(LEFT, h(0), 4_210, 4_210));

        assertThat(arrived.count()).isZero();
    }

    @Test
    void aCounterThatStartsAgainIsReadFromTheBacklog() {
        Arrived arrived = read(
                Set.of(LEFT),
                sweep(LEFT, h(24.1), 9_000, 4_210),
                sweep(LEFT, h(8), 4, 4_214),
                sweep(LEFT, h(7), 9, 4_219),
                sweep(LEFT, h(0), 9, 4_219));

        assertThat(arrived.count()).isEqualTo(9);
        assertThat(arrived.last()).isEqualTo(NOW.minus(h(7)));
    }

    @Test
    void withoutACounterTheIncreasesOfTheBacklogAreWhatArrived() {
        Arrived arrived = read(
                Set.of(LEFT),
                Stream.of(
                        move(LEFT, BACKLOG, h(24.1), 50),
                        move(LEFT, BACKLOG, h(9), 80),
                        move(LEFT, BACKLOG, h(8), 0),
                        move(LEFT, BACKLOG, h(2), 5)));

        // The last sample is two hours old, but what arrived did.
        assertThat(arrived.count()).isEqualTo(35);
    }

    @Test
    void nodesThatStandAloneAreAddedUp() {
        Arrived arrived = read(
                Set.of(LEFT, RIGHT),
                sweep(LEFT, h(24.1), 10, 10),
                sweep(RIGHT, h(24.1), 90_000, 1),
                sweep(LEFT, h(0), 12, 12),
                sweep(RIGHT, h(0), 90_005, 6));

        assertThat(arrived.count()).isEqualTo(7);
        assertThat(arrived.whole()).isTrue();
    }

    @Test
    void noneIsNotSaidWhileANodeHasNotBeenMeasured() {
        assertThat(read(Set.of(LEFT, RIGHT), sweep(LEFT, h(24.1), 10, 10), sweep(LEFT, h(0), 10, 10)))
                .isNull();
    }

    @Test
    void someIsSaidWhileANodeHasNotBeenMeasuredAndIsAFloor() {
        Arrived some = read(Set.of(LEFT, RIGHT), sweep(LEFT, h(24.1), 10, 10), sweep(LEFT, h(0), 12, 12));
        assertThat(some.count()).isEqualTo(2);
        assertThat(some.whole()).isFalse();
    }

    @Test
    void aQueueThatIsNoLongerSampledIsNotSaidToBeAtRest() {
        assertThat(read(Set.of(LEFT), sweep(LEFT, h(24.1), 10, 10), sweep(LEFT, h(5), 10, 10)))
                .isNull();
    }

    @Test
    void anAnswerIsHeldForAsLongAsASampleStands() {
        Arrived first = read(Set.of(LEFT), sweep(LEFT, h(24.1), 10, 10), sweep(LEFT, h(0), 12, 12));

        assertThat(arrivals.lastDay(CLUSTER, Map.of("DLQ", Set.of(LEFT)))).containsEntry("DLQ", first);
        verify(samples, times(1)).moves(any(), anyCollection(), anyCollection(), any(), any());
    }

    @Test
    void whatCannotBeToldIsNotAskedAgainEitherWhileASampleStands() {
        assertThat(read(Set.of(LEFT, RIGHT), sweep(LEFT, h(24.1), 10, 10), sweep(LEFT, h(0), 10, 10)))
                .isNull();

        assertThat(arrivals.lastDay(CLUSTER, Map.of("DLQ", Set.of(LEFT, RIGHT))))
                .isEmpty();
        verify(samples, times(1)).moves(any(), anyCollection(), anyCollection(), any(), any());
    }
}
