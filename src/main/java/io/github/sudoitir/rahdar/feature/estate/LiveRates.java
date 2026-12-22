package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.estate.EstateDigests.Digest;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FlowRate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach.ReachState;
import io.github.sudoitir.rahdar.platform.scrape.MetricSamples.Bucket;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * What a cluster takes in and gives out now. The bucket still filling holds part of its messages and all of its seconds,
 * so it would read too low: the newest complete one is what "now" is. An old one is not now, and is not given as such.
 * While some nodes do not answer the rate is of the others, and says that it is a floor.
 */
final class LiveRates {

    /** A complete bucket that ended longer ago than this says nothing about now. */
    static final Duration RECENT = Duration.ofMinutes(6);

    private LiveRates() {}

    static FlowRate arriving(Digest d, boolean readsAll) {
        return of(d, d.reportsAdded(), "messages added", d.rate(), readsAll);
    }

    static FlowRate leaving(Digest d, boolean readsAll) {
        return of(d, d.reportsAcknowledged(), "messages acknowledged", d.acknowledged(), readsAll);
    }

    private static FlowRate of(Digest d, boolean reported, String what, List<Bucket> buckets, boolean readsAll) {
        if (!reported) {
            return none(RateState.NOT_REPORTED, d.system().name() + " does not report " + what + ".");
        }
        if (!readsAll) {
            return none(
                    RateState.RESTRICTED,
                    "You may read only some of this cluster's subscriptions, so its total rate is not shown.");
        }
        if (d.reach().state() == ReachState.UNREACHABLE) {
            return none(RateState.UNAVAILABLE, "No node answers now.");
        }
        if (!d.readable() || buckets == null) {
            return none(RateState.UNAVAILABLE, "The rate could not be read.");
        }
        Instant now = d.builtAt();
        return buckets.stream()
                .filter(b -> !b.ts().plus(EstateDigests.RATE_STEP).isAfter(now))
                .max(Comparator.comparing(Bucket::ts))
                .filter(b -> !b.ts().plus(EstateDigests.RATE_STEP).plus(RECENT).isBefore(now))
                .map(b -> new FlowRate(b.value(), RateState.OK, null, d.reach().state() == ReachState.PARTIAL))
                .orElseGet(() -> none(RateState.INSUFFICIENT, "No sample in the last few minutes."));
    }

    private static FlowRate none(RateState state, String reason) {
        return new FlowRate(null, state, reason, false);
    }
}
