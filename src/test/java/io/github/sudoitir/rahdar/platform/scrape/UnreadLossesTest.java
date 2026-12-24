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
import io.github.sudoitir.rahdar.platform.scrape.UnreadLosses.Losses;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

    private final Clock clock = mock(Clock.class);
    private Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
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
        losses = new UnreadLosses(jdbc, transactions, snapshots, clock);
        when(clock.instant()).thenAnswer(_ -> now);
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
        return new Expiry(lost, expiring, Duration.ofDays(1));
    }

    private Losses known() {
        return losses.ofCluster(cluster).orElseThrow();
    }

    private void later(Duration by) {
        now = now.plus(by);
        asked.clear();
    }

    @Test
    void oneThatLostEverythingIsFoundThoughItIsNotBehind() {
        says.put("orders", expiry(5, 0));
        read(behind("orders", 0));

        assertThat(known().losses()).singleElement().satisfies(loss -> {
            assertThat(loss.lost()).isEqualTo(5);
            assertThat(loss.lostSince()).isNotNull();
        });
    }

    @Test
    void sinceWhenItLosesIsKeptUntilItReadsOn() {
        says.put("orders", expiry(5, 0));
        read(behind("orders", 0));
        Instant since = known().losses().getFirst().lostSince();
        later(Duration.ofHours(1));
        says.put("orders", expiry(8, 0));
        read(behind("orders", 0));
        assertThat(known().losses().getFirst().lostSince()).isEqualTo(since);

        later(Duration.ofHours(1));
        says.put("orders", expiry(0, 0));
        read(behind("orders", 0));
        assertThat(known().losses()).isEmpty();
        assertThat(known().notKnown()).isEmpty();
    }

    @Test
    void oneThatIsBehindIsAskedHourlyAndTheOthersDaily() {
        says.put("late", expiry(0, 0));
        says.put("fine", expiry(0, 0));
        read(behind("late", 3), behind("fine", 0));
        assertThat(asked).containsExactly("late", "fine");

        later(Duration.ofHours(1));
        read(behind("late", 3), behind("fine", 0));
        assertThat(asked).containsExactly("late");

        later(Duration.ofHours(23));
        read(behind("late", 3), behind("fine", 0));
        assertThat(asked).containsExactlyInAnyOrder("late", "fine");
    }

    @Test
    void everyoneHasATurnHoweverMany() {
        Totals[] all = IntStream.range(0, UnreadLosses.AT_MOST + 3)
                .mapToObj(i -> behind("t" + i, 1_000_000L - i))
                .toArray(Totals[]::new);
        read(all);
        assertThat(asked).hasSize(UnreadLosses.AT_MOST);
        List<String> first = List.copyOf(asked);

        later(Duration.ofHours(1));
        read(all);
        assertThat(asked.subList(0, 3)).doesNotContainAnyElementsOf(first);
    }

    @Test
    void whatIsNotAnsweredIsNotKnownAndDoesNotRenewAnOldAnswer() {
        says.put("orders", expiry(0, 5));
        read(behind("orders", 5), behind("silent", 5), behind("unsaid", 5));
        assertThat(known().notKnown()).hasSize(2);
        Instant answered = known().losses().getFirst().answeredAt();

        says.remove("orders");
        later(Duration.ofHours(5));
        read(behind("orders", 5));
        assertThat(known().losses().getFirst().answeredAt()).isEqualTo(answered);

        later(UnreadLosses.HOLDS);
        assertThat(known().losses()).isEmpty();
        assertThat(known().notKnown()).containsExactly("kafka.group-topic/g/orders");
    }

    @Test
    void aSubscriptionThatWasDeletedIsForgotten() {
        says.put("orders", expiry(1, 0));
        read(behind("orders", 10));
        read();

        assertThat(known()).isEqualTo(new Losses(List.of(), List.of()));
    }

    @Test
    void aSubscriptionThatIsNewIsNotKnownAtOnceAndAskedSoon() {
        assertThat(losses.ofCluster(cluster)).isEmpty();
        read();
        assertThat(known()).isEqualTo(new Losses(List.of(), List.of()));

        says.put("orders", expiry(1, 0));
        later(Duration.ofMinutes(2));
        read(behind("orders", 1));
        assertThat(asked).isEmpty();
        assertThat(known().notKnown()).hasSize(1);

        later(UnreadLosses.WHILE_WAITING);
        read(behind("orders", 1));
        assertThat(known().losses()).hasSize(1);

        later(Duration.ofMinutes(30));
        read(behind("orders", 1));
        assertThat(asked).isEmpty();
    }
}
