package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Operator;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.messages.MessagePredicate;
import io.github.sudoitir.rahdar.feature.messages.Truth;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Target;
import java.util.regex.Pattern;

/**
 * Evaluates the target-level conjuncts — {@code subscription}, {@code destination}, {@code node}, {@code cluster} and
 * {@code system} — against a resolved target, so a node the query excludes is never asked at all. This is the
 * cheapest of the three evaluation classes: it runs during planning, before any broker is contacted.
 *
 * <p>It is a boolean evaluator over SQL's three truth values. A term it cannot read (a priority, a property, a
 * cluster nobody told it) makes the comparison {@link Truth#UNKNOWN}, and unknown stays unknown through {@code NOT},
 * {@code AND} and {@code OR}. A target is excluded only when the whole predicate is {@link Truth#FALSE}: a predicate
 * that says nothing about a target must never exclude it, however it is nested, and a negation must not turn "cannot
 * tell" into "no".
 */
final class TargetPredicateEvaluator {

    private TargetPredicateEvaluator() {}

    /** Whether the target is kept, for a predicate over what a target alone knows. */
    static boolean matches(Predicate predicate, Target target) {
        return matches(predicate, target, null, null);
    }

    /** Whether the target is kept, for a predicate that may also name the cluster and its system. */
    static boolean matches(Predicate predicate, Target target, String cluster, String system) {
        return evaluate(predicate, new Subject(target, cluster, system)) != Truth.FALSE;
    }

    /** What a cluster-level predicate says about a cluster, for the planner to choose the clusters it reads. */
    static Truth evaluateCluster(Predicate predicate, String cluster, String system) {
        return evaluate(predicate, new Subject(null, cluster, system));
    }

    /** What the predicate is evaluated against: a target (when there is one) of a cluster of a system. */
    private record Subject(Target target, String cluster, String system) {}

    /** A term's value: unresolved when this evaluator cannot read it, null when it can and there is none. */
    private record Value(boolean resolved, String text) {
        static final Value UNRESOLVED = new Value(false, null);
    }

    private static Truth evaluate(Predicate predicate, Subject subject) {
        return switch (predicate) {
            case Predicate.And(var parts) ->
                parts.stream().map(p -> evaluate(p, subject)).reduce(Truth.TRUE, Truth::and);
            case Predicate.Or(var parts) ->
                parts.stream().map(p -> evaluate(p, subject)).reduce(Truth.FALSE, Truth::or);
            case Predicate.Not(var inner) -> evaluate(inner, subject).not();
            case Predicate.Compare compare -> compare(compare, subject);
            case Predicate.In in -> in(in, subject);
            case Predicate.IsNull(var term, var negated) -> {
                Value value = value(term, subject);
                yield value.resolved() ? Truth.of(value.text() == null).negatedIf(negated) : Truth.UNKNOWN;
            }
            case Predicate.Like like -> like(like, subject);
            case Predicate.Between between -> between(between, subject);
            // A target is a queue on a node; nothing about it can be full-text
            // searched, so this predicate excludes no target.
            case Predicate.Match _ -> Truth.UNKNOWN;
        };
    }

    private static Truth compare(Predicate.Compare compare, Subject subject) {
        Value left = value(compare.term(), subject);
        if (left.text() == null || !(compare.value() instanceof Literal.Str(var right))) {
            return Truth.UNKNOWN;
        }
        return order(compare.op(), left.text().compareTo(right));
    }

    private static Truth order(Operator op, int order) {
        return Truth.of(
                switch (op) {
                    case EQ -> order == 0;
                    case NE -> order != 0;
                    case LT -> order < 0;
                    case LTE -> order <= 0;
                    case GT -> order > 0;
                    case GTE -> order >= 0;
                });
    }

    private static Truth in(Predicate.In in, Subject subject) {
        Value left = value(in.term(), subject);
        if (left.text() == null) {
            return Truth.UNKNOWN;
        }
        boolean found =
                in.values().stream().anyMatch(v -> v instanceof Literal.Str(var text) && text.equals(left.text()));
        return Truth.of(found).negatedIf(in.negated());
    }

    private static Truth like(Predicate.Like like, Subject subject) {
        Value left = value(like.term(), subject);
        if (left.text() == null) {
            return Truth.UNKNOWN;
        }
        int flags = like.caseInsensitive() ? Pattern.CASE_INSENSITIVE : 0;
        boolean hit = Pattern.compile(MessagePredicate.likeToRegex(like.pattern(), like.escape()), flags)
                .matcher(left.text())
                .matches();
        return Truth.of(hit).negatedIf(like.negated());
    }

    private static Truth between(Predicate.Between between, Subject subject) {
        Value left = value(between.term(), subject);
        if (left.text() == null
                || !(between.low() instanceof Literal.Str(var low))
                || !(between.high() instanceof Literal.Str(var high))) {
            return Truth.UNKNOWN;
        }
        boolean inside = left.text().compareTo(low) >= 0 && left.text().compareTo(high) <= 0;
        return Truth.of(inside).negatedIf(between.negated());
    }

    private static Value value(Term term, Subject subject) {
        if (!(term instanceof Term.ColumnTerm(var c))) {
            return Value.UNRESOLVED;
        }
        return switch (c) {
            case SUBSCRIPTION ->
                subject.target() == null
                        ? Value.UNRESOLVED
                        : new Value(true, subject.target().subscription());
            case DESTINATION ->
                subject.target() == null
                        ? Value.UNRESOLVED
                        : new Value(true, subject.target().destination());
            case NODE ->
                subject.target() == null
                        ? Value.UNRESOLVED
                        : new Value(true, subject.target().nodeName());
            case CLUSTER -> subject.cluster() == null ? Value.UNRESOLVED : new Value(true, subject.cluster());
            case SYSTEM -> subject.system() == null ? Value.UNRESOLVED : new Value(true, subject.system());
            default -> Value.UNRESOLVED;
        };
    }
}
