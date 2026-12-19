package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.EstatePlan.Tail;

/**
 * A live tail asked for on a search it cannot follow: more than one cluster that the index does not capture. It
 * carries the reason and the edit that makes the search followable, so the caller is never left to guess.
 */
public class TailTooWideException extends RuntimeException {

    private final transient Tail tail;

    public TailTooWideException(Tail tail) {
        super(tail.reason());
        this.tail = tail;
    }

    public String reason() {
        return tail.reason();
    }

    /** The edit that narrows the search to one cluster; null when there is none. */
    public QueryMark.Fix fix() {
        return tail.fix();
    }
}
