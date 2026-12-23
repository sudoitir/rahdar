package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import io.github.sudoitir.rahdar.kernel.core.SqlIdentifier;

/**
 * A table that is named like a partition and belongs to no table: the drop of an earlier release failed half way, or
 * somebody took it out to keep it. Nothing tells the two apart, so it is reported and never dropped.
 *
 * @param bytes its size on disk, indexes included
 * @param held what may hold its records back
 */
public record DetachedPartition(String name, long bytes, PeriodHolds.Held held) {

    /** The statement with which whoever knows that nobody needs it removes it; null while something may hold its records. */
    public String removal() {
        return held.any() ? null : "DROP TABLE " + SqlIdentifier.quote(name) + ";";
    }
}
