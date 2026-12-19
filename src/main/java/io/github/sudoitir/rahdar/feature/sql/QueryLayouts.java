package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Operator;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Clauses;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Layout;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.TimeKind;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.TimeWindow;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.statement.select.PlainSelect;

/**
 * Finds where a parsed query's clauses, cluster list and time window stand in the text (design 1.2 of the
 * message-search change), so the editor can replace exactly that part. Clauses are found by their keywords outside
 * quotes, in order; the cluster list and the time window by the query's own top-level {@code AND} conjuncts.
 */
final class QueryLayouts {

    private QueryLayouts() {}

    static Layout of(PlainSelect select, QueryText text, Function<Expression, Predicate> predicates) {
        Clauses clauses = clauses(select, text);
        if (select.getWhere() == null) {
            return new Layout(clauses, null, TimeWindow.NONE);
        }
        List<Expression> conjuncts = new ArrayList<>();
        flatten(select.getWhere(), conjuncts);
        List<Conjunct> parsed = new ArrayList<>();
        for (Expression conjunct : conjuncts) {
            Range place = text.of(conjunct);
            if (place != null) {
                parsed.add(new Conjunct(place, predicates.apply(conjunct)));
            }
        }
        return new Layout(clauses, scopeClause(parsed), time(parsed));
    }

    private record Conjunct(Range range, Predicate predicate) {}

    private static void flatten(Expression e, List<Expression> into) {
        if (e instanceof AndExpression and) {
            flatten(and.getLeftExpression(), into);
            flatten(and.getRightExpression(), into);
        } else {
            into.add(e);
        }
    }

    // ---- clauses --------------------------------------------------------

    private static Clauses clauses(PlainSelect select, QueryText text) {
        Range select0 = text.word("SELECT");
        Range from = select0 == null ? null : text.wordAfter("FROM", select0.to());
        int after = from == null ? 0 : from.to();
        Range where = select.getWhere() == null ? null : text.wordAfter("WHERE", after);
        after = where == null ? after : where.to();
        Range group = select.getGroupBy() == null ? null : text.wordAfter("GROUP", after);
        after = group == null ? after : group.to();
        boolean ordered = select.getOrderByElements() != null
                && !select.getOrderByElements().isEmpty();
        Range order = ordered ? text.wordAfter("ORDER", after) : null;
        after = order == null ? after : order.to();
        Range limit = select.getLimit() == null ? null : text.wordAfter("LIMIT", after);
        List<Range> starts = new ArrayList<>();
        for (Range r : new Range[] {select0, from, where, group, order, limit}) {
            if (r != null) {
                starts.add(r);
            }
        }
        int end = end(text);
        return new Clauses(
                span(select0, starts, end, text),
                span(from, starts, end, text),
                span(where, starts, end, text),
                span(group, starts, end, text),
                span(order, starts, end, text),
                span(limit, starts, end, text));
    }

