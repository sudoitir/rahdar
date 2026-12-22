package io.github.sudoitir.rahdar.feature.estate;

import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.StalledSubscription;
import java.time.Instant;
import java.util.List;

/**
 * One cluster's row of the Dashboard and its stalled subscriptions, filtered for the caller exactly as the Dashboard is.
 *
 * @param row health, notes, reach, freshness, measures, rate, dead letters and the firing count (null without
 *     alert:read)
 * @param stalled already filtered by the subscription permission, at most ten, deepest first
 * @param stalledTruncated how many more there were
 * @param healthSince when this replica first saw the current level: a lower bound
 * @param reportsInFlight whether the cluster's system reports messages in flight
 * @param alertingOn whether alerting runs in this installation
 * @param firingRead whether the firing counts could be read
 * @param stalledTracked whether stalled subscriptions are judged in this installation
 * @param newDeadLetters the queues new dead letters came to, filtered and bounded as the stalled ones are
 * @param newDeadLettersTruncated how many more there were
 * @param deadLettersAtRest whether every queue that holds dead letters was judged and needs nobody
 * @param stalledRead whether the cluster's figures were readable, so an empty stalled list is an answer
 */
public record ClusterFigures(
        ClusterRow row,
        List<StalledSubscription> stalled,
        int stalledTruncated,
        Instant healthSince,
        boolean reportsInFlight,
        boolean alertingOn,
        boolean firingRead,
        boolean stalledTracked,
        boolean stalledRead,
        List<NewDeadLetters> newDeadLetters,
        int newDeadLettersTruncated,
        boolean deadLettersAtRest) {

    /** One queue new dead letters came to, and how many came and wait, in words. */
    public record NewDeadLetters(String subscriptionId, String name, String words) {}
}
