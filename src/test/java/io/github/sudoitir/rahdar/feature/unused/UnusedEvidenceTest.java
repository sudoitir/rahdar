package io.github.sudoitir.rahdar.feature.unused;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.unused.UnusedEvidence.Found;
import io.github.sudoitir.rahdar.feature.unused.UnusedEvidence.Result;
import io.github.sudoitir.rahdar.platform.scrape.LastUse.Use;
import io.github.sudoitir.rahdar.platform.scrape.LogEnds.LogEnd;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots.Totals;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** How the evidence of queues, topics and their readers is put together. */
class UnusedEvidenceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");
    private static final UUID CLUSTER = UUID.randomUUID();

    private static Instant ago(int days) {
        return NOW.minus(Duration.ofDays(days));
    }

    private static Totals row(String destination, String name, Long backlog, long consumers) {
        String kind = name.equals("b") ? null : "rabbitmq.queue";
        return new Totals(CLUSTER, destination, name, null, kind, null, backlog, consumers, 0, 0);
    }

    private static Use idle(String name) {
        return new Use(name, null, ago(60), NOW, true, true);
    }

    private static UnusedEvidence evidence(List<Totals> rows, List<Use> uses) {
        return new UnusedEvidence(
                rows,
                uses,
                q -> q.subscription().startsWith("DLQ"),
                n -> n.startsWith("__"),
                Totals::subscription,
                NOW);
    }

    private static Result topic(List<Totals> rows, List<Use> uses, boolean everyReader) {
        List<Use> all = new ArrayList<>(uses);
        all.add(idle("other/topic"));
        return evidence(rows, all)
                .topics(
                        List.of(new LogEnd("orders", 5, ago(80), ago(60), NOW, false)),
                        Map.of("orders", "topic/orders"),
                        everyReader);
    }

    @Test
    void queuesAreListedOldestFirstWithWhatStillWaits() {
        Result result = evidence(
                        List.of(
                                row("a", "a", 7L, 0),
                                row("b", "b", null, 0),
                                row("c", "c", 0L, 1),
                                row("d", "d", 0L, 0)),
                        List.of(new Use("a", ago(50), ago(60), NOW, true, true), idle("b"), idle("c")))
                .queues(true);

        assertThat(result.unused())
                .containsExactly(
                        new Found(null, "b", null, ago(60), false),
                        new Found("rabbitmq.queue/a", "a", 7L, ago(50), true));
        assertThat(result.judged()).isEqualTo(4);
        assertThat(result.notKnown()).as("one without history").isEqualTo(1);
    }

    @Test
    void queuesMeantToBeQuietAndTheSystemsOwnAreLeftOut() {
        Result result = evidence(
                        List.of(row("x", "DLQ.x", 3L, 0), row("y", "__own", 0L, 0)),
                        List.of(idle("DLQ.x"), idle("__own")))
                .queues(true);

        assertThat(result).isEqualTo(new Result(List.of(), 0, 0));
    }

    @Test
    void aConsumerOnOneOfTwoQueuesOfANameKeepsBoth() {
        assertThat(evidence(List.of(row("a", "q", 0L, 0), row("b", "q", 0L, 1)), List.of(idle("q")))
                        .queues(true)
                        .unused())
                .isEmpty();
    }

    @Test
    void aTopicNobodyReadsIsUnusedUnlessReadersMayBeHidden() {
        assertThat(topic(List.of(), List.of(), true).unused())
                .containsExactly(new Found("topic/orders", "orders", null, ago(60), true));
        assertThat(topic(List.of(), List.of(), false)).isEqualTo(new Result(List.of(), 1, 1));
    }

    @Test
    void aTopicThatHoldsStateIsLeftOutAndOneOfUnknownSettingsIsNotKnown() {
        assertThat(evidence(List.of(), List.of())
                        .topics(
                                List.of(
                                        new LogEnd("connect-configs", 5, ago(80), ago(60), NOW, true),
                                        new LogEnd("orders", 5, ago(80), ago(60), NOW, null)),
                                Map.of("connect-configs", "topic/connect-configs", "orders", "topic/orders"),
                                true))
                .isEqualTo(new Result(List.of(), 1, 1));
    }

    @Test
    void aTopicThatWasDeletedIsNotListed() {
        assertThat(evidence(List.of(), List.of())
                        .topics(List.of(new LogEnd("orders", 5, ago(80), ago(60), NOW, false)), Map.of(), true))
                .isEqualTo(new Result(List.of(), 0, 0));
    }

    @Test
    void aGroupTheClusterForgotStillCountsAsAReader() {
        assertThat(topic(List.of(), List.of(new Use("billing/orders", ago(20), ago(60), ago(13), false, true)), true)
                        .unused())
                .isEmpty();
        assertThat(topic(
                                List.of(),
                                List.of(
                                        new Use("billing/orders", ago(40), ago(60), ago(33), false, true),
                                        idle("other/topic")),
                                true)
                        .unused())
                .containsExactly(new Found("topic/orders", "orders", null, ago(40), true));
    }

    @Test
    void aGroupThatStillReadsKeepsItsTopic() {
        assertThat(topic(List.of(row("orders", "billing/orders", 0L, 1)), List.of(), true)
                        .unused())
                .isEmpty();
    }

    @Test
    void noQueueIsNamedWhileANodeWasNotRead() {
        assertThat(evidence(List.of(row("a", "a", 0L, 0)), List.of(idle("a"))).queues(false))
                .isEqualTo(new Result(List.of(), 1, 1));
    }

    private static Result withGroup(Use group) {
        return evidence(List.of(), List.of(group))
                .topics(
                        List.of(new LogEnd("orders", 5, ago(80), ago(60), NOW, false)),
                        Map.of("orders", "topic/orders"),
                        true);
    }

    @Test
    void noTopicIsNamedUntilTheGroupsWereWatchedAsLong() {
        Result none = new Result(List.of(), 1, 1);
        assertThat(withGroup(new Use("g/other", null, ago(60), ago(2), false, true)))
                .as("not read")
                .isEqualTo(none);
        assertThat(withGroup(new Use("g/other", null, ago(20), NOW, false, true)))
                .as("too short")
                .isEqualTo(none);
        assertThat(withGroup(new Use("g/other", null, ago(60), NOW, false, true))
                        .unused())
                .hasSize(1);
    }

    @Test
    void aQueueWithoutCountersHadNoMessageWhereOthersHaveThem() {
        Use bare = new Use("a", null, ago(60), NOW, false, true);
        assertThat(evidence(List.of(row("a", "a", 0L, 0)), List.of(bare))
                        .queues(true)
                        .unused())
                .isEmpty();
        assertThat(evidence(List.of(row("a", "a", 0L, 0)), List.of(bare, idle("b")))
                        .queues(true)
                        .unused())
                .hasSize(1);
    }

    @Test
    void aStreamOfWhichNothingIsSaidIsNotKnown() {
        Use bare = new Use("a", null, ago(60), NOW, false, true);
        assertThat(evidence(List.of(row("a", "a", null, 0)), List.of(bare, idle("b")))
                        .queues(true))
                .isEqualTo(new Result(List.of(), 1, 1));
    }
}
