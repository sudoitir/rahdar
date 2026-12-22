package io.github.sudoitir.rahdar.kernel.lifecycle;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.time.Instant;

/**
 * A store the data lifecycle purges, previews and reports (ADR-0134). The engine owns the policy,
 * the schedule, the once-per-installation lock and the audit; the store only knows its own tables.
 */
@PluginApi
public interface ManagedStore {

    StoreDef def();

    StoreUsage usage();

    /** What {@link #purgeBatch} would remove, in total, for {@code cutoff}. Deletes nothing. */
    PurgeEstimate preview(Instant cutoff);

    /**
     * Removes at most one bounded batch of what is older than {@code cutoff}, in its own short
     * transaction, so a concurrent writer waits for one batch at most. Called until it returns 0.
     *
     * @param limit the most rows one batch should touch; a partition store may drop one whole
     *     expired partition instead
     * @return how many rows it removed
     */
    long purgeBatch(Instant cutoff, int limit);

    /** The quota the store starts with, in its quota unit; 0 means none until an operator sets one. */
    default int defaultQuota() {
        return 0;
    }

    /**
     * Removes at most one bounded batch of the oldest data, whatever its age, to bring a store that is over its
     * quota under it. For a store whose quota counts rows. A store that does not override this only warns.
     *
     * <p>The next run decides from {@link #usage} again, so that must know what this removed. The planner's estimate
     * does not until the table is analyzed: a store that reports it runs {@code ANALYZE} after its last batch.
     *
     *
     * @param excessRows how many rows the store holds beyond its quota
     * @param limit the most rows one batch should touch
     * @return how many rows it removed; 0 when it removed nothing
     */
    default long trimOldest(long excessRows, int limit) {
        return 0;
    }

    /**
     * {@link #trimOldest} for a store whose quota counts bytes. A deleted row frees no space until a vacuum gives it
     * back, so a store measured by its size on disk drops whole partitions, and never the one being written. A store
     * that does not override this only warns.
     *
     * @param excessBytes how many bytes the store holds beyond its quota
     * @param limit the most rows one batch should touch; a partition store may drop one whole partition instead
     * @return how many bytes it freed; 0 when it removed nothing
     */
    default long trimOldestBytes(long excessBytes, int limit) {
        return 0;
    }

    /**
     * When this store gives data up for a database that reaches its size limit: the store with the lowest number first,
     * through {@link #trimOldestBytes}, and one with 0 never. Give a number only to data that is cheap to lose.
     */
    default int reclaimOrder() {
        return 0;
    }
}
