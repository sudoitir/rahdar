package io.github.sudoitir.rahdar.feature.sql;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The SQL Console's bounds (ADR-0058 D6). Every one of these exists so that a query is a
 * bounded amount of broker load, and every one of them is reported when it is reached — a
 * bounded result that does not say it is bounded reads as a complete one.
 *
 * @param maxTargets how many queues one query may fan out to
 * @param scanCap how many messages one query may examine before it stops
 * @param maxRows how many rows one query may return
 * @param costCeiling the estimate above which a query is refused rather than started
 * @param timeout wall clock for one query, after which it returns what it has
 * @param maxConcurrentQueries how many queries one operator may have running, across all replicas
 * @param tailInterval how often a live tail re-reads its targets
 * @param minTailInterval the floor on {@code tailInterval}, so a tail cannot be turned into
 *     a load generator
 * @param clustersAtOnce how many clusters one search reads side by side; the rest wait their turn
 * @param permitsPerCluster how many searches may read one cluster at once, across all replicas and all operators;
 *     a cluster whose permits are taken is reported as busy and the other clusters still answer
 * @param maxGroups how many distinct groups a {@code COUNT(*) ... GROUP BY} keeps before it stops adding new ones
 *     and says it is capped
 * @param histogramBuckets the most buckets the results' histogram has; its step is chosen to fit
 * @param tailMaxRate the most rows per second a live tail delivers; the excess is counted, not delivered
 * @param tailLifetime how long a live tail runs before it ends and says so
 * @param historyRetention how long a search stays in its operator's history
 * @param maxSavedPerUser how many saved searches one operator may keep
 * @param sampleCacheEntries how many field samples completion keeps per replica. Each holds at most 50 values of at
 *     most 256 characters and they hold raw values, so the worst case is about 25 MiB per replica
 * @param sampleTtl how long a field sample is reused before the broker or index is read again
 * @param cursorTtl how long a continuation cursor can be redeemed after it was issued
 */
@ConfigurationProperties(prefix = "rahdar.sql")
public record SqlProperties(
        @DefaultValue("50") int maxTargets,
        @DefaultValue("50000") long scanCap,
        @DefaultValue("2000") int maxRows,
        @DefaultValue("250000") long costCeiling,
        @DefaultValue("30s") Duration timeout,
        @DefaultValue("2") int maxConcurrentQueries,
        @DefaultValue("5s") Duration tailInterval,
        @DefaultValue("1s") Duration minTailInterval,
        @DefaultValue("4") int clustersAtOnce,
        @DefaultValue("3") int permitsPerCluster,
        @DefaultValue("1000") int maxGroups,
        @DefaultValue("120") int histogramBuckets,
        @DefaultValue("50") int tailMaxRate,
        @DefaultValue("30m") Duration tailLifetime,
        @DefaultValue("30d") Duration historyRetention,
        @DefaultValue("200") int maxSavedPerUser,
        @DefaultValue("2000") int sampleCacheEntries,
        @DefaultValue("60s") Duration sampleTtl,
        @DefaultValue("15m") Duration cursorTtl) {

    public SqlProperties {
        if (tailInterval.compareTo(minTailInterval) < 0) {
            tailInterval = minTailInterval;
        }
    }
}
