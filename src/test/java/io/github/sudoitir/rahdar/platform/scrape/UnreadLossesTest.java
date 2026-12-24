package io.github.sudoitir.rahdar.platform.scrape;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry.Expiry;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots.Totals;
import io.github.sudoitir.rahdar.platform.scrape.UnreadLosses.Loss;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** What a cluster said of its unread messages is kept until it says otherwise. */
class UnreadLossesTest extends PostgresIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ClusterRepository clusters;

    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final List<String> asked = new ArrayList<>();
    private final Map<String, Expiry> says = new HashMap<>();
    private UUID cluster;
    private UnreadLosses losses;

    private final UnreadExpiry source = new UnreadExpiry() {
        @Override
        public String system() {
            return "kafka";
        }

        @Override
        public Optional<Expiry> of(UUID clusterId, ResourceId subscription, Instant now) {
            asked.add(subscription.name());
            if ("silent".equals(subscription.name())) {
                throw new IllegalStateException("no answer");
            }
            return Optional.ofNullable(says.get(subscription.name()));
        }
    };

    @BeforeEach
    void aCluster() {
        cluster = clusters.save(new ClusterEntity("kafka", "losses-" + UUID.randomUUID(), null, null))
                .getId();
        losses = new UnreadLosses(jdbc, transactions, snapshots, Clock.systemUTC());
    }

    @AfterEach
    void tearDown() {
        clusters.deleteById(cluster);
    }

    private Totals behind(String topic, long backlog) {
        return new Totals(cluster, topic, "g/" + topic, null, "kafka.group-topic", "g/" + topic, backlog, 1, 0, 0);
    }

    private void read(Totals... rows) {
        when(snapshots.totals(any())).thenReturn(List.of(rows));
        losses.read(cluster, source);
    }

    private static Expiry expiry(long lost, long expiring) {
        return new Expiry(lost, expiring, Duration.ofDays(1), Duration.ofDays(7));
    }

    private List<Loss> known() {
        return losses.ofCluster(cluster).orElseThrow().losses();
    }

    @Test
    void onlyWhatLosesMessagesIsKeptAndOnlyWhatIsBehindIsAsked() {
        says.put("orders", expiry(0, 5));
        says.put("fine", expiry(0, 0));
        read(behind("orders", 10), behind("fine", 20), behind("state", 3), behind("idle", 0));

        assertThat(asked).containsExactly("fine", "orders", "state");
        assertThat(known()).singleElement().satisfies(loss -> {
            assertThat(loss.destination()).isEqualTo("orders");
            assertThat(loss.expiring()).isEqualTo(5);
            assertThat(loss.lostSince()).isNull();
        });
        assertThat(losses.due(cluster)).isFalse();
    }

    @Test
    void whatLostEverythingIsNoLongerBehindAndStaysKnown() {
        says.put("orders", expiry(0, 5));
        read(behind("orders", 5));
        says.put("orders", expiry(5, 0));
        read(behind("orders", 0));

        Loss first = known().getFirst();
        assertThat(first.lost()).isEqualTo(5);
        assertThat(first.lostSince()).isNotNull();

        read(behind("orders", 0));
        assertThat(known().getFirst().lostSince()).isEqualTo(first.lostSince());

        says.put("orders", expiry(0, 0));
        read(behind("orders", 0));
        assertThat(known()).isEmpty();
    }

    @Test
    void oneThatDoesNotAnswerIsCountedAndTheOthersAreRead() {
        says.put("orders", expiry(1, 0));
        read(behind("silent", 50), behind("orders", 10));

        assertThat(losses.ofCluster(cluster).orElseThrow().notAsked()).isEqualTo(1);
        assertThat(known()).hasSize(1);
    }

    @Test
    void aReadAsksAboutTheFurthestBehindOnly() {
        read(IntStream.range(0, UnreadLosses.AT_MOST + 3)
                .mapToObj(i -> behind("t" + i, i + 1L))
                .toArray(Totals[]::new));

        assertThat(asked).hasSize(UnreadLosses.AT_MOST).doesNotContain("t0", "t1", "t2");
        assertThat(losses.ofCluster(cluster).orElseThrow().notAsked()).isEqualTo(3);
    }

    @Test
    void aSubscriptionThatWasDeletedIsForgotten() {
        says.put("orders", expiry(1, 0));
        read(behind("orders", 10));
        read();

        assertThat(known()).isEmpty();
    }

    @Test
    void aClusterNeverAskedSaysNothing() {
        assertThat(losses.ofCluster(cluster)).isEmpty();
        assertThat(losses.due(cluster)).isTrue();
    }
}
