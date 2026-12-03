package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.messages.FilterSyntaxException;
import io.github.sudoitir.rahdar.feature.messages.MessageFilterParser;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Direction;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Order;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Source;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.SelectItem;
import org.springframework.stereotype.Component;

/**
 * Parses the SQL Console dialect and validates it (ADR-0058 D1/D2).
 *
 * <p>The validation is a <strong>tree walk that rejects by default</strong>. Every
 * node type not handled below is refused, so a construct nobody thought about is a
 * rejection rather than a surprise. A regular expression over the query text would
 * be the usual way to get this wrong — casing, comments and whitespace all defeat
 * it — so the text is never inspected, only the tree.
 *
 * <p>The output is a {@link QueryAst}: catalogue columns, named properties and
 * literals. No fragment of the operator's text survives into it, which is what
 * makes {@link SelectorRenderer} and the index compiler safe by construction.
 */
@Component
public class SqlQueryParser {

    /** {@code FROM broker."X"} / {@code FROM index."X"} — the source qualifier (D3). */
    private static final String SOURCE_BROKER = "broker";

    private static final String SOURCE_INDEX = "index";

    private final MessageFilterParser filter = new MessageFilterParser();

    public QueryAst parse(String sql) {
        try {
            return parseQuery(sql);
        } catch (FilterSyntaxException e) {
            throw new SqlSyntaxException(e.getMessage(), e.offending(), e.suggestion());
        }
    }

