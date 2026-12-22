package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import io.github.sudoitir.rahdar.kernel.core.SqlIdentifier;

/**
 * A table that is named like a partition and belongs to no table: the drop of an earlier release failed half way, or
 * somebody took it out to keep it. Nothing tells the two apart, so it is reported and never dropped.
 *
 * @param bytes its size on disk, indexes included
 */
public record DetachedPartition(String name, long bytes) {

    /** The statement with which whoever knows that nobody needs it removes it. */
    public String removal() {
        return "DROP TABLE " + SqlIdentifier.quote(name) + ";";
    }
}
