package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue;
import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.messages.FilterSyntaxException;
import io.github.sudoitir.rahdar.feature.messages.MessageFilterParser;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Direction;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Order;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.PatternKind;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Source;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Edit;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Fix;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.BinaryExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.NotExpression;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.NotEqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.GroupByElement;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.TableFunction;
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
 *
 * <p>Every refusal carries a {@link QueryMark}: the range of the text at fault, a stable code, and the exact edits
 * that fix it where one exists. The ranges come from the parser's own node positions, converted to offsets.
 */
@Component
public class SqlQueryParser {

    /** {@code FROM broker."X"} / {@code FROM index."X"} — the source qualifier (D3). */
    private static final String SOURCE_BROKER = "broker";

    private static final String SOURCE_INDEX = "index";

    private static final String REGEX_FUNCTION = "regex";

    /** A regular expression in FROM is matched against every subscription name, so its size is bounded. */
    private static final int MAX_REGEX_LENGTH = 256;

    private static final String SYNTAX = "SYNTAX";
    private static final String NOT_IN_DIALECT = MessageFilterParser.NOT_IN_DIALECT;
    private static final String GROUP_BY_REQUIRED = "GROUP_BY_REQUIRED";
    private static final String OLD_COLUMN_NAME = "OLD_COLUMN_NAME";

    private static final Pattern PARSER_PLACE = Pattern.compile("at line (\\d+), column (\\d+)");
    private static final Pattern PARSER_TOKEN = Pattern.compile("Encountered: <\\w+> / \"((?:[^\"\\\\]|\\\\.)*)\"");

    /** Names the dialect used before the columns were renamed to subscription and destination. */
    private static final Map<String, String> OLD_COLUMN_NAMES =
            Map.of("queue", "subscription", "address", "destination");

    private final MessageFilterParser filter = new MessageFilterParser();

    /**
     * An unquoted FROM name that holds a wildcard ({@code FROM *}, {@code FROM orders.#}, {@code FROM broker.>}). The
     * SQL parser reads none of them as a table, so the text it parses has the name replaced by underscores of the same
     * length, which keeps every position in the operator's own text; the pattern is read from the original.
     */
    private static final Pattern BARE_FROM =
            Pattern.compile("(?i)(\\bFROM\\s+)((?:(broker|index)\\.)?)([\\w./-]*[*#>][\\w.*#>/-]*)(?=\\s|;|$)");

    private record BareFrom(Source source, String pattern) {}

    private record Readable(String sql, BareFrom bare) {

        static Readable of(String sql) {
            Matcher m = BARE_FROM.matcher(code(sql));
            if (!m.find()) {
                return new Readable(sql, null);
            }
            int from = m.start(2);
            int to = m.end(4);
            String source = m.group(3);
            String replaced = sql.substring(0, from) + "_".repeat(to - from) + sql.substring(to);
            Source kind =
                    source == null ? Source.DEFAULT : source.equalsIgnoreCase("index") ? Source.INDEX : Source.BROKER;
            return new Readable(replaced, new BareFrom(kind, m.group(4)));
        }
    }

    /**
     * The text with everything inside a quoted string, a quoted name or a comment blanked out, same length: only code is
     * left to look for a bare FROM in, so a {@code FROM a*} in a literal or a comment is never read as the query's.
     */
    private static String code(String sql) {
        char[] out = sql.toCharArray();
        int i = 0;
        while (i < out.length) {
            char c = out[i];
            if (c == '\'' || c == '"') {
                int end = i + 1;
                while (end < out.length) {
                    if (out[end] == c) {
                        if (end + 1 < out.length && out[end + 1] == c) {
                            end += 2;
                            continue;
                        }
                        break;
                    }
                    end++;
                }
                blank(out, i, Math.min(end + 1, out.length));
                i = end + 1;
            } else if (c == '-' && i + 1 < out.length && out[i + 1] == '-' && startsToken(out, i)) {
                int end = i;
                while (end < out.length && out[end] != '\n') {
                    end++;
                }
                blank(out, i, end);
                i = end;
            } else if (c == '/' && i + 1 < out.length && out[i + 1] == '*' && startsToken(out, i)) {
                int end = sql.indexOf("*/", i + 2);
                end = end < 0 ? out.length : end + 2;
                blank(out, i, end);
                i = end;
            } else {
                i++;
            }
        }
        return new String(out);
    }

