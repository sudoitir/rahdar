package io.github.sudoitir.rahdar.feature.estate;

/** A find query shorter than {@link EstateFindService#MIN_QUERY} characters, which would match nearly everything. */
public class QueryTooShortException extends RuntimeException {

    public QueryTooShortException(int minimum) {
        super("Type at least " + minimum + " characters to search across clusters.");
    }
}
