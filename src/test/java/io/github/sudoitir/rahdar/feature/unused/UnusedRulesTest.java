package io.github.sudoitir.rahdar.feature.unused;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.unused.UnusedRules.Judged;
import io.github.sudoitir.rahdar.feature.unused.UnusedRules.Verdict;
import io.github.sudoitir.rahdar.platform.scrape.LastUse.Use;
import io.github.sudoitir.rahdar.platform.scrape.LogEnds.LogEnd;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What may be called unused: somebody may delete it, so every doubt has to end in "used" or "not known". */
class UnusedRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");

    private static Instant ago(int days) {
        return NOW.minus(Duration.ofDays(days));
    }

    private static Judged queue(Instant arrived, Instant read, boolean counted, int since, int days) {
        return UnusedRules.subscription(new Use("q", arrived, read, counted, ago(since), days), 0, false, NOW);
    }

    private static LogEnd end(int since, Integer moved, int read) {
        return new LogEnd("t", 5, ago(since), moved == null ? null : ago(moved), ago(read), false);
    }

    @Test
    void aQueueIsUnusedFromItsLastUseOrFromTheStartOfTheWatch() {
        assertThat(queue(ago(50), ago(40), true, 60, 60)).isEqualTo(new Judged(Verdict.UNUSED, ago(40), true));
        assertThat(queue(null, null, true, 60, 60)).isEqualTo(new Judged(Verdict.UNUSED, ago(60), false));
    }

    @Test
    void anyUseWithinTheTimeOrAConsumerNowKeepsItInUse() {
        assertThat(queue(ago(34), null, true, 60, 60).verdict()).isEqualTo(Verdict.USED);
        assertThat(queue(null, ago(34), true, 60, 60).verdict()).isEqualTo(Verdict.USED);
        assertThat(queue(ago(1), null, true, 2, 2).verdict()).isEqualTo(Verdict.USED);
        assertThat(UnusedRules.subscription(null, 1, false, NOW).verdict()).isEqualTo(Verdict.USED);
    }

    @Test
    void whatWasNotWatchedIsNotKnown() {
        assertThat(queue(null, null, true, 20, 20).verdict()).as("too short").isEqualTo(Verdict.NOT_KNOWN);
        assertThat(queue(null, null, true, 60, 57).verdict())
                .as("three days missed")
                .isEqualTo(Verdict.NOT_KNOWN);
        assertThat(queue(null, null, true, 60, 58).verdict())
                .as("two days missed")
                .isEqualTo(Verdict.UNUSED);
        assertThat(queue(null, null, false, 60, 60).verdict())
                .as("arrivals not counted")
                .isEqualTo(Verdict.NOT_KNOWN);
        assertThat(UnusedRules.subscription(null, 0, false, NOW).verdict()).isEqualTo(Verdict.NOT_KNOWN);
    }

    @Test
    void aGroupNeedsNoCountOfArrivals() {
        assertThat(UnusedRules.subscription(new Use("g", null, null, false, ago(60), 60), 0, true, NOW)
                        .verdict())
                .isEqualTo(Verdict.UNUSED);
    }

    @Test
    void aTopicIsUnusedWhenNothingCameAndNobodyReads() {
        assertThat(UnusedRules.topic(end(60, null, 0), List.of(), NOW))
                .isEqualTo(new Judged(Verdict.UNUSED, ago(60), false));
        assertThat(UnusedRules.topic(end(90, 50, 0), List.of(), NOW))
                .isEqualTo(new Judged(Verdict.UNUSED, ago(50), true));
        Judged left = new Judged(Verdict.UNUSED, ago(40), true);
        assertThat(UnusedRules.topic(end(90, 50, 0), List.of(left), NOW))
                .as("a reader left after the last message")
                .isEqualTo(new Judged(Verdict.UNUSED, ago(40), true));
    }

    @Test
    void aTopicSomebodyReadsOrWritesIsUsed() {
        assertThat(UnusedRules.topic(end(60, null, 0), List.of(new Judged(Verdict.USED, null, false)), NOW)
                        .verdict())
                .isEqualTo(Verdict.USED);
        assertThat(UnusedRules.topic(end(60, 10, 0), List.of(), NOW).verdict()).isEqualTo(Verdict.USED);
    }

    @Test
    void aTopicWithADoubtIsNotKnown() {
        assertThat(UnusedRules.topic(null, List.of(), NOW).verdict()).isEqualTo(Verdict.NOT_KNOWN);
        assertThat(UnusedRules.topic(end(20, null, 0), List.of(), NOW).verdict())
                .as("watched too short")
                .isEqualTo(Verdict.NOT_KNOWN);
        assertThat(UnusedRules.topic(end(60, null, 2), List.of(), NOW).verdict())
                .as("not looked at lately")
                .isEqualTo(Verdict.NOT_KNOWN);
        assertThat(UnusedRules.topic(end(60, null, 0), List.of(new Judged(Verdict.NOT_KNOWN, null, false)), NOW)
                        .verdict())
                .as("a reader that is not known")
                .isEqualTo(Verdict.NOT_KNOWN);
    }

    @Test
    void aNameSaysThatDeadLettersGoThere() {
        assertThat(List.of(
                        "DLQ",
                        "DLQ.qa.orders",
                        "EXPIRY.orders",
                        "ExpiryQueue",
                        "orders.DLT",
                        "orders_dlq",
                        "orders-dlq2",
                        "orders.dead-letter",
                        "ActiveMQ.DLQ",
                        "%2F/orders.dlq",
                        "DeadLetterQueue"))
                .allMatch(UnusedRules::namedForDeadLetters);
        assertThat(List.of("orders", "deadline.reminders", "expirydates", "adlqx", "dltools"))
                .noneMatch(UnusedRules::namedForDeadLetters);
    }
}
