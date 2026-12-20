package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Which subscription names a query's {@code FROM} stands for: a wildcard, or a regular expression written as
 * {@code regex('…')}. A regular expression is searched in the name, as {@code ~} is in SQL, so a pattern that must
 * cover the whole name carries its own anchors.
 *
 * <p>A regular expression is the caller's text run over every name a cluster lists, so its work is bounded: the
 * matcher reads the name through a {@link CharSequence} that counts every character it looks at and stops the match
 * once the budget is spent. A pattern that backtracks without end is refused, marked at the {@code FROM} clause, rather
 * than holding a thread.
 */
final class SubscriptionNames {

    /** Characters a regular expression may look at in one planning, over every name of one cluster. */
    static final long STEP_BUDGET = 2_000_000;

    /** Whether a name is one the query's FROM stands for. */
    @FunctionalInterface
    interface Names {
        boolean matches(String name);
    }

    private SubscriptionNames() {}

    /** The names the query's FROM stands for on a system, which reads wildcards its own way (null: not known). */
    static Names of(QueryAst ast, String system) {
        return of(ast, system, STEP_BUDGET);
    }

    /** As {@link #of(QueryAst, String)}, with a regular expression's budget of {@code steps} characters. */
    static Names of(QueryAst ast, String system, long steps) {
        if (ast.patternKind() != QueryAst.PatternKind.REGEX) {
            return wildcard(ast.subscriptionPattern(), system);
        }
        Search search = new Search(ast, steps);
        return search::finds;
    }

    /** As {@link #of}, for a queue that may be written as a path ({@code vhost/name}): its own name counts too. */
    static Names ofQueue(QueryAst ast, String system) {
        Names names = of(ast, system);
        return name -> names.matches(name) || names.matches(name.substring(name.lastIndexOf('/') + 1));
    }

    private static Names wildcard(String pattern, String system) {
        if ("*".equals(pattern)) {
            return name -> true;
        }
        if (!QueueNamePattern.isPattern(system, pattern)) {
            return pattern::equals;
        }
        Predicate<String> compiled = QueueNamePattern.matcher(system, pattern);
        return compiled::test;
    }

    /** A regular expression over names, with one step budget for all of them. */
    static final class Search {

        private final QueryAst ast;
        private final Pattern pattern;
        private long left;

        Search(QueryAst ast, long budget) {
            this.ast = ast;
            this.pattern = Pattern.compile(ast.subscriptionPattern());
            this.left = budget;
        }

        boolean finds(String name) {
            try {
                return pattern.matcher(new Counting(name)).find();
            } catch (BudgetSpent _) {
                throw refused();
            }
        }

        private SqlSyntaxException refused() {
            Range from = ast.layout().clauses() == null
                    ? null
                    : ast.layout().clauses().from();
            String message = "The regular expression takes too long to match subscription names."
                    + " Use a simpler expression, or a wildcard in double quotes.";
            QueryMark mark = from == null ? null : QueryMark.error("REGEX_TOO_COSTLY", message, from, null);
            return new SqlSyntaxException(message, "regex", null, mark);
        }

        /** Counts every character the matcher reads. */
        private final class Counting implements CharSequence {

            private final CharSequence text;

            Counting(CharSequence text) {
                this.text = text;
            }

            @Override
            public char charAt(int index) {
                if (--left < 0) {
                    throw new BudgetSpent();
                }
                return text.charAt(index);
            }

            @Override
            public int length() {
                return text.length();
            }

            @Override
            public CharSequence subSequence(int start, int end) {
                return new Counting(text.subSequence(start, end));
            }

            @Override
            public String toString() {
                return text.toString();
            }
        }
    }

    private static final class BudgetSpent extends RuntimeException {

        BudgetSpent() {
            super(null, null, false, false);
        }
    }
}
