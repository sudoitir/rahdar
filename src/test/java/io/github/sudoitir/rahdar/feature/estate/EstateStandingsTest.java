package io.github.sudoitir.rahdar.feature.estate;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.EstateDigests.SubscriptionRow;
import io.github.sudoitir.rahdar.feature.estate.EstateOverviewService.Candidate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FlowRate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SubscriptionStanding;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TroubledSubscription;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TroubledSubscriptions;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach.ReachState;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Bucket;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** What a cluster moves now and which of its subscriptions need the operator, with nothing unknown read as zero. */
class EstateStandingsTest {

    private static final Instant NOW = Instant.parse("2026-12-18T14:07:14Z");

    private final UUID id = UUID.randomUUID();

    private Digest digest(ReachState reach, boolean reported, List<Bucket> added) {
        return new Digest(
                id,
                "prod",
                new SystemView("kafka", "Apache Kafka"),
                null,
                NOW,
                null,
                ClusterHealth.Level.OK,
                null,
                List.of(),
                0,
                NOW,
                new ClusterReach(reach, NOW, 1, 1),
                List.of(),
                NOW,
                false,
                true,
                reported,
                true,
                added,
                List.of(),
                new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.NOWHERE),
                reported,
                added,
                List.of());
    }

    private static Bucket at(String time, double value) {
        return new Bucket(Instant.parse("2026-12-18T" + time + "Z"), value, null);
    }

    @Test
    void aRateIsTheNewestCompleteBucketNotTheOneStillFilling() {
        Digest d =
                digest(ReachState.REACHABLE, true, List.of(at("14:02:00", 90), at("14:04:00", 100), at("14:06:00", 7)));

        assertThat(LiveRates.arriving(d, true)).isEqualTo(new FlowRate(100.0, RateState.OK, null, false));
        assertThat(LiveRates.leaving(d, true).perSecond()).isEqualTo(100.0);
    }

    @Test
    void aRateReadWhileANodeIsSilentSaysThatItLeavesItOut() {
        List<Bucket> buckets = List.of(at("14:04:00", 100));

        assertThat(LiveRates.arriving(digest(ReachState.PARTIAL, true, buckets), true)
                        .atLeast())
                .isTrue();
        assertThat(LiveRates.leaving(digest(ReachState.PARTIAL, true, buckets), true)
                        .atLeast())
                .isTrue();
        assertThat(LiveRates.arriving(digest(ReachState.REACHABLE, true, buckets), true)
                        .atLeast())
                .isFalse();
    }

    @Test
    void anOldBucketIsNotNow() {
        FlowRate rate = LiveRates.arriving(digest(ReachState.REACHABLE, true, List.of(at("13:40:00", 100))), true);

        assertThat(rate.perSecond()).isNull();
        assertThat(rate.state()).isEqualTo(RateState.INSUFFICIENT);
    }

    @Test
    void aRateNobodyReportsReadsOrMayReadIsNeverZero() {
        List<Bucket> buckets = List.of(at("14:04:00", 100));

        assertThat(List.of(
                        LiveRates.arriving(digest(ReachState.REACHABLE, false, null), true),
                        LiveRates.arriving(digest(ReachState.REACHABLE, true, buckets), false),
                        LiveRates.arriving(digest(ReachState.UNREACHABLE, true, buckets), true),
                        LiveRates.arriving(digest(ReachState.REACHABLE, true, null), true)))
                .allSatisfy(r -> assertThat(r.perSecond()).isNull())
                .allSatisfy(r -> assertThat(r.reason()).isNotBlank())
                .extracting(FlowRate::state)
                .containsExactly(
                        RateState.NOT_REPORTED, RateState.RESTRICTED, RateState.UNAVAILABLE, RateState.UNAVAILABLE);
    }

    private Candidate row(String subscriptionId, String name, Long waiting, String verdict) {
        Backlog backlog = new Backlog(
                waiting, waiting == null ? Backlog.Accuracy.UNAVAILABLE : Backlog.Accuracy.EXACT, null, false);
        SubscriptionStanding standing = verdict == null
                ? null
                : new SubscriptionStanding(verdict, "cause", false, null, null, null, null, null, null, null);
        return new Candidate(
                digest(ReachState.REACHABLE, true, null),
                new SubscriptionRow(
                        subscriptionId, name, null, null, "queue", backlog, 0, 0, "artemis.queue", standing));
    }

    private Candidate row(String name, Long waiting, String verdict) {
        return row("artemis.queue/" + name, name, waiting, verdict);
    }

    private AlertFiringView alert(long seq, String subject) {
        return new AlertFiringView(seq, UUID.randomUUID(), id, "rule", subject, "WARNING", 1.0, NOW, null);
    }

    @Test
    void whatNobodyTakesAndWhatAnAlertFiresOnNeedTheOperatorLargestFirst() {
        Troubles alerting = new Troubles(List.of(
                alert(1, "subscription:orders"),
                alert(2, "node:" + UUID.randomUUID() + "/subscription:orders"),
                alert(3, "node:" + UUID.randomUUID()),
                alert(4, "cluster")));

        TroubledSubscriptions troubled = EstateOverviewService.troubled(
                List.of(
                        row("quiet", 900L, "HEALTHY"),
                        row("idle", 0L, "NO_CONSUMERS"),
                        row("dead", 5L, "NO_CONSUMERS"),
                        row("held", 70L, "STALLED"),
                        row("orders", null, null)),
                alerting);

        assertThat(troubled.items()).extracting(TroubledSubscription::name).containsExactly("held", "dead", "orders");
        assertThat(troubled.items().getLast().alerts()).containsExactly(1L, 2L);
        assertThat(troubled.items().getLast().backlog().value()).isNull();
        assertThat(troubled.truncated()).isZero();
    }

    /** A dead-letter queue is often the largest of them, and what stands still is the more urgent. */
    @Test
    void newDeadLettersStandBelowABacklogNobodyTakesAndAtRestTheyAreNotListed() {
        TroubledSubscriptions troubled = EstateOverviewService.troubled(
                List.of(
                        row("DLQ", 4_210L, "DEAD_LETTERS_ARRIVING"),
                        row("DLQ.old", 9_000L, "NO_CONSUMERS_EXPECTED"),
                        row("orders", 300L, "NO_CONSUMERS")),
                new Troubles(List.of()));

        assertThat(troubled.items()).extracting(TroubledSubscription::name).containsExactly("orders", "DLQ");
    }

    @Test
    void anAlertKeyedByTheWholePathNamesTheQueueOfThatVirtualHost() {
        Troubles alerting = new Troubles(List.of(alert(1, "subscription:shop/orders")));

        TroubledSubscriptions troubled = EstateOverviewService.troubled(
                List.of(
                        row("rabbitmq.quorum-queue/shop/orders", "orders", 1L, "HEALTHY"),
                        row("rabbitmq.quorum-queue/%2F/orders", "orders", 1L, "HEALTHY")),
                alerting);

        assertThat(troubled.items())
                .extracting(TroubledSubscription::subscriptionId)
                .containsExactly("rabbitmq.quorum-queue/shop/orders");
    }

    @Test
    void theListIsBoundedAndCountsWhatItLeavesOut() {
        TroubledSubscriptions troubled = EstateOverviewService.troubled(
                IntStream.range(0, 25)
                        .mapToObj(i -> row("q" + i, 1L + i, "NO_CONSUMERS"))
                        .toList(),
                new Troubles(List.of()));

        assertThat(troubled.items()).hasSize(20);
        assertThat(troubled.truncated()).isEqualTo(5);
    }
}
