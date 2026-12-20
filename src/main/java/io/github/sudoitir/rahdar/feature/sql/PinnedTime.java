package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import java.time.Duration;
import java.time.Instant;

/**
 * Holds a relative time clause ("the last hour") at the instant a search first ran. A continuation reads the search
 * again to skip what it sent; if "now" had moved, the window would have moved with it and the skipped rows would not
 * be the same rows. Reaching back by the time that has passed since the first run makes the window start where it
 * started then.
 */
final class PinnedTime {

    private PinnedTime() {}

    /** The query with every relative time reaching back as far as it did at {@code pinnedAt}. */
    static QueryAst at(QueryAst ast, Instant pinnedAt, Instant now) {
        Duration elapsed = Duration.between(pinnedAt, now);
        if (ast.where() == null || elapsed.isNegative() || elapsed.isZero()) {
            return ast;
        }
        return ast.withWhere(shift(ast.where(), elapsed));
    }

    private static Predicate shift(Predicate predicate, Duration elapsed) {
        return switch (predicate) {
            case Predicate.And(var parts) ->
                new Predicate.And(parts.stream().map(p -> shift(p, elapsed)).toList());
            case Predicate.Or(var parts) ->
                new Predicate.Or(parts.stream().map(p -> shift(p, elapsed)).toList());
            case Predicate.Not(var inner) -> new Predicate.Not(shift(inner, elapsed));
            case Predicate.Compare(var term, var op, var value) ->
                new Predicate.Compare(term, op, shift(value, elapsed));
            case Predicate.In(var term, var values, var negated) ->
                new Predicate.In(
                        term, values.stream().map(v -> shift(v, elapsed)).toList(), negated);
            case Predicate.Between(var term, var low, var high, var negated) ->
                new Predicate.Between(term, shift(low, elapsed), shift(high, elapsed), negated);
            default -> predicate;
        };
    }

    private static Literal shift(Literal literal, Duration elapsed) {
        return literal instanceof Literal.RelativeTime(var before)
                ? new Literal.RelativeTime(before.plus(elapsed))
                : literal;
    }
}