    /**
     * A comment opens only where a token can start, so a bare name such as {@code prod/*} or {@code orders--dlq*} keeps
     * its {@code /*} and {@code --} as part of the name.
     */
    private static boolean startsToken(char[] text, int at) {
        if (at == 0) {
            return true;
        }
        char before = text[at - 1];
        return Character.isWhitespace(before) || before == ';' || before == '(' || before == ',';
    }

    private static void blank(char[] text, int from, int to) {
        for (int k = from; k < to; k++) {
            if (text[k] != '\n') {
                text[k] = ' ';
            }
        }
    }

    public QueryAst parse(String sql) {
        QueryText text = new QueryText(sql);
        try {
            return parseQuery(sql, text);
        } catch (FilterSyntaxException e) {
            throw refusal(e, text);
        } catch (SqlSyntaxException e) {
            if (e.mark() != null) {
                throw e;
            }
            Range place = e.offending() == null ? null : text.word(e.offending());
            throw e.withMark(
                    QueryMark.error(NOT_IN_DIALECT, e.getMessage(), place == null ? text.whole() : place, List.of()));
        }
    }

    private QueryAst parseQuery(String sql, QueryText text) {
        if (sql == null || sql.isBlank()) {
            throw refuse(SYNTAX, "The query is empty.", null, text.whole());
        }
        Readable readable = Readable.of(sql);
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(readable.sql());
        } catch (JSQLParserException e) {
            throw syntaxError(e, text);
        }
        if (!(statement instanceof PlainSelect select)) {
            throw refuse(
                    NOT_IN_DIALECT,
                    "The console runs SELECT only — it cannot change messages. Act on a result row instead.",
                    statement.getClass().getSimpleName().toUpperCase(Locale.ROOT),
                    text.whole());
        }
        rejectUnsupportedSelectClauses(select, text);

        FromTarget from = readable.bare() != null
                ? new FromTarget(readable.bare().source(), readable.bare().pattern(), PatternKind.WILDCARD)
                : parseFrom(select, text);
        Predicate where = select.getWhere() == null ? null : predicate(select.getWhere());
        Shape shape = parseShape(select, text);
        List<Order> orderBy = parseOrderBy(select);
        Integer limit = parseLimit(select, text);

