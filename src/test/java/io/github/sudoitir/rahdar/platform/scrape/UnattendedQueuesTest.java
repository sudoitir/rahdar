package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.Arrivals.Arrived;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks.Mark;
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
    private final QuietMarks marks = mock(QuietMarks.class);
    private final UnattendedQueues judge = new UnattendedQueues(
            marks,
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
        when(cache.of(CLUSTER))
                .thenReturn(new DeadLetterCache.Entry(destinations, readAt, null, DeadLetterCache.Kept.DESTINATIONS));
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

    private void marked(String subject, long quietUpTo) {
        when(marks.of(CLUSTER)).thenReturn(Map.of(subject, new Mark(quietUpTo, null, "alice", NOW)));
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
    void aMarkNeedsNobodyUpToItsLimitOnAnyQueueAndAboveItTheCauseNamesTheLimit() {
        marked("orders.audit", 50_000);

        assertThat(judged(queue("orders.audit", "orders", 50_000)))
                .isEqualTo(new Judgement(
                        null,
                        Standing.EXPECTED,
                        null,
                        false,
                        "Marked as needing no consumers while up to 50,000 messages wait."));
        assertThat(judged(queue("orders.audit", "orders", 50_001)))
                .isEqualTo(new Judgement(
                        null,
                        Standing.TOO_MANY,
                        null,
                        false,
                        "50,001 messages wait, more than the 50,000 that may without consumers. Clear them or attach a"
                                + " consumer."));
    }

    @Test
    void underTheMarkDeadLettersMayArriveAndAreNotEvenCounted() {
        marked("DLQ", 5_000);
        arrived("DLQ", 12, Duration.ofMinutes(1), Arrivals.WINDOW);

        Judgement judgement = judged(queue("DLQ", "DLQ", 4_210));

        assertThat(judgement.standing()).isEqualTo(Standing.EXPECTED);
        assertThat(judgement.purpose()).isEqualTo(Purpose.DEAD_LETTERS);
        verify(arrivals, never()).lastDay(any(), anyMap());
        assertThat(judged(queue("DLQ", "DLQ", 5_001)).standing()).isEqualTo(Standing.TOO_MANY);
    }

    @Test
    void theMarkAlsoRaisesTheCeilingAndSpeaksForAnExpiryQueueThatWasConsumed() {
        marked("ExpiryQueue", 500_000);
        when(samples.everAboveZero(any(), any(), any())).thenReturn(Set.of("ExpiryQueue"));

        assertThat(judged(queue("ExpiryQueue", "ExpiryQueue", 400_000)).standing())
                .isEqualTo(Standing.EXPECTED);
    }

    @Test
    void aMarkOfZeroMakesARecognisedQueueOrdinaryWork() {
        arrived("DLQ", 0, null, Arrivals.WINDOW);
        for (String name : List.of("DLQ", "ExpiryQueue")) {
            marked(name, 0);

            assertThat(judged(queue(name, name, 1))).isNull();
        }
    }

    @Test
    void withoutItsMarkAQueueIsWhatTheSettingsSayAgain() {
        arrived("DLQ", 0, null, Arrivals.WINDOW);
        marked("DLQ", 0);
        assertThat(judged(queue("DLQ", "DLQ", 9))).isNull();

        when(marks.of(CLUSTER)).thenReturn(Map.of());

        assertThat(judged(queue("DLQ", "DLQ", 9)).cause()).startsWith("Holds dead letters");
    }

    /** Kafka and RabbitMQ keep no settings that name such a queue: only a mark speaks of one there. */
    @Test
    void onASystemWithoutSuchSettingsOnlyTheMarkedOneOfTwoQueuesWithOneNameIsQuiet() {
        when(extensions.forCluster(CLUSTER, DeadLetterDestinations.class)).thenReturn(Optional.empty());
        marked("%2F/audit", 100);
        Queue here = new Queue(
                "rabbitmq.quorum-queue/%2F/audit",
                "%2F/audit", "audit", null, 0, false, List.of(on(NODE, Duration.ZERO, 7)));
        Queue there = new Queue(
                "rabbitmq.quorum-queue/staging/audit",
                "staging/audit",
                "audit",
                null,
                0,
                false,
                List.of(on(NODE, Duration.ZERO, 7)));

        assertThat(judge.judge(CLUSTER, List.of(here, there))).containsOnlyKeys(here.id());
    }

    @Test
    void aPairIsCountedOnceForAMarkToo() {
        UUID right = UUID.randomUUID();
        List<ClusterNode> pair = List.of(node(NODE, "pair"), node(right, "pair"));
        doReturn(pair).when(clusters).nodes(CLUSTER);
        marked("DLQ", 70_000);

        assertThat(judged(onTwo(right, 60_000, 60_000)).standing()).isEqualTo(Standing.EXPECTED);
    }

    /** Two addresses on two nodes, each with a queue of one name: one id and one mark, so one answer in any order. */
    @Test
    void queuesThatShareAMarkAreJudgedByWhatWaitsInAllOfThem() {
        UUID elsewhere = UUID.randomUUID();
        List<ClusterNode> nodes = List.of(node(NODE, "one"), node(elsewhere, "two"));
        doReturn(nodes).when(clusters).nodes(CLUSTER);
        marked("audit", 50);
        Queue here = queue("audit", "a", 40);
        Queue there = new Queue("audit", "audit", "audit", "b", 0, false, List.of(on(elsewhere, Duration.ZERO, 45)));

        for (List<Queue> order : List.of(List.of(here, there), List.of(there, here))) {
            Judgement judgement = judge.judge(CLUSTER, order).get("audit");
            assertThat(judgement.standing()).isEqualTo(Standing.TOO_MANY);
            assertThat(judgement.cause()).startsWith("85 messages wait, more than the 50");
        }
    }

    @Test
    void theMarksAreReadOnceHoweverManyQueuesAndNotAtAllWhenNoneIsUnattended() {
        judge.judge(CLUSTER, List.of(queue("empty", "empty", 0)));
        verify(marks, never()).of(any());

        judge.judge(CLUSTER, List.of(queue("a", "a", 1), queue("b", "b", 1), queue("c", "c", 1)));
        verify(marks, times(1)).of(CLUSTER);
    }

    @Test
    void onlyTheAffectedQueuesAreMeasured() {
        judge.judge(
                CLUSTER,
                List.of(queue("DLQ", "DLQ", 9), queue("orders", "orders", 9), queue("ExpiryQueue", "ExpiryQueue", 9)));

        verify(arrivals).lastDay(CLUSTER, Map.of("DLQ", Set.of(NODE)));
    }
}
