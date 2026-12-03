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
 */
public record QueryAst(
        Source source,
        String subscriptionPattern,
        List<Column> projection,
        Predicate where,
        List<Order> orderBy,
        Integer limit,
        String text) {

    /** Which backend answers. {@link #DEFAULT} lets the planner choose (ADR-0058 D3). */
    public enum Source {
        DEFAULT,
        BROKER,
        INDEX
    }

    public enum Direction {
        ASC,
        DESC
    }

    public record Order(Term term, Direction direction) {}
}
