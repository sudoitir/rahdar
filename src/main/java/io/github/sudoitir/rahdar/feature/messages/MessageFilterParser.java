package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Operator;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.BooleanValue;
import net.sf.jsqlparser.expression.DoubleValue;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.IntervalExpression;
import net.sf.jsqlparser.expression.JsonExpression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.NotExpression;
import net.sf.jsqlparser.expression.SignedExpression;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.operators.arithmetic.Subtraction;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.Between;
import net.sf.jsqlparser.expression.operators.relational.ComparisonOperator;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.GreaterThan;
import net.sf.jsqlparser.expression.operators.relational.GreaterThanEquals;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.IsNullExpression;
import net.sf.jsqlparser.expression.operators.relational.LikeExpression;
import net.sf.jsqlparser.expression.operators.relational.MinorThan;
import net.sf.jsqlparser.expression.operators.relational.MinorThanEquals;
import net.sf.jsqlparser.expression.operators.relational.NotEqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import org.springframework.stereotype.Component;

/**
 * Parses the {@code WHERE} dialect of the SQL console and validates it (ADR-0058, ADR-0241). The same dialect filters
 * a log's browse and tail.
 *
 * <p>The validation is a <strong>tree walk that rejects by default</strong>: every node type not handled below is
 * refused, so a construct nobody thought about is a rejection rather than a surprise. The text is never inspected,
 * only the tree. The output is a {@link FilterAst}: catalogue columns, named properties and literals, and no
 * fragment of the operator's text.
 */
@Component
public class MessageFilterParser {

    /** What the parser is given in front of the condition, so its columns can be taken back to the operator's text. */
    private static final String PREFIX = "SELECT 1 FROM t WHERE ";

    private static final Pattern ENCOUNTERED =
            Pattern.compile("Encountered: <(\\w+)> / \"((?:[^\"\\\\]|\\\\.)*)\", at line 1, column (\\d+)");

    /** Stable mark codes a refusal carries (design 1.1 of the message-search change). */
    public static final String UNKNOWN_COLUMN = "UNKNOWN_COLUMN";