    private QueryAst parseQuery(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new SqlSyntaxException("The query is empty.");
        }
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(sql);
        } catch (JSQLParserException e) {
            throw new SqlSyntaxException("Not valid SQL: " + firstLine(e.getMessage()));
        }
        if (!(statement instanceof PlainSelect select)) {
            throw new SqlSyntaxException(
                    "The console runs SELECT only — it cannot change messages. Act on a result row instead.",
                    statement.getClass().getSimpleName().toUpperCase(Locale.ROOT));
        }
        rejectUnsupportedSelectClauses(select);

        FromTarget from = parseFrom(select);
        List<Column> projection = parseProjection(select);
        Predicate where = select.getWhere() == null ? null : predicate(select.getWhere());
        List<Order> orderBy = parseOrderBy(select);
        Integer limit = parseLimit(select);

        rejectLogOnlyColumns(where, orderBy, projection);
        return new QueryAst(from.source(), from.subscriptionPattern(), projection, where, orderBy, limit, sql.trim());
    }

    /** A log record's key, partition and offset are columns of a topic's browse and tail, not of this console. */
    private static void rejectLogOnlyColumns(Predicate where, List<Order> orderBy, List<Column> projection) {
        List<Term> terms = new ArrayList<>(FilterAst.terms(where));
        orderBy.forEach(order -> terms.add(order.term()));
        List<String> names = new ArrayList<>();
        terms.forEach(term -> {
            if (term instanceof Term.ColumnTerm(var column) && column.logOnly()) {
                names.add(column.sqlName());
            }
        });
        projection.stream().filter(Column::logOnly).map(Column::sqlName).forEach(names::add);
        if (!names.isEmpty()) {
            throw new SqlSyntaxException(
                    "'" + names.getFirst() + "' is a column of a log's browse and follow, not of this console.",
                    names.getFirst());
        }
    }

    // ---- clause-level rejections ---------------------------------------

    private void rejectUnsupportedSelectClauses(PlainSelect select) {
        if (select.getJoins() != null && !select.getJoins().isEmpty()) {
            throw new SqlSyntaxException(
                    "The dialect has no joins. A query reads one subscription pattern; use a wildcard in FROM to span subscriptions.",
                    "JOIN");
        }
        if (select.getGroupBy() != null) {
            throw new SqlSyntaxException("The dialect has no GROUP BY.", "GROUP BY");
        }
        if (select.getHaving() != null) {
            throw new SqlSyntaxException("The dialect has no HAVING.", "HAVING");
        }
        if (select.getDistinct() != null) {
            throw new SqlSyntaxException("The dialect has no DISTINCT.", "DISTINCT");
        }
        if (select.getWithItemsList() != null && !select.getWithItemsList().isEmpty()) {
            throw new SqlSyntaxException("The dialect has no common table expressions.", "WITH");
        }
        if (select.getOffset() != null || select.getFetch() != null) {
            throw new SqlSyntaxException("The dialect has no OFFSET or FETCH — use LIMIT.", "OFFSET");
        }
        if (select.getIntoTables() != null && !select.getIntoTables().isEmpty()) {
            throw new SqlSyntaxException("The console cannot write. SELECT INTO is not part of the dialect.", "INTO");
        }
    }

    // ---- FROM ----------------------------------------------------------

    private record FromTarget(Source source, String subscriptionPattern) {}

    /**
     * Resolves the source qualifier and the subscription pattern.
     *
     * <p>JSqlParser splits a dotted name into schema and table parts <em>even inside
     * double quotes</em>, so {@code "ORDER.IN"} arrives as {@code "ORDER"."IN"}. The
     * fully-qualified name puts it back together; the leading segment is a source
     * only when it is the bare word {@code broker} or {@code index}, which is why
     * those two are written unquoted and a queue actually named {@code broker.x} is
     * still reachable as {@code broker."broker.x"}.
     */
    private FromTarget parseFrom(PlainSelect select) {
        if (!(select.getFromItem() instanceof Table table)) {
            throw new SqlSyntaxException(
                    "FROM must name a subscription or a subscription wildcard, in double quotes.",
                    select.getFromItem() == null ? "FROM" : select.getFromItem().toString());
        }
        List<String> segments =
                new ArrayList<>(Arrays.asList(table.getFullyQualifiedName().split("\\.")));
        Source source = Source.DEFAULT;
        String head = segments.getFirst();
        if (SOURCE_BROKER.equalsIgnoreCase(head) && segments.size() > 1) {
            source = Source.BROKER;
            segments.removeFirst();
        } else if (SOURCE_INDEX.equalsIgnoreCase(head) && segments.size() > 1) {
            source = Source.INDEX;
            segments.removeFirst();
        }
        // The quote spans the segments the parser split on ("ORDER.IN" arrives as
        // "ORDER / IN"), so the name is reassembled first and unquoted after.
        String pattern = String.join(".", segments).replace("\"", "");
        if (pattern.isBlank()) {
            throw new SqlSyntaxException("FROM names no subscription.", "FROM");
        }
        return new FromTarget(source, pattern);
    }

    // ---- projection ----------------------------------------------------

    /** An empty projection means {@code *} — every catalogue column the source has. */
    private List<Column> parseProjection(PlainSelect select) {
        List<SelectItem<?>> items = select.getSelectItems();
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<Column> columns = new ArrayList<>();
        for (SelectItem<?> item : items) {
            Expression e = item.getExpression();
            if (e instanceof net.sf.jsqlparser.statement.select.AllColumns) {
                return List.of();
            }
            Term term = term(e);
            if (term instanceof Term.ColumnTerm(var column)) {
                columns.add(column);
            } else {
                // props.* and body->>'x' are selected by asking for the whole row;
                // narrowing the projection to them would drop the identity columns a
                // result row is required to carry.
                return List.of();
            }
        }
        return List.copyOf(columns);
    }

    private List<Order> parseOrderBy(PlainSelect select) {
        List<OrderByElement> elements = select.getOrderByElements();
        if (elements == null || elements.isEmpty()) {
            return List.of();
        }
        return elements.stream()
                .map(e -> new Order(term(e.getExpression()), e.isAsc() ? Direction.ASC : Direction.DESC))
                .toList();
    }

    private Integer parseLimit(PlainSelect select) {
        if (select.getLimit() == null || select.getLimit().getRowCount() == null) {
            return null;
        }
        Expression rows = select.getLimit().getRowCount();
        if (rows instanceof LongValue lv) {
            long v = lv.getValue();
            if (v <= 0) {
                throw new SqlSyntaxException("LIMIT must be positive.", Long.toString(v));
            }
            return (int) Math.min(v, Integer.MAX_VALUE);
        }
        throw new SqlSyntaxException("LIMIT must be a whole number.", rows.toString());
    }

    // ---- WHERE and terms: the shared filter core ----------------------

    private Predicate predicate(Expression e) {
        return filter.predicate(e);
    }

    private Term term(Expression e) {
        return filter.term(e);
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "unparseable";
        }
        return s.lines().findFirst().orElse("unparseable").trim();
    }
}