        rejectLogOnlyColumns(where, orderBy, shape, text);
        return new QueryAst(
                from.source(),
                from.pattern(),
                from.kind(),
                shape.statement(),
                shape.projection(),
                where,
                shape.groupBy(),
                orderBy,
                limit,
                sql.trim(),
                select.getWhere() == null ? List.of() : clusterNames(select.getWhere(), text),
                QueryLayouts.of(select, text, this::predicate));
    }

    /** The names a {@code cluster = '…'} or {@code cluster IN ('…')} comparison spells out, anywhere in the tree. */
    private static List<QueryAst.ClusterName> clusterNames(Expression where, QueryText text) {
        List<QueryAst.ClusterName> names = new ArrayList<>();
        collectClusterNames(where, text, names);
        return names;
    }

    private static void collectClusterNames(Expression e, QueryText text, List<QueryAst.ClusterName> into) {
        switch (e) {
            case BinaryExpression binary
            when binary instanceof AndExpression || binary instanceof OrExpression -> {
                collectClusterNames(binary.getLeftExpression(), text, into);
                collectClusterNames(binary.getRightExpression(), text, into);
            }
            case BinaryExpression binary
            when binary instanceof EqualsTo || binary instanceof NotEqualsTo -> {
                if (isClusterColumn(binary.getLeftExpression())
                        && binary.getRightExpression() instanceof StringValue s) {
                    into.add(clusterName(s, text));
                } else if (isClusterColumn(binary.getRightExpression())
                        && binary.getLeftExpression() instanceof StringValue s) {
                    into.add(clusterName(s, text));
                }
            }
            case InExpression in
            when isClusterColumn(in.getLeftExpression()) -> {
                if (in.getRightExpression() instanceof ExpressionList<?> list) {
                    list.forEach(item -> {
                        if (item instanceof StringValue s) {
                            into.add(clusterName(s, text));
                        }
                    });
                }
            }
            case NotExpression not -> collectClusterNames(not.getExpression(), text, into);
            case ParenthesedExpressionList<?> list
            when list.size() == 1 -> collectClusterNames((Expression) list.getFirst(), text, into);
            default -> {
                // Nothing else names a cluster.
            }
        }
    }

    private static boolean isClusterColumn(Expression e) {
        return e instanceof net.sf.jsqlparser.schema.Column column
                && column.getTable() == null
                && ColumnCatalogue.CLUSTER_COLUMN.equalsIgnoreCase(column.getColumnName());
    }

    private static QueryAst.ClusterName clusterName(StringValue literal, QueryText text) {
        return new QueryAst.ClusterName(literal.getNotExcapedValue(), placeOf(literal, text));
    }

    // ---- refusals ------------------------------------------------------

    private static SqlSyntaxException refuse(String code, String message, String offending, Range range) {
        return refuse(code, message, offending, null, range, List.of());
    }

    private static SqlSyntaxException refuse(
            String code, String message, String offending, String suggestion, Range range, List<Fix> fixes) {
        return new SqlSyntaxException(message, offending, suggestion, QueryMark.error(code, message, range, fixes));
    }

    /** A refusal from the shared filter core, placed in the query and, for a near miss, given the edit that uses it. */
    private SqlSyntaxException refusal(FilterSyntaxException e, QueryText text) {
        String code = e.code() == null ? NOT_IN_DIALECT : e.code();
        String suggestion = e.suggestion();
        String message = e.getMessage();
        Range place = text.of(e.span());
        if (place == null && e.offending() != null) {
            place = text.word(e.offending());
        }
        if (place == null) {
            place = text.whole();
        }
        if (MessageFilterParser.UNKNOWN_COLUMN.equals(code) && e.offending() != null) {
            String renamed = OLD_COLUMN_NAMES.get(e.offending().toLowerCase(Locale.ROOT));
            if (renamed != null) {
                code = OLD_COLUMN_NAME;
                suggestion = renamed;
                message = "'" + e.offending() + "' is now called '" + renamed + "'.";
            }
        }
        List<Fix> fixes = suggestion == null
                ? List.of()
                : List.of(new Fix("Use " + suggestion, List.of(new Edit(place.from(), place.to(), suggestion))));
        return refuse(code, message, e.offending(), suggestion, place, fixes);
    }

    private static SqlSyntaxException syntaxError(JSQLParserException e, QueryText text) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            Matcher place = message == null ? null : PARSER_PLACE.matcher(message);
            if (place != null && place.find()) {
                Matcher token = PARSER_TOKEN.matcher(message);
                int length = token.find() ? token.group(1).replace("\\", "").length() : 1;
                Range range = text.at(Integer.parseInt(place.group(1)), Integer.parseInt(place.group(2)), length);
                return refuse(SYNTAX, "Not valid SQL: " + firstLine(e.getMessage()), null, range);
            }
        }
        return refuse(SYNTAX, "Not valid SQL: " + firstLine(e.getMessage()), null, text.whole());
    }

    // ---- clause-level rejections ---------------------------------------

    private void rejectUnsupportedSelectClauses(PlainSelect select, QueryText text) {
        if (select.getJoins() != null && !select.getJoins().isEmpty()) {
            throw clauseRefusal(
                    "The dialect has no joins. A query reads one subscription pattern; use a wildcard in FROM to span subscriptions.",
                    "JOIN",
                    text);
        }
        if (select.getHaving() != null) {
            throw clauseRefusal("The dialect has no HAVING.", "HAVING", text);
        }
        if (select.getDistinct() != null) {
            throw clauseRefusal("The dialect has no DISTINCT.", "DISTINCT", text);
        }
        if (select.getWithItemsList() != null && !select.getWithItemsList().isEmpty()) {
            throw clauseRefusal("The dialect has no common table expressions.", "WITH", text);
        }
        if (select.getOffset() != null || select.getFetch() != null) {
            throw clauseRefusal("The dialect has no OFFSET or FETCH — use LIMIT.", "OFFSET", text);
        }
        if (select.getIntoTables() != null && !select.getIntoTables().isEmpty()) {
            throw clauseRefusal("The console cannot write. SELECT INTO is not part of the dialect.", "INTO", text);
        }
    }

    private static SqlSyntaxException clauseRefusal(String message, String keyword, QueryText text) {
        Range place = text.word(keyword);
        return refuse(NOT_IN_DIALECT, message, keyword, place == null ? text.whole() : place);
    }

    // ---- FROM ----------------------------------------------------------

    private record FromTarget(Source source, String pattern, PatternKind kind) {}

    /**
     * Resolves the source qualifier and the subscription pattern, or {@code regex('…')}.
     *
     * <p>JSqlParser splits a dotted name into schema and table parts <em>even inside
     * double quotes</em>, so {@code "ORDER.IN"} arrives as {@code "ORDER"."IN"}. The
     * fully-qualified name puts it back together; the leading segment is a source
     * only when it is the bare word {@code broker} or {@code index}, which is why
     * those two are written unquoted and a queue actually named {@code broker.x} is
     * still reachable as {@code broker."broker.x"}.
     */
    private FromTarget parseFrom(PlainSelect select, QueryText text) {
        if (select.getFromItem() instanceof TableFunction function) {
            return regexFrom(function, text);
        }
        if (!(select.getFromItem() instanceof Table table)) {
            Range place = select.getFromItem() == null ? text.word("FROM") : text.of(select.getFromItem());
            throw refuse(
                    NOT_IN_DIALECT,
                    "FROM must name a subscription or a subscription wildcard, in double quotes, or regex('…').",
                    select.getFromItem() == null ? "FROM" : select.getFromItem().toString(),
                    place == null ? text.whole() : place);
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
            throw refuse(NOT_IN_DIALECT, "FROM names no subscription.", "FROM", placeOf(table, text));
        }
        return new FromTarget(source, pattern, PatternKind.WILDCARD);
    }

    private FromTarget regexFrom(TableFunction fromItem, QueryText text) {
        Function function = fromItem.getFunction();
        List<String> name = new ArrayList<>(Arrays.asList(function.getName().split("\\.")));
        Source source = Source.DEFAULT;
        if (name.size() == 2 && SOURCE_BROKER.equalsIgnoreCase(name.getFirst())) {
            source = Source.BROKER;
            name.removeFirst();
        } else if (name.size() == 2 && SOURCE_INDEX.equalsIgnoreCase(name.getFirst())) {
            source = Source.INDEX;
            name.removeFirst();
        }
        List<Expression> arguments =
                function.getParameters() == null ? List.of() : new ArrayList<>(function.getParameters());
        if (name.size() != 1
                || !REGEX_FUNCTION.equalsIgnoreCase(name.getFirst())
                || arguments.size() != 1
                || !(arguments.getFirst() instanceof StringValue pattern)) {
            throw refuse(
                    NOT_IN_DIALECT,
                    "FROM takes a subscription name, a wildcard in double quotes, or regex('…') with one quoted expression.",
                    function.getName(),
                    placeOf(fromItem, text));
        }
        String expression = pattern.getNotExcapedValue();
        Range place = placeOf(pattern, text);
        if (expression.isEmpty() || expression.length() > MAX_REGEX_LENGTH) {
            throw refuse(
                    SYNTAX,
                    "The regular expression is "
                            + (expression.isEmpty() ? "empty" : "longer than " + MAX_REGEX_LENGTH + " characters")
                            + ".",
                    null,
                    place);
        }
        try {
            Pattern.compile(expression);
        } catch (PatternSyntaxException e) {
            throw refuse(SYNTAX, "The regular expression is not valid: " + e.getDescription() + ".", null, place);
        }
        return new FromTarget(source, expression, PatternKind.REGEX);
    }

    private static Range placeOf(net.sf.jsqlparser.parser.ASTNodeAccess node, QueryText text) {
        Range place = text.of(node);
        return place == null ? text.whole() : place;
    }

    // ---- select list and GROUP BY --------------------------------------

    /** What the select list and GROUP BY make of the query: messages, or counts per group. */
    private record Shape(QueryAst.Statement statement, List<Column> projection, List<Term> groupBy) {}

    private Shape parseShape(PlainSelect select, QueryText text) {
        List<SelectItem<?>> items = select.getSelectItems() == null ? List.of() : select.getSelectItems();
        boolean counts = false;
        List<Expression> others = new ArrayList<>();
        for (SelectItem<?> item : items) {
            Expression e = item.getExpression();
            if (e instanceof Function f && "count".equalsIgnoreCase(f.getName())) {
                if (!isCountStar(f) || counts) {
                    throw refuse(
                            MessageFilterParser.AGGREGATE_NOT_ALLOWED,
                            "The dialect counts only as COUNT(*), once, in the select list.",
                            f.getName(),
                            placeOf(e, text));
                }
                counts = true;
            } else if (e instanceof Function f
                    && ColumnCatalogue.AGGREGATE_FUNCTIONS.contains(f.getName().toLowerCase(Locale.ROOT))) {
                throw refuse(
                        MessageFilterParser.AGGREGATE_NOT_ALLOWED,
                        "'" + f.getName().toLowerCase(Locale.ROOT)
                                + "' is an aggregate. The dialect counts only as COUNT(*) with GROUP BY.",
                        f.getName(),
                        placeOf(e, text));
            } else {
                others.add(e);
            }
        }
        GroupByElement groupBy = select.getGroupBy();
        if (!counts) {
            if (groupBy != null) {
                Range place = text.word("GROUP");
                throw refuse(
                        NOT_IN_DIALECT,
                        "GROUP BY needs COUNT(*) in the select list: the dialect groups only to count.",
                        "GROUP BY",
                        place == null ? text.whole() : place);
            }
            return new Shape(QueryAst.Statement.MESSAGES, parseProjection(items), List.of());
        }
        return countShape(select, others, text);
    }

    private Shape countShape(PlainSelect select, List<Expression> others, QueryText text) {
        List<Term> selected = new ArrayList<>();
        List<Range> selectedPlaces = new ArrayList<>();
        for (Expression e : others) {
            if (e instanceof AllColumns) {
                throw refuse(
                        NOT_IN_DIALECT,
                        "* cannot be selected with COUNT(*). Select the columns to group by.",
                        "*",
                        placeOf(e, text));
            }
            selected.add(groupItem(e, text));
            selectedPlaces.add(placeOf(e, text));
        }
        List<Term> grouped = new ArrayList<>();
        Range lastGrouped = null;
        if (select.getGroupBy() != null) {
            for (Object element : select.getGroupBy().getGroupByExpressionList()) {
                Expression e = (Expression) element;
                grouped.add(groupItem(e, text));
                lastGrouped = placeOf(e, text);
            }
        }
        for (int i = 0; i < selected.size(); i++) {
            if (!grouped.contains(selected.get(i))) {
                throw groupByRequired(select, text, selected.get(i), selectedPlaces.get(i), lastGrouped);
            }
        }
        return new Shape(QueryAst.Statement.COUNT, List.of(), grouped);
    }

    /** A column of the select list that GROUP BY does not hold: the fix adds it, or adds the whole clause. */
    private SqlSyntaxException groupByRequired(
            PlainSelect select, QueryText text, Term missing, Range place, Range lastGrouped) {
        String name = text.slice(place);
        Edit edit;
        if (lastGrouped != null) {
            edit = new Edit(lastGrouped.to(), lastGrouped.to(), ", " + name);
        } else {
            Range anchor = select.getWhere() != null ? text.of(select.getWhere()) : text.of(select.getFromItem());
            int at = anchor == null ? text.whole().to() : anchor.to();
            edit = new Edit(at, at, " GROUP BY " + groupItems(select, text));
        }
        return refuse(
                GROUP_BY_REQUIRED,
                "COUNT(*) counts per group, so '" + name + "' must be in GROUP BY.",
                name,
                null,
                place,
                List.of(new Fix(
                        lastGrouped != null ? "Add " + name + " to GROUP BY" : "Group by " + groupItems(select, text),
                        List.of(edit))));
    }

    /** The select list's own items, as written, joined for a GROUP BY. */
    private String groupItems(PlainSelect select, QueryText text) {
        return select.getSelectItems().stream()
                .map(SelectItem::getExpression)
                .filter(e -> !(e instanceof Function f && "count".equalsIgnoreCase(f.getName())))
                .map(e -> text.slice(placeOf(e, text)))
                .collect(Collectors.joining(", "));
    }

    private static boolean isCountStar(Function f) {
        return f.isAllColumns()
                || (f.getParameters() != null
                        && f.getParameters().size() == 1
                        && f.getParameters().getFirst() instanceof AllColumns);
    }

    /** A column, {@code cluster}, {@code system}, {@code props.<name>} or {@code body->>'<path>'}: what a count groups by. */
    private Term groupItem(Expression e, QueryText text) {
        Term term;
        try {
            term = filter.term(e);
        } catch (FilterSyntaxException refused) {
            throw refusal(refused, text);
        }
        if (term instanceof Term.CaseFold || term instanceof Term.MatchRank) {
            throw refuse(
                    NOT_IN_DIALECT,
                    "A count groups by a column, props.<name> or body->>'path', not by a computed value.",
                    e.toString(),
                    placeOf(e, text));
        }
        return term;
    }

    /** An empty projection means {@code *} — every catalogue column the source has. */
    private List<Column> parseProjection(List<SelectItem<?>> items) {
        if (items.isEmpty()) {
            return List.of();
        }
        List<Column> columns = new ArrayList<>();
        for (SelectItem<?> item : items) {
            Expression e = item.getExpression();
            if (e instanceof AllColumns) {
                return List.of();
            }
            Term term = filter.term(e);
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

    /** A log record's key, partition and offset are columns of a topic's browse and tail, not of this console. */
    private static void rejectLogOnlyColumns(Predicate where, List<Order> orderBy, Shape shape, QueryText text) {
        List<Term> terms = new ArrayList<>(FilterAst.terms(where));
        orderBy.forEach(order -> terms.add(order.term()));
        terms.addAll(shape.groupBy());
        List<String> names = new ArrayList<>();
        terms.forEach(term -> {
            if (term instanceof Term.ColumnTerm(var column) && column.logOnly()) {
                names.add(column.sqlName());
            }
        });
        shape.projection().stream().filter(Column::logOnly).map(Column::sqlName).forEach(names::add);
        if (!names.isEmpty()) {
            Range place = text.word(names.getFirst());
            throw refuse(
                    NOT_IN_DIALECT,
                    "'" + names.getFirst() + "' is a column of a log's browse and follow, not of this console.",
                    names.getFirst(),
                    place == null ? text.whole() : place);
        }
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

    private Integer parseLimit(PlainSelect select, QueryText text) {
        if (select.getLimit() == null || select.getLimit().getRowCount() == null) {
            return null;
        }
        Expression rows = select.getLimit().getRowCount();
        if (rows instanceof LongValue lv) {
            long v = lv.getValue();
            if (v <= 0) {
                throw refuse(NOT_IN_DIALECT, "LIMIT must be positive.", Long.toString(v), placeOf(rows, text));
            }
            return (int) Math.min(v, Integer.MAX_VALUE);
        }
        throw refuse(NOT_IN_DIALECT, "LIMIT must be a whole number.", rows.toString(), placeOf(rows, text));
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
