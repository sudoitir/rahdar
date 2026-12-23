package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import java.time.Instant;

/** Says what may hold back records of a partitioned table. Whoever lets holds keep its records contributes it as a bean. */
public interface PeriodHolds {

    /**
     * @param legal how many active legal holds cover some of the period, whatever else they ask of a record
     * @param plugins whether a plugin that may hold records back is installed; only a purge asks it which
     */
    record Held(int legal, boolean plugins) {

        static final Held NOTHING = new Held(0, false);

        boolean any() {
            return legal > 0 || plugins;
        }
    }

    /** The partitioned table it answers for. */
    String table();

    /** What may hold back records from {@code from} on and before {@code to}. */
    Held on(Instant from, Instant to);
}
