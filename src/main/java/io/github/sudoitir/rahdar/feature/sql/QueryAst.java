package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import java.util.List;

/**
 * The validated internal form of a query (ADR-0058). Everything downstream — the
 * planner, the selector renderer, the residual predicate, the index compiler —
 * consumes this and never a JSqlParser type, so the parser stays swappable and
 * nothing unvalidated can leak past {@link SqlQueryParser}.
 *
 * <p>Every {@link Term} here is a catalogue column, a named application property or
 * a JSON path into the body. There is no free-text term: by the time a query is a
 * {@code QueryAst} it has been checked against the whitelist.
 *
 * <p>{@code subscriptionPattern} is a wildcard pattern, or a regular expression when {@code patternKind} is
 * {@link PatternKind#REGEX}. {@code clusterNames} are the cluster names the query spells out, for the scope to resolve. A {@link Statement#COUNT} query counts what it matched per {@code groupBy} key (an
 * empty key counts them all) and returns no messages.
 */
public record QueryAst(
        Source source,
        String subscriptionPattern,
        PatternKind patternKind,
        Statement statement,
        List<Column> projection,
        Predicate where,
        List<Term> groupBy,
        List<Order> orderBy,
        Integer limit,
        String text,
        List<ClusterName> clusterNames) {

    /** A query that returns messages and names its subscription by wildcard: the form before grouping existed. */
    public QueryAst(
            Source source,
            String subscriptionPattern,
            List<Column> projection,
            Predicate where,
            List<Order> orderBy,
            Integer limit,
            String text) {
        this(
                source,
                subscriptionPattern,
                PatternKind.WILDCARD,
                Statement.MESSAGES,
                projection,
                where,
                List.of(),
                orderBy,
                limit,
                text,
                List.of());
    }

    public QueryAst {
        groupBy = groupBy == null ? List.of() : List.copyOf(groupBy);
        clusterNames = clusterNames == null ? List.of() : List.copyOf(clusterNames);
    }

    /**
     * A cluster name the query spells out in a {@code cluster = '…'} or {@code cluster IN (…)} comparison, with
     * where its quoted literal sits in the text the operator typed, so a refusal can mark it.
     */
    public record ClusterName(String name, QueryMark.Range range) {}

    /** Which backend answers. {@link #DEFAULT} lets the planner choose (ADR-0058 D3). */
    public enum Source {
        DEFAULT,
        BROKER,
        INDEX
    }

    /** How {@code FROM} names subscriptions: each system's wildcards, or {@code regex('…')}. */
    public enum PatternKind {
        WILDCARD,
        REGEX
    }

    /** Whether the query returns messages or counts them. */
    public enum Statement {
        MESSAGES,
        COUNT
    }

    public enum Direction {
        ASC,
        DESC
    }

    public record Order(Term term, Direction direction) {}
}
