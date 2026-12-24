package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.broker.LogBounds.Ends;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.LogEnds.LogEnd;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@link LogEnds} against a real Postgres: when a topic last got a message, and since when that is known. */
class LogEndsTest extends PostgresIntegrationTest {

    @Autowired
    LogEnds ends;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    JdbcTemplate jdbc;

    private UUID clusterId;

    @BeforeEach
    void cluster() {
        clusterId = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "k-" + UUID.randomUUID(), null, null))
                .getId();
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    private LogEnd topic(String name) {
        return ends.ofCluster(clusterId).stream()
                .filter(e -> e.topic().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** Makes every read so far one of ten days ago. */
    private void tenDaysPass() {
        jdbc.update("""
                UPDATE log_end SET watched_since = watched_since - interval '10 days', read_at = read_at - interval '10 days',
                                   listed_at = listed_at - interval '10 days',
                                   moved_at = moved_at - interval '10 days' WHERE cluster_id = ?""", clusterId);
    }

    private static Ends of(String id, Long... byPartition) {
        return new Ends(id, List.of(byPartition), null, false);
    }

    private Instant read(Map<String, Ends> found) {
        Instant asOf = ends.now();
        ends.record(clusterId, found, asOf);
        return asOf;
    }

    @Test
    void theFirstReadSaysOnlySinceWhenATopicIsWatched() {
        Instant first = read(Map.of("orders", of("a", 500L, 3L)));

        assertThat(topic("orders").written()).isEqualTo(503);
        assertThat(topic("orders").movedAt()).isNull();
        assertThat(topic("orders").readAt()).isEqualTo(first);
        assertThat(topic("orders").watchedSince())
                .as("dated by the end of the read")
                .isAfter(first);
    }

    @Test
    void aTopicThatGotMessagesMovedAndOneThatDidNotKeepsWhatWasKnown() {
        read(Map.of("busy", of("a", 1L, 1L), "still", of("b", 7L)));
        tenDaysPass();
        LogEnd before = topic("still");

        Instant second = read(Map.of("busy", of("a", 1L, 2L), "still", of("b", 7L)));

        assertThat(topic("busy").movedAt()).isAfter(second);
        assertThat(topic("busy").watchedSince()).isBefore(second.minus(Duration.ofDays(9)));
        assertThat(topic("still")).isEqualTo(new LogEnd("still", 7, before.watchedSince(), null, second, null));

        tenDaysPass();
        Instant moved = topic("busy").movedAt();
        read(Map.of("busy", of("a", 1L, 2L)));
        assertThat(topic("busy").movedAt()).isEqualTo(moved);
    }

    @Test
    void aTopicThatAnApplicationReadsIsUsedThoughNothingCame() {
        Instant first = read(Map.of("quiet", new Ends("a", List.of(1L), false, true)));
        assertThat(topic("quiet").movedAt()).isAfter(first);
        tenDaysPass();
        Instant stopped = topic("quiet").movedAt();

        read(Map.of("quiet", new Ends("a", List.of(1L), false, false)));

        assertThat(topic("quiet").movedAt()).isEqualTo(stopped);
    }

    @Test
    void aTopicCreatedAgainWithTheSameEndIsWatchedFromThen() {
        read(Map.of("empty", of("a", 0L)));
        tenDaysPass();

        Instant again = read(Map.of("empty", of("b", 0L)));

        assertThat(topic("empty").watchedSince()).isAfter(again);
        assertThat(topic("empty").movedAt()).isNull();
    }

    @Test
    void aTopicCreatedAgainWithASilentPartitionIsWatchedFromThenAndNotReadYet() {
        read(Map.of("orders", of("a", 5L, 5L)));
        tenDaysPass();

        Instant again = read(Map.of("orders", of("b", 0L, -1L)));

        assertThat(topic("orders").watchedSince()).isAfter(again);
        assertThat(topic("orders").readAt()).isBefore(again);
        assertThat(topic("orders").written()).isZero();
    }

    @Test
    void withoutTopicIdsAnEndThatWentBackOrFewerPartitionsAreAnotherTopic() {
        read(Map.of("back", of(null, 5L, 5L), "fewer", of(null, 5L, 0L)));
        tenDaysPass();

        Instant again = read(Map.of("back", of(null, 6L, 4L), "fewer", of(null, 5L)));

        assertThat(topic("back").watchedSince()).isAfter(again);
        assertThat(topic("back").movedAt()).isNull();
        assertThat(topic("fewer").watchedSince()).isAfter(again);
    }

    @Test
    void messagesOnAnAddedPartitionCountAndAnEmptyOneDoesNot() {
        read(Map.of("grown", of("a", 5L), "used", of("b", 5L)));
        tenDaysPass();

        Instant second = read(Map.of("grown", of("a", 5L, 0L), "used", of("b", 5L, 1L)));

        assertThat(topic("grown").movedAt()).isNull();
        assertThat(topic("used").movedAt()).isAfter(second);
    }

    @Test
    void aTopicWithASilentPartitionIsNotReadButItsOtherPartitionsStillSayThatItMoved() {
        read(Map.of("orders", of("a", 5L, 5L)));
        tenDaysPass();
        LogEnd before = topic("orders");

        read(Map.of("orders", of("a", 5L, -1L), "new", of("b", -1L)));
        assertThat(ends.ofCluster(clusterId)).containsExactly(before);

        Instant third = read(Map.of("orders", of("a", 6L, -1L)));
        assertThat(topic("orders").movedAt()).isAfter(third);
        assertThat(topic("orders").readAt()).isEqualTo(before.readAt());
        assertThat(topic("orders").written()).isEqualTo(11);
    }

    @Test
    void anOlderReadThatComesLastChangesNothing() {
        Instant early = ends.now();
        read(Map.of("orders", of("a", 9L)));
        LogEnd known = topic("orders");

        ends.record(clusterId, Map.of("orders", of("a", 4L)), early);

        assertThat(topic("orders")).isEqualTo(known);
    }

    @Test
    void aTopicWhoseReadIsOldIsNotForgottenByOneShortListing() {
        read(Map.of("orders", of("a", 5L, 5L)));
        tenDaysPass();
        read(Map.of("orders", of("a", 5L, -1L)));

        read(Map.of());

        assertThat(ends.ofCluster(clusterId)).hasSize(1);
    }

    @Test
    void aTopicThatIsNoLongerListedIsForgottenAfterAWeekAndAnotherClustersIsNot() {
        UUID other = clusters.save(new ClusterEntity(KafkaModule.SYSTEM, "k-" + UUID.randomUUID(), null, null))
                .getId();
        try {
            ends.record(other, Map.of("orders", of("a", 1L)), ends.now().minus(Duration.ofDays(30)));
            read(Map.of("orders", of("a", 1L), "payments", of("b", 1L)));

            read(Map.of("payments", of("b", 1L)));
            assertThat(ends.ofCluster(clusterId)).hasSize(2);

            tenDaysPass();
            read(Map.of("payments", of("b", 1L)));
            assertThat(ends.ofCluster(clusterId)).extracting(LogEnd::topic).containsExactly("payments");
            assertThat(ends.ofCluster(other)).hasSize(1);
            assertThat(ends.due(other)).isTrue();
        } finally {
            clusters.deleteById(other);
        }
    }

    @Test
    void aReadHoldsForAnHour() {
        assertThat(ends.due(clusterId)).isTrue();

        read(Map.of("orders", of("a", 1L)));
        assertThat(ends.due(clusterId)).isFalse();

        tenDaysPass();
        assertThat(ends.due(clusterId)).isTrue();
    }

    @Test
    void whetherATopicHoldsStateIsKeptWhenItsSettingsCannotBeReadOnce() {
        read(Map.of("state", new Ends("a", List.of(1L), true, false)));
        assertThat(topic("state").compacted()).isTrue();
        read(Map.of("state", new Ends("a", List.of(1L), null, false)));
        assertThat(topic("state").compacted()).isTrue();
        read(Map.of("state", new Ends("a", List.of(1L), false, false)));
        assertThat(topic("state").compacted()).isFalse();
        read(Map.of("state", new Ends("b", List.of(1L), null, false)));
        assertThat(topic("state").compacted()).as("another topic of the name").isNull();
    }
}
