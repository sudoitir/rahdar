package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.Arrivals.Arrived;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.Judgement;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.OnNode;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.Purpose;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.Queue;
import io.github.sudoitir.rahdar.platform.scrape.UnattendedQueues.Standing;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The one judge of a backlog nobody consumes on a dead-letter or expiry queue. */
class UnattendedQueuesTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();

    private final DeadLetterCache cache = mock(DeadLetterCache.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final DeadLetterDestinations system = mock(DeadLetterDestinations.class);
    private final Arrivals arrivals = mock(Arrivals.class);
    private final MetricSamples samples = mock(MetricSamples.class);
    private final ClusterDirectory clusters = mock(ClusterDirectory.class);
    private final UnattendedQueues judge = new UnattendedQueues(
            cache,
            extensions,
            arrivals,
            samples,
            clusters,
            new UnattendedProperties(100_000),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void anArtemisClusterWithItsDefaultAddresses() {
        when(extensions.forCluster(CLUSTER, DeadLetterDestinations.class)).thenReturn(Optional.of(system));
        when(system.resourceClass()).thenReturn(ResourceClass.DESTINATION);
        settings(NOW, Map.of("DLQ", "dead-letter", "ExpiryQueue", "expiry"));
    }

    private void settings(Instant readAt, Map<String, String> destinations) {
        when(cache.of(CLUSTER)).thenReturn(new DeadLetterCache.Entry(destinations, readAt, null, true));
    }

    private void arrived(String subject, long count, Duration ago, Duration over) {
        when(arrivals.lastDay(eq(CLUSTER), anyMap()))
                .thenReturn(Map.of(subject, new Arrived(count, ago == null ? null : NOW.minus(ago), over, true)));
    }

    private static Queue queue(String name, String destination, long waiting) {
        return new Queue(name, name, name, destination, 0, false, List.of(on(NODE, Duration.ZERO, waiting)));
    }

    private static OnNode on(UUID node, Duration ago, long waiting) {
        return new OnNode(node, NOW.minus(ago), waiting);
    }

    private static ClusterNode node(UUID id, String nativeId) {
        ClusterNode node = mock(ClusterNode.class);
        when(node.getId()).thenReturn(id);
        when(node.getNativeNodeId()).thenReturn(nativeId);
        return node;
    }

    private Judgement judged(Queue queue) {
        return judge.judge(CLUSTER, List.of(queue)).get(queue.id());
    }

    @Test
    void deadLettersThatArriveAreTrouble() {
        arrived("DLQ", 12, Duration.ofHours(5), Arrivals.WINDOW);

        assertThat(judged(queue("DLQ", "DLQ", 4_210)))
                .isEqualTo(new Judgement(
                        Purpose.DEAD_LETTERS,
                        Standing.ARRIVING,
                        12L,
                        false,
                        "12 dead letters arrived in the last 24 h, the newest 5 h ago."));
    }

    @Test
    void deadLettersAtRestNeedNobodyAndTheCauseSaysHowLongWasMeasured() {
        arrived("DLQ", 0, null, Duration.ofHours(3));

        Judgement judgement = judged(queue("DLQ", "DLQ", 4_210));

        assertThat(judgement.standing()).isEqualTo(Standing.EXPECTED);
        assertThat(judgement.cause())
                .isEqualTo("Holds dead letters, so no consumers are expected. None arrived in the last 3 h.");
    }

    @Test
    void arrivalsNobodyMeasuredAreNotCalledNone() {
        assertThat(judged(queue("DLQ", "DLQ", 4_210)).standing()).isEqualTo(Standing.NOT_MEASURED);
    }

    @Test
    void aboveTheCeilingItIsABacklogLikeAnyOtherAndTheCauseNamesBothFigures() {
        for (String name : List.of("DLQ", "ExpiryQueue")) {
            Judgement judgement = judged(queue(name, name, 100_001));

            assertThat(judgement.standing()).isEqualTo(Standing.TOO_MANY);
            assertThat(judgement.cause()).contains("100,001").contains("100,000");
            verify(arrivals, never()).lastDay(any(), anyMap());
        }
    }

    /** LEFT died and its last reading stays; RIGHT serves the same journal. */
    @Test
    void aPairIsCountedOnceByWhatTheNewerOfTheTwoSays() {
        UUID right = UUID.randomUUID();
        List<ClusterNode> pair = List.of(node(NODE, "pair"), node(right, "pair"));
        doReturn(pair).when(clusters).nodes(CLUSTER);
        arrived("DLQ", 0, null, Arrivals.WINDOW);

        assertThat(judged(onTwo(right, 60_000, 60_000)).standing()).isEqualTo(Standing.EXPECTED);
        assertThat(judged(onTwo(right, 60_000, 100_001)).cause()).startsWith("100,001 dead letters wait");
        // Cleared after the failover: what the lost node remembers is not a backlog without consumers.
        assertThat(judged(onTwo(right, 100_001, 0)).standing()).isEqualTo(Standing.EXPECTED);
    }

    @Test
    void nodesThatStandAloneAreAddedUpForTheCeiling() {
        UUID right = UUID.randomUUID();
        List<ClusterNode> alone = List.of(node(NODE, "a"), node(right, "b"));
        doReturn(alone).when(clusters).nodes(CLUSTER);

        assertThat(judged(onTwo(right, 60_000, 60_000)).cause()).startsWith("120,000 dead letters wait");
    }

    private static Queue onTwo(UUID right, long left, long onRight) {
        return new Queue(
                "DLQ",
                "DLQ",
                "DLQ",
                "DLQ",
                0,
                false,
                List.of(on(NODE, Duration.ofMinutes(9), left), on(right, Duration.ZERO, onRight)));
    }

    @Test
    void aFloorIsSaidToBeOne() {
        when(arrivals.lastDay(eq(CLUSTER), anyMap()))
                .thenReturn(Map.of("DLQ", new Arrived(12, NOW, Arrivals.WINDOW, false)));

        Judgement judgement = judged(queue("DLQ", "DLQ", 4_210));

        assertThat(judgement.atLeast()).isTrue();
        assertThat(judgement.cause()).startsWith("At least 12 dead letters");
    }

    @Test
    void expiredMessagesNeedNobodyHoweverManyArrive() {
        assertThat(judged(queue("ExpiryQueue", "ExpiryQueue", 100_000)))
                .isEqualTo(new Judgement(
                        Purpose.EXPIRED,
                        Standing.EXPECTED,
                        null,
                        false,
                        "Holds expired messages, so no consumers are expected."));
    }

    @Test
    void anExpiryQueueWhoseConsumerDiedIsAWorkQueue() {
        when(samples.everAboveZero(CLUSTER, MetricKeys.CONSUMER_COUNT.name(), List.of("ExpiryQueue")))
                .thenReturn(Set.of("ExpiryQueue"));

        assertThat(judged(queue("ExpiryQueue", "ExpiryQueue", 40))).isNull();
    }

    @Test
    void settingsNeverReadLeaveTodaysAnswer() {
        settings(null, Map.of());

        assertThat(judged(queue("DLQ", "DLQ", 4_210))).isNull();
        assertThat(judge.purposeOf(CLUSTER, "DLQ", "DLQ")).isEmpty();
    }

    /** Kafka declares topics and RabbitMQ nothing: neither has settings on a node that send messages to a queue. */
    @Test
    void aSystemWithoutSuchSettingsIsNeverQuietenedWhateverTheCacheHolds() {
        when(extensions.forCluster(CLUSTER, DeadLetterDestinations.class)).thenReturn(Optional.empty());

        assertThat(judged(queue("DLQ", "DLQ", 4_210))).isNull();
        verify(cache, never()).of(any());
    }

    @Test
    void aQueueIsKnownByItsAddressAndNeverByALikelyName() {
        arrived("orders.failed", 0, null, Arrivals.WINDOW);

        assertThat(judged(queue("orders.failed", "DLQ", 3)).standing()).isEqualTo(Standing.EXPECTED);
        assertThat(judged(queue("DLQ", "orders", 3))).isNull();
        assertThat(judged(queue("DLQ.orders", "DLQ.orders", 3))).isNull();
    }

    @Test
    void aSystemWhoseDeadLetterQueueIsAQueueIsKnownByTheQueuesName() {
        when(system.resourceClass()).thenReturn(ResourceClass.SUBSCRIPTION);
        settings(NOW, Map.of("ActiveMQ.DLQ", "dead-letter"));
        arrived("ActiveMQ.DLQ", 1, Duration.ofMinutes(4), Arrivals.WINDOW);

        assertThat(judged(queue("ActiveMQ.DLQ", null, 1)).cause())
                .isEqualTo("1 dead letter arrived in the last 24 h, the newest 4 min ago.");
    }

    @Test
    void aQueueWithConsumersWithoutMessagesOrPausedIsNotItsBusiness() {
        assertThat(judge.judge(
                        CLUSTER,
                        List.of(
                                new Queue("a", "DLQ", "DLQ", "DLQ", 1, false, List.of(on(NODE, Duration.ZERO, 9))),
                                queue("DLQ", "DLQ", 0),
                                new Queue("c", "DLQ", "DLQ", "DLQ", 0, true, List.of(on(NODE, Duration.ZERO, 9))))))
                .isEmpty();
        verify(cache, never()).of(any());
    }

    @Test
    void onlyTheAffectedQueuesAreMeasured() {
        judge.judge(
                CLUSTER,
                List.of(queue("DLQ", "DLQ", 9), queue("orders", "orders", 9), queue("ExpiryQueue", "ExpiryQueue", 9)));

        verify(arrivals).lastDay(CLUSTER, Map.of("DLQ", Set.of(NODE)));
    }
}
