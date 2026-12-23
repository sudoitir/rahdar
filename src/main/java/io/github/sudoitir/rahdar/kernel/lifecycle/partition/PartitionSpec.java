package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

/**
 * One range-partitioned table that {@link PartitionMaintainer} keeps partitions for and
 * {@link PartitionDrops} reclaims. The owning module contributes it as a bean.
 *
 * @param table the partitioned parent, unqualified: it resolves in the current schema
 * @param column the {@code timestamptz} partition column
 * @param ahead how many periods after the current one exist at any time
 * @param storageParams the heap parameters of every partition, as in {@code WITH (...)} without the
 *     parentheses, or empty: a partitioned parent has no heap, so each partition gets them
 */
public record PartitionSpec(String table, String column, Grain grain, int ahead, String storageParams) {

    /** The storage health check reports a daily table that lacks a partition for one of this many days after today. */
    public static final int DAYS_CHECKED = 3;

    /** A daily table needs a day to spare: a day begins up to an hour before the job that adds the next partition. */
    public PartitionSpec {
        if (grain == Grain.DAY && ahead <= DAYS_CHECKED) {
            throw new IllegalArgumentException(
                    table + " needs partitions for more than " + DAYS_CHECKED + " days ahead, not " + ahead);
        }
    }
}
