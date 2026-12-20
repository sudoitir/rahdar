package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue;

/**
 * A query that is not in the dialect (ADR-0058 D2). Every rejection names the
 * offending construct, because a rejection is a routine event an operator reads
 * and acts on, not an error condition.
 *
 * <p>{@code suggestion} carries a near match from the {@link ColumnCatalogue} when
 * there is one, so a typo costs one keystroke rather than a trip to the help.
 * {@code mark} places the refusal in the query text with a stable code and its fixes; the parser always
 * gives one, a refusal from a later stage may not.
 */
public class SqlSyntaxException extends RuntimeException {

    private final String offending;
    private final String suggestion;
    private final transient QueryMark mark;

    public SqlSyntaxException(String message) {
        this(message, null, null);
    }

    public SqlSyntaxException(String message, String offending) {
        this(message, offending, null);
    }

    public SqlSyntaxException(String message, String offending, String suggestion) {
        this(message, offending, suggestion, null);
    }

    public SqlSyntaxException(String message, String offending, String suggestion, QueryMark mark) {
        super(message);
        this.offending = offending;
        this.suggestion = suggestion;
        this.mark = mark;
    }

    public String offending() {
        return offending;
    }

    public String suggestion() {
        return suggestion;
    }

    /** Where in the query text the refusal sits, or null when the stage that refused did not place it. */
    public QueryMark mark() {
        return mark;
    }

    /** The same refusal, placed. */
    public SqlSyntaxException withMark(QueryMark placed) {
        return new SqlSyntaxException(getMessage(), offending, suggestion, placed);
    }
}
