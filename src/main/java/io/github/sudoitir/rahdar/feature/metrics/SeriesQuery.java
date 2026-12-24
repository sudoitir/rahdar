package io.github.sudoitir.rahdar.feature.metrics;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One question about a metric across clusters.
 *
 * @param clusters the clusters to read; empty for every cluster the caller sees
 * @param name which subscriptions: a part of their name, a pattern when it holds a {@code *}, or in double quotes one whole name; null for all
 * @param top how many series a split returns, the largest first
 * @param requestedStep the bucket width asked for, or null for the server's choice
 * @param compare whether each series comes with the window before
 */
public record SeriesQuery(
        String metric,
        List<UUID> clusters,
        String name,
        Split splitBy,
        int top,
        Instant from,
        Instant to,
        Duration requestedStep,
        boolean compare) {

    /** What gets a series of its own. */
    public enum Split {
        TOTAL,
        CLUSTER,
        SUBSCRIPTION
    }
}
