package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Operator;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import java.time.Instant;

/**
 * The earliest time a query can match, when its top-level conjuncts name one: a log is then read from where that
 * time is rather than from its start. Only an {@code AND} conjunct bounds the whole result; a bound under an
 * {@code OR} or {@code NOT} bounds nothing, so it is never used.
 */
final class TimeSeek {

    private TimeSeek() {}

    /** The lower bound on {@code timestamp}, or null when the predicate gives none. */
    static Instant lowerBound(Predicate where, Instant now) {
        if (where == null) {
            return null;
        }
        if (where instanceof Predicate.And(var parts)) {
            Instant latest = null;
            for (Predicate part : parts) {
                Instant bound = lowerBound(part, now);
                if (bound != null && (latest == null || bound.isAfter(latest))) {
                    latest = bound;
                }
            }
            return latest;
        }
        if (where instanceof Predicate.Compare(var term, var op, var value)
                && isTimestamp(term)
                && (op == Operator.GT || op == Operator.GTE || op == Operator.EQ)) {
            return instant(value, now);
        }
        if (where instanceof Predicate.Between(var term, var low, var ignored, var negated)
                && !negated
                && isTimestamp(term)) {
            return instant(low, now);
        }
        return null;
    }

    private static boolean isTimestamp(Term term) {
        return term instanceof Term.ColumnTerm(var column) && column == Column.TIMESTAMP;
    }

    private static Instant instant(Literal literal, Instant now) {
        return switch (literal) {
            case Literal.Num(var value, var ignored) -> Instant.ofEpochMilli((long) value);
            case Literal.RelativeTime(var before) -> now.minus(before);
            case Literal.Str ignored -> null;
            case Literal.Bool ignored -> null;
        };
    }
}
