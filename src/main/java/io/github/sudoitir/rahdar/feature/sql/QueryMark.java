package io.github.sudoitir.rahdar.feature.sql;

import java.util.List;

/**
 * One finding about a query's text: where it is, a stable code, the reason and the exact edits that fix it
 * (design 1.1 of the message-search change). The planner, the editor's lint and a refused run all report the same
 * shape, so the interface never parses a message to find the place.
 *
 * @param severity how serious it is
 * @param code a stable string such as {@code UNKNOWN_COLUMN}; the interface switches on it
 * @param message the reason, in words an operator reads
 * @param range the part of the query text at fault
 * @param fixes zero or more exact edits of the text, each offered under a label
 */
public record QueryMark(Severity severity, String code, String message, Range range, List<Fix> fixes) {

    public enum Severity {
        ERROR,
        WARNING,
        INFO
    }

    /** UTF-16 offsets into the query text, half-open. */
    public record Range(int from, int to) {}

    /** Replace {@code from} to {@code to} with {@code insert}; an insertion has {@code from == to}. */
    public record Edit(int from, int to, String insert) {}

    /** What the operator is offered, such as "Use status", and the edits that do it. */
    public record Fix(String label, List<Edit> edits) {

        public Fix {
            edits = List.copyOf(edits);
        }
    }

    public QueryMark {
        fixes = fixes == null ? List.of() : List.copyOf(fixes);
    }

    public static QueryMark error(String code, String message, Range range, List<Fix> fixes) {
        return new QueryMark(Severity.ERROR, code, message, range, fixes);
    }
}