    /** From a keyword to the next clause's keyword, or to the end of the query without its white space and `;`. */
    private static Range span(Range start, List<Range> starts, int queryEnd, QueryText text) {
        if (start == null) {
            return null;
        }
        int end = queryEnd;
        for (Range other : starts) {
            if (other.from() > start.from()) {
                end = Math.min(end, other.from());
            }
        }
        String s = text.text();
        while (end > start.to() && Character.isWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return new Range(start.from(), Math.max(start.to(), end));
    }

    private static int end(QueryText text) {
        String s = text.text();
        int to = text.whole().to();
        while (to > 0 && (s.charAt(to - 1) == ';' || Character.isWhitespace(s.charAt(to - 1)))) {
            to--;
        }
        return to;
    }

    // ---- scope ----------------------------------------------------------

    /** The conjunct that lists clusters by name, when the query has exactly one and no other cluster-level condition. */
    private static Range scopeClause(List<Conjunct> conjuncts) {
        Range found = null;
        for (Conjunct c : conjuncts) {
            if (QueryScopeResolver.refersToCluster(c.predicate())) {
                if (found != null || !QueryScopeResolver.isNameList(c.predicate())) {
                    return null;
                }
                found = c.range();
            }
        }
        return found;
    }

    // ---- time -----------------------------------------------------------

    private static TimeWindow time(List<Conjunct> conjuncts) {
        List<Conjunct> timed =
                conjuncts.stream().filter(c -> mentionsTimestamp(c.predicate())).toList();
        if (timed.isEmpty()) {
            return TimeWindow.NONE;
        }
        if (timed.size() == 1 && timed.getFirst().predicate() instanceof Predicate.Compare compare) {
            return single(compare, timed.getFirst().range());
        }
        if (timed.size() == 1
                && timed.getFirst().predicate() instanceof Predicate.Between between
                && !between.negated()) {
            return new TimeWindow(
                    TimeKind.ABSOLUTE, timed.getFirst().range(), instant(between.low()), instant(between.high()), null);
        }
        if (timed.size() == 2 && bothAbsoluteBounds(timed) && adjacent(timed, conjuncts)) {
            Predicate.Compare a = (Predicate.Compare) timed.get(0).predicate();
            Predicate.Compare b = (Predicate.Compare) timed.get(1).predicate();
            boolean aLower = lower(a.op());
            Compare lowerBound = aLower ? new Compare(a) : new Compare(b);
            Compare upperBound = aLower ? new Compare(b) : new Compare(a);
            return new TimeWindow(
                    TimeKind.ABSOLUTE,
                    new Range(timed.get(0).range().from(), timed.get(1).range().to()),
                    instant(lowerBound.value()),
                    instant(upperBound.value()),
                    null);
        }
        return new TimeWindow(TimeKind.CUSTOM, null, null, null, null);
    }

    private record Compare(Predicate.Compare compare) {
        Literal value() {
            return compare.value();
        }
    }

    private static TimeWindow single(Predicate.Compare compare, Range range) {
        if (!(compare.term() instanceof Term.ColumnTerm)) {
            return new TimeWindow(TimeKind.CUSTOM, null, null, null, null);
        }
        if (compare.value() instanceof Literal.RelativeTime(var before) && lower(compare.op())) {
            return new TimeWindow(TimeKind.RELATIVE, range, null, null, before);
        }
        if (compare.value() instanceof Literal.Str && compare.op() != Operator.EQ && compare.op() != Operator.NE) {
            Instant at = instant(compare.value());
            return lower(compare.op())
                    ? new TimeWindow(TimeKind.ABSOLUTE, range, at, null, null)
                    : new TimeWindow(TimeKind.ABSOLUTE, range, null, at, null);
        }
        return new TimeWindow(TimeKind.CUSTOM, null, null, null, null);
    }

    private static boolean bothAbsoluteBounds(List<Conjunct> timed) {
        if (!(timed.get(0).predicate() instanceof Predicate.Compare a)
                || !(timed.get(1).predicate() instanceof Predicate.Compare b)) {
            return false;
        }
        return a.term() instanceof Term.ColumnTerm
                && b.term() instanceof Term.ColumnTerm
                && a.value() instanceof Literal.Str
                && b.value() instanceof Literal.Str
                && a.op() != Operator.EQ
                && a.op() != Operator.NE
                && b.op() != Operator.EQ
                && b.op() != Operator.NE
                && lower(a.op()) != lower(b.op());
    }

    /** The two conjuncts sit next to each other, so one range covers both and nothing else. */
    private static boolean adjacent(List<Conjunct> timed, List<Conjunct> all) {
        int first = all.indexOf(timed.get(0));
        return all.indexOf(timed.get(1)) == first + 1;
    }

    private static boolean lower(Operator op) {
        return op == Operator.GT || op == Operator.GTE;
    }

    private static Instant instant(Literal literal) {
        if (literal instanceof Literal.Str(var value)) {
            try {
                return Instant.parse(value);
            } catch (DateTimeParseException _) {
                return null;
            }
        }
        return null;
    }

    private static boolean mentionsTimestamp(Predicate p) {
        return switch (p) {
            case Predicate.And(var parts) -> parts.stream().anyMatch(QueryLayouts::mentionsTimestamp);
            case Predicate.Or(var parts) -> parts.stream().anyMatch(QueryLayouts::mentionsTimestamp);
            case Predicate.Not(var inner) -> mentionsTimestamp(inner);
            case Predicate.Compare compare -> isTimestamp(compare.term());
            case Predicate.In in -> isTimestamp(in.term());
            case Predicate.IsNull isNull -> isTimestamp(isNull.term());
            case Predicate.Like like -> isTimestamp(like.term());
            case Predicate.Between between -> isTimestamp(between.term());
            case Predicate.Match _ -> false;
        };
    }

    private static boolean isTimestamp(Term term) {
        return switch (term) {
            case Term.ColumnTerm(var column) -> column == Column.TIMESTAMP;
            case Term.CaseFold(var inner, var _) -> isTimestamp(inner);
            default -> false;
        };
    }

    /** How a relative window is written back, for a fix such as "last 1 hour". */
    static String interval(Duration d) {
        long hours = d.toHours();
        if (hours > 0 && hours % 24 == 0) {
            return hours / 24 + (hours == 24 ? " day" : " days");
        }
        if (hours > 0 && d.toMinutes() % 60 == 0) {
            return hours + (hours == 1 ? " hour" : " hours");
        }
        long minutes = d.toMinutes();
        return minutes + (minutes == 1 ? " minute" : " minutes");
    }
}