    public static final String UNKNOWN_FUNCTION = "UNKNOWN_FUNCTION";
    public static final String AGGREGATE_NOT_ALLOWED = "AGGREGATE_NOT_ALLOWED";
    public static final String NOT_IN_DIALECT = "NOT_IN_DIALECT";

    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.]*");

    /**
     * A bare condition, as typed in a filter field. A refusal names the offending keyword, operator or column and
     * where it is, one-based; at a literal it gives the position alone. It never repeats a literal's text: the
     * parser's own messages quote the statement, so they are read for the position and the token and never passed on.
     */
    public Predicate parseWhere(String where) {
        if (where == null || where.isBlank()) {
            throw new FilterSyntaxException("The filter is empty.");
        }
        if (hasSeparator(where)) {
            throw new FilterSyntaxException("A filter is one condition; ';' is not part of it.", ";");
        }
        PlainSelect select;
        try {
            select = parseSelect(where);
        } catch (JSQLParserException e) {
            throw syntaxError(e);
        }
        if (select.getWhere() == null) {
            throw new FilterSyntaxException("The filter is empty.");
        }
        if (select.getOrderByElements() != null
                || select.getLimit() != null
                || select.getOffset() != null
                || select.getFetch() != null
                || select.getGroupBy() != null
                || select.getHaving() != null) {
            throw new FilterSyntaxException(
                    "A filter is one condition: ORDER BY, LIMIT, GROUP BY and HAVING are not part of it.");
        }
        try {
            return predicate(select.getWhere());
        } catch (FilterSyntaxException e) {
            throw located(e, where);
        }
    }

    /** The condition inside a select, so that nothing after it is left unread and ignored. */
    private static PlainSelect parseSelect(String where) throws JSQLParserException {
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(PREFIX + where);
        } catch (RuntimeException e) {
            throw new JSQLParserException(e);
        }
        if (statement instanceof PlainSelect select) {
            return select;
        }
        throw new JSQLParserException("not a condition");
    }

    private static FilterSyntaxException syntaxError(JSQLParserException e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            Matcher found = message == null ? null : ENCOUNTERED.matcher(message);
            if (found != null && found.find()) {
                int position = Integer.parseInt(found.group(3)) - PREFIX.length();
                String kind = found.group(1);
                String text = found.group(2).replace("\\\\", "").replace("\\'", "'");
                if (kind.startsWith("K_")
                        || kind.startsWith("OP_")
                        || kind.startsWith("S_IDENT")
                        || kind.startsWith("S_QUOTED_IDENT")) {
                    return new FilterSyntaxException(
                            "The filter is not valid at position " + position + ": unexpected " + text + ".", text);
                }
                if (kind.equals("EOF")) {
                    return new FilterSyntaxException("The filter ends too soon, at position " + position + ".");
                }
                return new FilterSyntaxException(
                        "The filter is not valid at position " + position + ": unexpected literal.");
            }
        }
        return new FilterSyntaxException("The filter is not valid SQL.");
    }

    /** A refusal from the tree walk: the construct it names is an identifier, so say where in the filter it is. */
    private static FilterSyntaxException located(FilterSyntaxException e, String where) {
        String offending = e.offending();
        if (offending == null || !NAME.matcher(offending).matches()) {
            // What it holds may be a literal; the message says what is wrong and nothing the operator wrote in a
            // string.
            return e.reworded(e.getMessage(), null);
        }
        int position = locate(where, offending);
        String message = position > 0 ? e.getMessage() + " (position " + position + ")" : e.getMessage();
        return e.reworded(message, offending);
    }

    /** The one-based position of a word outside the filter's string literals, or -1. */
    static int locate(String text, String word) {
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted
                    && text.regionMatches(true, i, word, 0, word.length())
                    && (i == 0 || !isNameChar(text.charAt(i - 1)))
                    && (i + word.length() == text.length() || !isNameChar(text.charAt(i + word.length())))) {
                return i + 1;
            }
        }
        return -1;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.';
    }

    /** A semicolon outside a string literal. */
    private static boolean hasSeparator(String text) {
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == ';' && !quoted) {
                return true;
            }
        }
        return false;
    }

    /**
     * A filter for a partitioned log's browse or tail: the same dialect, limited to what a log record has (ADR-0241).
     * A column of a queue, a target or the index, and full-text {@code MATCH()}, are refused by name.
     */
    public Predicate parseLog(String where) {
        Predicate predicate = parseWhere(where);
        if (FilterAst.hasMatch(predicate)) {
            throw new FilterSyntaxException("MATCH() searches the message index, which a log's filter does not read.");
        }
        for (Term term : FilterAst.terms(predicate)) {
            requireOnLog(term);
        }
        return predicate;
    }

    private static void requireOnLog(Term term) {
        switch (term) {
            case Term.ColumnTerm(var column)
            when !column.onLog() ->
                throw new FilterSyntaxException(
                        "The column '" + column.sqlName() + "' is not on a log record. A log filter can use body,"
                                + " timestamp, size, messageId, key, partition, offset and props.<name>.",
                        column.sqlName());
            case Term.CaseFold fold -> requireOnLog(fold.inner());
            case Term.MatchRank _ -> throw new FilterSyntaxException("match_rank is not on a log record.");
            case Term.ColumnTerm _, Term.PropertyTerm _, Term.JsonTerm _ -> {
                // On a log record.
            }
        }
    }

    // ---- WHERE ---------------------------------------------------------

    public Predicate predicate(Expression e) {
        try {
            Predicate predicate = predicateOf(e);
            requireTargetForm(predicate);
            return predicate;
        } catch (FilterSyntaxException refused) {
            throw refused.at(e);
        }
    }

    /** {@code cluster} and {@code system} choose which clusters are read, so they compare only as a name or a list. */
    private static void requireTargetForm(Predicate predicate) {
        Term term =
                switch (predicate) {
                    case Predicate.Compare compare -> compare.term();
                    case Predicate.In in -> in.term();
                    case Predicate.Like like -> like.term();
                    case Predicate.Between between -> between.term();
                    case Predicate.IsNull isNull -> isNull.term();
                    default -> null;
                };
        // lower(cluster) and upper(system) would compare differently here and on the stored copy, so they are refused.
        Term bare = term;
        boolean folded = false;
        while (bare instanceof Term.CaseFold(var inner, var ignored)) {
            bare = inner;
            folded = true;
        }
        if (!(bare instanceof Term.ColumnTerm(var column)) || !ColumnCatalogue.isClusterLevel(column)) {
            return;
        }
        if (folded) {
            throw new FilterSyntaxException(
                            "'" + column.sqlName() + "' names compare exactly: lower() and upper() do not apply to it."
                                    + " Write the name as it is, as in " + column.sqlName() + " = 'name'.",
                            column.sqlName(),
                            column.sqlName())
                    .withCode(NOT_IN_DIALECT);
        }
        boolean named = predicate instanceof Predicate.Compare compare
                ? (compare.op() == Operator.EQ || compare.op() == Operator.NE) && compare.value() instanceof Literal.Str
                : predicate instanceof Predicate.In in && in.values().stream().allMatch(Literal.Str.class::isInstance);
        if (!named) {
            throw new FilterSyntaxException(
                            "'" + column.sqlName() + "' compares with =, <>, IN and NOT IN, to a quoted name.",
                            column.sqlName())
                    .withCode(NOT_IN_DIALECT);
        }
    }

    private Predicate predicateOf(Expression e) {
        return switch (e) {
            case AndExpression and ->
                new Predicate.And(List.of(predicate(and.getLeftExpression()), predicate(and.getRightExpression())));
            case OrExpression or ->
                new Predicate.Or(List.of(predicate(or.getLeftExpression()), predicate(or.getRightExpression())));
            case NotExpression not -> new Predicate.Not(predicate(not.getExpression()));
            case ParenthesedExpressionList<?> list -> parenthesised(list);
            case IsNullExpression isNull -> new Predicate.IsNull(term(isNull.getLeftExpression()), isNull.isNot());
            case LikeExpression like -> like(like);
            case InExpression in -> in(in);
            case Between between -> between(between);
            case ComparisonOperator cmp -> compare(cmp);
            case net.sf.jsqlparser.expression.operators.relational.FullTextSearch fts -> match(fts);
            default ->
                throw new FilterSyntaxException(
                                "That is not something the dialect can evaluate. Open the help for the operators it accepts.",
                                e.toString())
                        .withCode(NOT_IN_DIALECT);
        };
    }

    /**
     * {@code MATCH (body) AGAINST ('terms')} — full-text search over the stored body
     * (ADR-0063).
     *
     * <p>This spelling rather than {@code MATCH(body, 'terms')} for a measured reason:
     * {@code MATCH} is a reserved word in the SQL grammar this parser implements, and
     * the two-argument call cannot be parsed at all — it fails on the comma. The
     * {@code AGAINST} form is the grammar's own, so the dialect gains full-text search
     * without a fork of the parser or a pre-pass over the operator's text.
     */
    private Predicate match(net.sf.jsqlparser.expression.operators.relational.FullTextSearch fts) {
        List<net.sf.jsqlparser.schema.Column> columns =
                fts.getMatchColumns() == null ? List.of() : new ArrayList<>(fts.getMatchColumns());
        if (columns.size() != 1) {
            throw new FilterSyntaxException(
                    "MATCH searches one column: MATCH (body) AGAINST ('terms').", fts.toString());
        }
        Term target = columnTerm(columns.getFirst());
        if (!(target instanceof Term.ColumnTerm(var column)) || column != Column.BODY) {
            throw new FilterSyntaxException(
                    "MATCH searches the body column: MATCH (body) AGAINST ('terms').",
                    columns.getFirst().toString());
        }
        if (!(fts.getAgainstValue() instanceof StringValue terms)) {
            throw new FilterSyntaxException(
                    "MATCH's terms are a quoted string: MATCH (body) AGAINST ('order 4471').",
                    String.valueOf(fts.getAgainstValue()));
        }
        if (fts.getSearchModifier() != null) {
            throw new FilterSyntaxException(
                    "The dialect has no search modifiers; the terms themselves carry the syntax"
                            + " — quoted phrases, -exclusion and or.",
                    fts.getSearchModifier());
        }
        return new Predicate.Match(terms.getValue());
    }

    private Predicate parenthesised(ParenthesedExpressionList<?> list) {
        if (list.size() != 1) {
            throw new FilterSyntaxException("A parenthesised group must hold one condition.", list.toString());
        }
        return predicate(list.get(0));
    }

    private Predicate compare(ComparisonOperator cmp) {
        Operator op = operator(cmp);
        Expression left = cmp.getLeftExpression();
        Expression right = cmp.getRightExpression();
        // A literal on the left is the same predicate read backwards; normalising it
        // here means every consumer downstream only ever sees term-op-literal.
        if (isLiteral(left) && !isLiteral(right)) {
            return new Predicate.Compare(term(right), op.mirrored(), literal(left));
        }
        return new Predicate.Compare(term(left), op, literal(right));
    }

    private Operator operator(ComparisonOperator cmp) {
        return switch (cmp) {
            case EqualsTo _ -> Operator.EQ;
            case NotEqualsTo _ -> Operator.NE;
            case MinorThan _ -> Operator.LT;
            case MinorThanEquals _ -> Operator.LTE;
            case GreaterThan _ -> Operator.GT;
            case GreaterThanEquals _ -> Operator.GTE;
            default -> throw new FilterSyntaxException("Unsupported comparison.", cmp.getStringExpression());
        };
    }

    private Predicate like(LikeExpression like) {
        Literal pattern = literal(like.getRightExpression());
        if (!(pattern instanceof Literal.Str(var text))) {
            throw new FilterSyntaxException(
                    "LIKE takes a quoted pattern.", like.getRightExpression().toString());
        }
        Character escape = null;
        if (like.getEscape() != null) {
            String raw = unquoteString(like.getEscape().toString());
            if (raw.length() != 1) {
                throw new FilterSyntaxException("ESCAPE takes a single character.", raw);
            }
            escape = raw.charAt(0);
        }
        boolean caseInsensitive = like.getLikeKeyWord() == LikeExpression.KeyWord.ILIKE;
        return new Predicate.Like(term(like.getLeftExpression()), text, escape, like.isNot(), caseInsensitive);
    }

    private Predicate in(InExpression in) {
        Term term = term(in.getLeftExpression());
        Expression right = in.getRightExpression();
        List<Literal> values = new ArrayList<>();
        if (right instanceof ExpressionList<?> list) {
            for (Expression item : list) {
                values.add(literal(item));
            }
        } else {
            throw new FilterSyntaxException("IN takes a parenthesised list of literals.", String.valueOf(right));
        }
        if (values.isEmpty()) {
            throw new FilterSyntaxException("IN takes at least one value.", in.toString());
        }
        return new Predicate.In(term, List.copyOf(values), in.isNot());
    }

    private Predicate between(Between between) {
        return new Predicate.Between(
                term(between.getLeftExpression()),
                literal(between.getBetweenExpressionStart()),
                literal(between.getBetweenExpressionEnd()),
                between.isNot());
    }

    // ---- terms and literals --------------------------------------------

    public Term term(Expression e) {
        try {
            return termOf(e);
        } catch (FilterSyntaxException refused) {
            throw refused.at(e);
        }
    }

    private Term termOf(Expression e) {
        return switch (e) {
            case net.sf.jsqlparser.schema.Column column -> columnTerm(column);
            case JsonExpression json -> jsonTerm(json);
            case Function function -> caseFold(function);
            case ParenthesedExpressionList<?> list when list.size() == 1 -> term(list.getFirst());
            default ->
                throw new FilterSyntaxException(
                                "Not a column the dialect knows. Columns are listed in the console help.", e.toString())
                        .withCode(NOT_IN_DIALECT);
        };
    }

    private Term columnTerm(net.sf.jsqlparser.schema.Column column) {
        String table =
                column.getTable() == null ? null : unquote(column.getTable().getName());
        String name = unquote(column.getColumnName());
        // Not a catalogue column: match_rank is a property of the comparison a
        // MATCH() makes, so it exists only where one does and only in ORDER BY.
        if (table == null && "match_rank".equalsIgnoreCase(name)) {
            return new Term.MatchRank();
        }
        if (table != null && ColumnCatalogue.PROPERTY_PREFIX.equalsIgnoreCase(table)) {
            if (name.isBlank()) {
                throw new FilterSyntaxException("An application property needs a name, as props.<name>.", "props");
            }
            return new Term.PropertyTerm(name);
        }
        if (table != null) {
            throw new FilterSyntaxException(
                    "A column cannot be qualified. Application properties are addressed as props.<name>.",
                    table + "." + name);
        }
        return ColumnCatalogue.find(name).<Term>map(Term.ColumnTerm::new).orElseThrow(() -> unknownColumn(name));
    }

    private FilterSyntaxException unknownColumn(String name) {
        Optional<Column> near = ColumnCatalogue.suggest(name);
        return near.map(c -> new FilterSyntaxException(
                        "There is no column '" + name + "'. Did you mean '" + c.sqlName() + "'?", name, c.sqlName()))
                .orElseGet(() -> new FilterSyntaxException(
                        "There is no column '" + name
                                + "'. The console help lists every column; application properties are props.<name>.",
                        name))
                .withCode(UNKNOWN_COLUMN);
    }

    /** {@code body->>'orderId'} — a JSON path into the body. Only the body has one. */
    private Term jsonTerm(JsonExpression json) {
        Term base = term(json.getExpression());
        if (!(base instanceof Term.ColumnTerm(var column)) || column != Column.BODY) {
            throw new FilterSyntaxException("A JSON path can only be taken from the body column.", json.toString());
        }
        for (String operator : json.getOperators()) {
            if (!"->>".equals(operator)) {
                throw new FilterSyntaxException("A JSON path reads a value with ->>, which returns text.", operator);
            }
        }
        List<String> path = new ArrayList<>();
        json.getIdents().forEach(ident -> path.add(unquoteString(ident.toString())));
        if (path.isEmpty()) {
            throw new FilterSyntaxException("A JSON path needs a key, as body->>'name'.", json.toString());
        }
        return new Term.JsonTerm(String.join(".", path));
    }

    private Term caseFold(Function function) {
        String name = function.getName().toLowerCase(Locale.ROOT);
        if (ColumnCatalogue.AGGREGATE_FUNCTIONS.contains(name)) {
            throw new FilterSyntaxException(
                            "'" + name + "' is an aggregate. The dialect counts only as COUNT(*) in the select list,"
                                    + " with GROUP BY.",
                            name)
                    .withCode(AGGREGATE_NOT_ALLOWED);
        }
        if (!ColumnCatalogue.ALLOWED_FUNCTIONS.contains(name)) {
            String near = ColumnCatalogue.suggestFunction(name).orElse(null);
            throw new FilterSyntaxException(
                            "The dialect has no function '" + name + "'. It accepts "
                                    + String.join(", ", ColumnCatalogue.ALLOWED_FUNCTIONS) + "."
                                    + (near == null ? "" : " Did you mean '" + near + "'?"),
                            name,
                            near)
                    .withCode(UNKNOWN_FUNCTION);
        }
        if (!"lower".equals(name) && !"upper".equals(name)) {
            throw new FilterSyntaxException("'" + name + "' is not a value here.", name);
        }
        List<Expression> args = arguments(function);
        if (args.size() != 1) {
            throw new FilterSyntaxException(name + "() takes exactly one column.", function.toString());
        }
        return new Term.CaseFold(term(args.getFirst()), "upper".equals(name));
    }

    private List<Expression> arguments(Function function) {
        ExpressionList<?> params = function.getParameters();
        if (params == null) {
            return List.of();
        }
        return new ArrayList<>(params);
    }

    private boolean isLiteral(Expression e) {
        return e instanceof StringValue
                || e instanceof LongValue
                || e instanceof DoubleValue
                || e instanceof BooleanValue
                || e instanceof SignedExpression
                || e instanceof Subtraction
                || (e instanceof Function f && "now".equalsIgnoreCase(f.getName()));
    }

    private Literal literal(Expression e) {
        return switch (e) {
            // getValue() keeps SQL's doubled quotes; the AST holds the real string,
            // so the renderer escapes exactly once on the way back out.
            case StringValue s -> new Literal.Str(s.getNotExcapedValue());
            case LongValue l -> new Literal.Num((double) l.getValue(), true);
            case DoubleValue d -> new Literal.Num(d.getValue(), false);
            case BooleanValue b -> new Literal.Bool(b.getValue());
            case SignedExpression signed -> signedLiteral(signed);
            case ParenthesedExpressionList<?> list when list.size() == 1 -> literal(list.getFirst());
            case Function f -> nowLiteral(f);
            case Subtraction sub -> relativeTime(sub);
            default ->
                throw new FilterSyntaxException(
                        "Expected a literal value — a quoted string, a number, true/false, or now() minus an interval.",
                        e.toString());
        };
    }

    private Literal signedLiteral(SignedExpression signed) {
        Literal inner = literal(signed.getExpression());
        if (inner instanceof Literal.Num(var value, var integral) && signed.getSign() == '-') {
            return new Literal.Num(-value, integral);
        }
        if (signed.getSign() == '+') {
            return inner;
        }
        throw new FilterSyntaxException("A sign can only be applied to a number.", signed.toString());
    }

    private Literal nowLiteral(Function f) {
        if (!"now".equalsIgnoreCase(f.getName())) {
            throw new FilterSyntaxException(
                    "The dialect has no function '" + f.getName() + "' in a value position.", f.getName());
        }
        if (!arguments(f).isEmpty()) {
            throw new FilterSyntaxException("now() takes no arguments.", f.toString());
        }
        return new Literal.RelativeTime(Duration.ZERO);
    }

    /** {@code now() - interval '2 hours'}. */
    private Literal relativeTime(Subtraction sub) {
        if (!(sub.getLeftExpression() instanceof Function f) || !"now".equalsIgnoreCase(f.getName())) {
            throw new FilterSyntaxException(
                    "A relative time is written now() - interval '<n> <unit>'.", sub.toString());
        }
        if (!(sub.getRightExpression() instanceof IntervalExpression interval)) {
            throw new FilterSyntaxException(
                    "A relative time subtracts an interval, as now() - interval '2 hours'.", sub.toString());
        }
        return new Literal.RelativeTime(interval(interval));
    }

    private Duration interval(IntervalExpression interval) {
        String raw = unquoteString(String.valueOf(interval.getParameter())).trim();
        String[] parts = raw.split("\\s+");
        String amountText;
        String unit;
        if (parts.length == 2) {
            amountText = parts[0];
            unit = parts[1];
        } else if (parts.length == 1 && interval.getIntervalType() != null) {
            amountText = parts[0];
            unit = interval.getIntervalType();
        } else {
            throw new FilterSyntaxException("An interval is written as '<n> <unit>', e.g. '2 hours'.", raw);
        }
        long amount;
        try {
            amount = Long.parseLong(amountText);
        } catch (NumberFormatException _) {
            throw new FilterSyntaxException("An interval's amount must be a whole number.", amountText);
        }
        if (amount < 0) {
            throw new FilterSyntaxException("An interval cannot be negative.", raw);
        }
        String normalised = unit.toLowerCase(Locale.ROOT);
        if (normalised.endsWith("s")) {
            normalised = normalised.substring(0, normalised.length() - 1);
        }
        return switch (normalised) {
            case "second" -> Duration.ofSeconds(amount);
            case "minute" -> Duration.ofMinutes(amount);
            case "hour" -> Duration.ofHours(amount);
            case "day" -> Duration.ofDays(amount);
            case "week" -> Duration.ofDays(amount * 7);
            default ->
                throw new FilterSyntaxException("An interval's unit is second, minute, hour, day or week.", unit);
        };
    }

    private static String unquoteString(String s) {
        String t = s.trim();
        if (t.length() >= 2 && t.startsWith("'") && t.endsWith("'")) {
            return t.substring(1, t.length() - 1);
        }
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            return t.substring(1, t.length() - 1);
        }
        return t;
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "unparseable";
        }
        return s.lines().findFirst().orElse("unparseable").trim();
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
}
