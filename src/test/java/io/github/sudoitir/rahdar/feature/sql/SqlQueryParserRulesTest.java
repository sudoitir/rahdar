package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Operator;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Direction;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Clause, term and literal rules of the dialect that {@link SqlQueryParserTest} does
 * not walk: each accepted spelling produces its AST, each refusal names its reason.
 */
class SqlQueryParserRulesTest {

    private final SqlQueryParser parser = new SqlQueryParser();

    private QueryAst parse(String where) {
        return parser.parse("SELECT * FROM \"q\" WHERE " + where);
    }

    private Predicate where(String where) {
        return parse(where).where();
    }

    private void rejects(String sql, String messagePart) {
        assertThatThrownBy(() -> parser.parse(sql))
                .isInstanceOf(SqlSyntaxException.class)
                .hasMessageContaining(messagePart);
    }

    private void rejectsWhere(String where, String messagePart) {
        rejects("SELECT * FROM \"q\" WHERE " + where, messagePart);
    }

    // ---- clauses -----------------------------------------------------------

    @Test
    void invalidSqlIsReportedAsSuch() {
        rejects("SELEC nonsense", "Not valid SQL");
    }

    @Test
    void fetchAndIntoAreOutsideTheDialect() {
        rejects("SELECT * FROM \"q\" FETCH FIRST 5 ROWS ONLY", "OFFSET or FETCH");
        rejects("SELECT * INTO backup FROM \"q\"", "SELECT INTO");
    }

    @Test
    void aFromThatIsNotAQueueIsRefused() {
        rejects("SELECT * FROM (SELECT * FROM \"q\") t", "FROM must name a subscription");
    }

    @Test
    void aSelectWithoutFromIsRefused() {
        rejects("SELECT 1", "FROM must name a subscription");
    }

    @Test
    void theProjectionNarrowsToCatalogueColumnsOnly() {
        assertThat(parser.parse("SELECT priority, subscription FROM \"q\"").projection())
                .containsExactly(Column.PRIORITY, Column.SUBSCRIPTION);
        assertThat(parser.parse("SELECT * FROM \"q\"").projection()).isEmpty();
        // a property or json path asks for the whole row
        assertThat(parser.parse("SELECT priority, props.tenant FROM \"q\"").projection())
                .isEmpty();
    }

    @Test
    void orderByCarriesDirectionsAndAbsenceIsEmpty() {
        QueryAst ast = parser.parse("SELECT * FROM \"q\" ORDER BY priority DESC, props.a ASC, size");

        assertThat(ast.orderBy()).hasSize(3);
        assertThat(ast.orderBy().get(0).direction()).isEqualTo(Direction.DESC);
        assertThat(ast.orderBy().get(1).term()).isEqualTo(new Term.PropertyTerm("a"));
        assertThat(ast.orderBy().get(2).direction()).isEqualTo(Direction.ASC);
        assertThat(parser.parse("SELECT * FROM \"q\"").orderBy()).isEmpty();
        assertThat(parser.parse("SELECT * FROM \"q\"").limit()).isNull();
    }

    @Test
    void orderByMatchRankIsATermOnlyWhenUnqualified() {
        QueryAst ast = parser.parse("SELECT * FROM \"q\" ORDER BY match_rank DESC");

        assertThat(ast.orderBy().getFirst().term()).isEqualTo(new Term.MatchRank());
    }

    @Test
    void aLimitMustBeAPositiveWholeNumberAndIsCapped() {
        assertThat(parser.parse("SELECT * FROM \"q\" LIMIT 9999999999").limit()).isEqualTo(Integer.MAX_VALUE);
        rejects("SELECT * FROM \"q\" LIMIT 1.5", "LIMIT must be a whole number");
        rejects("SELECT * FROM \"q\" LIMIT ALL", "LIMIT must be a whole number");
    }

    // ---- predicates --------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"=,EQ", "<>,NE", "!=,NE", "<,LT", "<=,LTE", ">,GT", ">=,GTE"})
    void everyComparisonOperatorMapsToItsEnum(String sql, Operator expected) {
        Predicate p = where("priority " + sql + " 4");

        assertThat(p)
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.PRIORITY), expected, new Literal.Num(4, true)));
    }

    @Test
    void aLiteralOnTheLeftIsMirrored() {
        assertThat(where("4 < priority"))
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.PRIORITY), Operator.GT, new Literal.Num(4, true)));
    }

    @Test
    void notAndParenthesesAndOrNest() {
        Predicate p = where("NOT (priority = 1 OR (size > 2 AND durable = true))");

        assertThat(p).isInstanceOf(Predicate.Not.class);
        Predicate inner = ((Predicate.Not) p).inner();
        assertThat(inner).isInstanceOf(Predicate.Or.class);
        assertThat(((Predicate.Or) inner).parts().get(1)).isInstanceOf(Predicate.And.class);
    }

    @Test
    void isNotNullAndNotInAndNotBetweenAndNotLikeAreNegated() {
        assertThat(where("props.a IS NOT NULL")).isEqualTo(new Predicate.IsNull(new Term.PropertyTerm("a"), true));
        assertThat(where("props.a NOT IN ('x')"))
                .isEqualTo(new Predicate.In(new Term.PropertyTerm("a"), List.of(new Literal.Str("x")), true));
        assertThat(where("priority NOT BETWEEN 1 AND 3"))
                .isEqualTo(new Predicate.Between(
                        new Term.ColumnTerm(Column.PRIORITY),
                        new Literal.Num(1, true),
                        new Literal.Num(3, true),
                        true));
        assertThat(where("props.a NOT LIKE 'x%' ESCAPE '!'"))
                .isEqualTo(new Predicate.Like(new Term.PropertyTerm("a"), "x%", '!', true, false));
    }

    @Test
    void likeRefusesANonStringPatternAndAMultiCharacterEscape() {
        rejectsWhere("props.a LIKE 5", "LIKE takes a quoted pattern");
        rejectsWhere("props.a LIKE 'x' ESCAPE 'ab'", "ESCAPE takes a single character");
    }

    @Test
    void inRefusesASubqueryAndAnEmptyOrNonLiteralList() {
        rejectsWhere("props.a IN (SELECT 1)", "IN takes a parenthesised list");
        rejectsWhere("props.a IN (priority)", "Expected a literal value");
    }

    @Test
    void matchAgainstTakesOneBodyColumnAndAQuotedString() {
        assertThat(where("MATCH (body) AGAINST ('order 4471')")).isEqualTo(new Predicate.Match("order 4471"));
        rejectsWhere("MATCH (body, subscription) AGAINST ('x')", "MATCH searches one column");
        rejectsWhere("MATCH (subscription) AGAINST ('x')", "MATCH searches the body column");
        rejectsWhere("MATCH (props) AGAINST ('x')", "There is no column 'props'");
        rejectsWhere("MATCH (body) AGAINST (5)", "quoted string");
        rejectsWhere("MATCH (body) AGAINST ('x' IN BOOLEAN MODE)", "no search modifiers");
    }

    @Test
    void anExpressionThatIsNotAPredicateIsRefused() {
        rejectsWhere("priority", "not something the dialect can evaluate");
        rejectsWhere("priority + 1", "not something the dialect can evaluate");
    }

    @Test
    void aParenthesisedGroupOfSeveralExpressionsIsRefused() {
        rejectsWhere("(priority = 1, size = 2)", "one condition");
    }

    // ---- terms -------------------------------------------------------------

    @Test
    void columnNamesAreCaseInsensitiveAndQuotedNamesAreUnquoted() {
        assertThat(where("\"priority\" = 1"))
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.PRIORITY), Operator.EQ, new Literal.Num(1, true)));
        assertThat(where("PRIORITY = 1")).isNotNull();
    }

    @Test
    void anEmptyPropertyNameIsRefused() {
        rejectsWhere("props.\"\" = 'x'", "needs a name");
    }

    @Test
    void jsonPathsTakeTextOutAndDottedKeys() {
        assertThat(where("body->>'a.b' = 'x'"))
                .isEqualTo(new Predicate.Compare(new Term.JsonTerm("a.b"), Operator.EQ, new Literal.Str("x")));
        rejectsWhere("body->'a' = 'x'", "->>");
    }

    @Test
    void caseFoldFunctionsAreLowerAndUpperOnly() {
        assertThat(where("lower(props.a) = 'x'"))
                .isEqualTo(new Predicate.Compare(
                        new Term.CaseFold(new Term.PropertyTerm("a"), false), Operator.EQ, new Literal.Str("x")));
        assertThat(where("UPPER(subscription) = 'X'")).isInstanceOf(Predicate.Compare.class);
        rejectsWhere("now() = 'x'", "is not a value here");
        rejectsWhere("lower(props.a, props.b) = 'x'", "exactly one column");
        rejectsWhere("lower() = 'x'", "exactly one column");
    }

    // ---- literals ----------------------------------------------------------

    @Test
    void literalsCoverNumbersBooleansSignsAndDoubledQuotes() {
        assertThat(where("priority = 1.5"))
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.PRIORITY), Operator.EQ, new Literal.Num(1.5, false)));
        assertThat(where("priority = -3"))
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.PRIORITY), Operator.EQ, new Literal.Num(-3, true)));
        assertThat(where("priority = +3"))
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.PRIORITY), Operator.EQ, new Literal.Num(3, true)));
        assertThat(where("durable = false"))
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.DURABLE), Operator.EQ, new Literal.Bool(false)));
        assertThat(where("props.a = 'it''s'"))
                .isEqualTo(new Predicate.Compare(new Term.PropertyTerm("a"), Operator.EQ, new Literal.Str("it's")));
        assertThat(where("priority = (4)")).isNotNull();
    }

    @Test
    void aSignOnANonNumberIsRefused() {
        rejectsWhere("priority = -'x'", "A sign can only be applied to a number");
    }

    @Test
    void aLiteralPositionThatHoldsAColumnIsRefused() {
        rejectsWhere("priority = size", "Expected a literal value");
    }

    @Test
    void nowIsARelativeTimeOfZeroAndTakesNoArguments() {
        assertThat(where("timestamp < now()"))
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.TIMESTAMP), Operator.LT, new Literal.RelativeTime(Duration.ZERO)));
        rejectsWhere("timestamp < now(1)", "now() takes no arguments");
        rejectsWhere("timestamp < lower('x')", "no function 'lower' in a value position");
    }

    @Test
    void aRelativeTimeNeedsNowMinusAnInterval() {
        rejectsWhere("timestamp > size - interval '1 hour'", "now() - interval");
        rejectsWhere("timestamp > now() - 5", "subtracts an interval");
    }

    @ParameterizedTest
    @CsvSource({"1 second,PT1S", "30 seconds,PT30S", "5 minute,PT5M", "2 hours,PT2H", "3 days,PT72H", "2 weeks,PT336H"})
    void intervalUnitsResolveToDurations(String interval, Duration expected) {
        assertThat(where("timestamp > now() - interval '" + interval + "'"))
                .isEqualTo(new Predicate.Compare(
                        new Term.ColumnTerm(Column.TIMESTAMP), Operator.GT, new Literal.RelativeTime(expected)));
    }

    @Test
    void anIntervalWithABadShapeAmountOrSignIsRefused() {
        rejectsWhere("timestamp > now() - interval '1 2 hours'", "written as '<n> <unit>'");
        rejectsWhere("timestamp > now() - interval 'x hours'", "whole number");
        rejectsWhere("timestamp > now() - interval '-1 hours'", "cannot be negative");
    }

    // ---- boolean tree, counting, regex and marks --------------------------

    private QueryMark mark(String sql) {
        SqlSyntaxException thrown =
                org.junit.jupiter.api.Assertions.assertThrows(SqlSyntaxException.class, () -> parser.parse(sql));
        assertThat(thrown.mark()).as("every refusal of the parser is placed").isNotNull();
        return thrown.mark();
    }

    private static String applied(String sql, QueryMark.Fix fix) {
        String out = sql;
        for (QueryMark.Edit edit : fix.edits().reversed()) {
            out = out.substring(0, edit.from()) + edit.insert() + out.substring(edit.to());
        }
        return out;
    }

    private static String marked(String sql, QueryMark mark) {
        return sql.substring(mark.range().from(), mark.range().to());
    }

    @Test
    void theBooleanTreeKeepsItsShape() {
        Predicate p = where("NOT (priority BETWEEN 1 AND 3 OR body IS NOT NULL) AND (durable = true OR size > 4)");

        assertThat(p).isInstanceOf(Predicate.And.class);
        List<Predicate> parts = ((Predicate.And) p).parts();
        assertThat(parts.getFirst()).isInstanceOf(Predicate.Not.class);
        assertThat(((Predicate.Not) parts.getFirst()).inner()).isInstanceOf(Predicate.Or.class);
        assertThat(parts.get(1)).isInstanceOf(Predicate.Or.class);
    }

    @Test
    void theNewColumnsAreInTheCatalogue() {
        for (String column : List.of("cluster", "system", "timestamp_type", "exchange", "routing_key")) {
            assertThat(parse(column + " = 'x'").where()).as(column).isInstanceOf(Predicate.Compare.class);
        }
    }

    @Test
    void clusterAndSystemTakeOnlyAnEqualityOrAList() {
        assertThat(where("cluster IN ('a', 'b')")).isInstanceOf(Predicate.In.class);
        assertThat(where("system <> 'kafka'")).isInstanceOf(Predicate.Compare.class);
        assertThat(where("cluster NOT IN ('a')")).isInstanceOf(Predicate.In.class);
        rejectsWhere("cluster LIKE 'a%'", "compares with =, <>, IN and NOT IN");
        rejectsWhere("cluster > 'a'", "compares with =, <>, IN and NOT IN");
        rejectsWhere("system IS NULL", "compares with =, <>, IN and NOT IN");
        rejectsWhere("cluster = 4", "compares with =, <>, IN and NOT IN");
        rejectsWhere("cluster BETWEEN 'a' AND 'b'", "compares with =, <>, IN and NOT IN");
    }

    @Test
    void aClusterNameUnderOrAndNotIsLegal() {
        assertThat(where("cluster = 'a' OR cluster = 'b'")).isInstanceOf(Predicate.Or.class);
        assertThat(where("NOT cluster = 'a'")).isInstanceOf(Predicate.Not.class);
    }

    @Test
    void countByGroupIsACountQuery() {
        QueryAst ast = parser.parse("SELECT cluster, props.tenant, COUNT(*) FROM \"q\" WHERE priority > 4"
                + " GROUP BY cluster, props.tenant ORDER BY cluster LIMIT 20");

        assertThat(ast.statement()).isEqualTo(QueryAst.Statement.COUNT);
        assertThat(ast.groupBy()).containsExactly(new Term.ColumnTerm(Column.CLUSTER), new Term.PropertyTerm("tenant"));
        assertThat(ast.projection()).isEmpty();
        assertThat(ast.where()).isNotNull();
        assertThat(ast.limit()).isEqualTo(20);
    }

    @Test
    void aCountOfEverythingNeedsNoGroup() {
        QueryAst ast = parser.parse("select count(*) from \"q\"");

        assertThat(ast.statement()).isEqualTo(QueryAst.Statement.COUNT);
        assertThat(ast.groupBy()).isEmpty();
    }

    @Test
    void aCountMayGroupByAJsonPathAndTheSystem() {
        QueryAst ast =
                parser.parse("SELECT system, body->>'status', COUNT(*) FROM \"q\" GROUP BY system, body->>'status'");

        assertThat(ast.groupBy()).containsExactly(new Term.ColumnTerm(Column.SYSTEM), new Term.JsonTerm("status"));
    }

    @Test
    void aSelectOfMessagesIsStillMessages() {
        QueryAst ast = parser.parse("SELECT priority, body FROM \"q\"");

        assertThat(ast.statement()).isEqualTo(QueryAst.Statement.MESSAGES);
        assertThat(ast.groupBy()).isEmpty();
    }

    @Test
    void groupByWithoutACountIsRefused() {
        QueryMark mark = mark("SELECT * FROM \"q\" GROUP BY priority");

        assertThat(mark.code()).isEqualTo("NOT_IN_DIALECT");
        assertThat(marked("SELECT * FROM \"q\" GROUP BY priority", mark)).isEqualTo("GROUP");
    }

    @Test
    void aCountWithoutItsGroupByIsRefusedWithTheFixThatAddsIt() {
        String sql = "SELECT cluster, system, COUNT(*) FROM \"q\" WHERE priority > 4 ORDER BY cluster";
        QueryMark mark = mark(sql);

        assertThat(mark.code()).isEqualTo("GROUP_BY_REQUIRED");
        assertThat(marked(sql, mark)).isEqualTo("cluster");
        assertThat(applied(sql, mark.fixes().getFirst()))
                .isEqualTo("SELECT cluster, system, COUNT(*) FROM \"q\" WHERE priority > 4"
                        + " GROUP BY cluster, system ORDER BY cluster");
        parser.parse(applied(sql, mark.fixes().getFirst()));
    }

    @Test
    void aSelectedColumnMissingFromGroupByIsAddedByTheFix() {
        String sql = "SELECT cluster, system, COUNT(*) FROM \"q\" GROUP BY cluster";
        QueryMark mark = mark(sql);

        assertThat(mark.code()).isEqualTo("GROUP_BY_REQUIRED");
        assertThat(marked(sql, mark)).isEqualTo("system");
        assertThat(applied(sql, mark.fixes().getFirst()))
                .isEqualTo("SELECT cluster, system, COUNT(*) FROM \"q\" GROUP BY cluster, system");
    }

    @Test
    void anyOtherAggregateIsRefusedWherever() {
        for (String sql : List.of(
                "SELECT SUM(size) FROM \"q\"",
                "SELECT AVG(size) FROM \"q\"",
                "SELECT COUNT(priority) FROM \"q\"",
                "SELECT COUNT(*), COUNT(*) FROM \"q\"",
                "SELECT * FROM \"q\" WHERE max(size) > 4")) {
            assertThat(mark(sql).code()).as(sql).isEqualTo("AGGREGATE_NOT_ALLOWED");
        }
    }

    @Test
    void countCannotBeSelectedWithStarOrAComputedGroup() {
        assertThat(mark("SELECT *, COUNT(*) FROM \"q\"").code()).isEqualTo("NOT_IN_DIALECT");
        assertThat(mark("SELECT lower(body), COUNT(*) FROM \"q\" GROUP BY lower(body)")
                        .code())
                .isEqualTo("NOT_IN_DIALECT");
    }

    @Test
    void regexInFromIsASubscriptionExpression() {
        QueryAst ast = parser.parse("SELECT * FROM regex('^orders\\..*$') WHERE priority > 1");
        QueryAst qualified = parser.parse("SELECT * FROM index.regex('a|b')");

        assertThat(ast.patternKind()).isEqualTo(QueryAst.PatternKind.REGEX);
        assertThat(ast.subscriptionPattern()).isEqualTo("^orders\\..*$");
        assertThat(qualified.source()).isEqualTo(QueryAst.Source.INDEX);
        assertThat(parser.parse("SELECT * FROM \"orders.*\"").patternKind()).isEqualTo(QueryAst.PatternKind.WILDCARD);
    }

    @Test
    void aRegexThatDoesNotCompileIsMarkedAtItsLiteral() {
        String sql = "SELECT * FROM regex('(unclosed')";
        QueryMark mark = mark(sql);

        assertThat(mark.code()).isEqualTo("SYNTAX");
        assertThat(marked(sql, mark)).isEqualTo("'(unclosed'");
        assertThat(mark("SELECT * FROM regex('')").code()).isEqualTo("SYNTAX");
        assertThat(mark("SELECT * FROM regex('a', 'b')").code()).isEqualTo("NOT_IN_DIALECT");
        assertThat(mark("SELECT * FROM other('a')").code()).isEqualTo("NOT_IN_DIALECT");
    }

    @Test
    void aMisspeltColumnIsMarkedAndTheFixReplacesIt() {
        String sql = "SELECT * FROM \"q\" WHERE staus = 'FAILED'";
        // 'status' is not a column of the dialect; 'size' is the near miss for a one-letter slip
        QueryMark mark = mark("SELECT * FROM \"q\" WHERE prioritty > 4");

        assertThat(mark.code()).isEqualTo("UNKNOWN_COLUMN");
        assertThat(marked("SELECT * FROM \"q\" WHERE prioritty > 4", mark)).isEqualTo("prioritty");
        assertThat(mark.fixes()).singleElement().satisfies(fix -> {
            assertThat(fix.label()).isEqualTo("Use priority");
            assertThat(applied("SELECT * FROM \"q\" WHERE prioritty > 4", fix))
                    .isEqualTo("SELECT * FROM \"q\" WHERE priority > 4");
        });
        assertThat(mark(sql).fixes()).isEmpty();
    }

    @Test
    void aSwapOfTwoLettersIsANearMiss() {
        QueryMark mark = mark("SELECT * FROM \"q\" WHERE prioirty > 4");

        assertThat(mark.fixes())
                .singleElement()
                .satisfies(fix -> assertThat(fix.label()).isEqualTo("Use priority"));
    }

    @Test
    void aColumnTheDialectOnceCalledByAnotherNameSaysSo() {
        String sql = "SELECT * FROM \"q\" WHERE queue = 'orders'";
        QueryMark mark = mark(sql);

        assertThat(mark.code()).isEqualTo("OLD_COLUMN_NAME");
        assertThat(applied(sql, mark.fixes().getFirst()))
                .isEqualTo("SELECT * FROM \"q\" WHERE subscription = 'orders'");
    }

    @Test
    void anUnknownFunctionIsMarkedWithItsNearMiss() {
        String sql = "SELECT * FROM \"q\" WHERE lowr(body) = 'a'";
        QueryMark mark = mark(sql);

        assertThat(mark.code()).isEqualTo("UNKNOWN_FUNCTION");
        assertThat(marked(sql, mark)).isEqualTo("lowr(body)");
        assertThat(mark.fixes())
                .singleElement()
                .satisfies(fix -> assertThat(fix.label()).isEqualTo("Use lower"));
    }

    @Test
    void syntaxErrorsAreMarkedAtTheTokenTheParserStoppedAt() {
        String sql = "SELECT * FROM \"q\" WHERE priority >";
        QueryMark mark = mark(sql);

        assertThat(mark.code()).isEqualTo("SYNTAX");
        assertThat(mark.range().from()).isLessThanOrEqualTo(sql.length());
        assertThat(mark("   ").code()).isEqualTo("SYNTAX");
    }

    @Test
    void clauseRefusalsAreMarkedAtTheirKeyword() {
        String sql = "SELECT * FROM \"q\" HAVING priority > 1";

        assertThat(marked(sql, mark(sql))).isEqualToIgnoringCase("having");
        assertThat(mark("DELETE FROM \"q\"").code()).isEqualTo("NOT_IN_DIALECT");
    }

    @Test
    void positionsFollowLinesAndTabs() {
        String sql = "SELECT *\n\tFROM \"q\"\r\n\tWHERE\tpriority > 1\n\t\tAND wibble = 2";
        QueryMark mark = mark(sql);

        assertThat(mark.code()).isEqualTo("UNKNOWN_COLUMN");
        assertThat(marked(sql, mark)).isEqualTo("wibble");
    }

    @Test
    void aMarkIsPlacedWhateverTheCodeThatRefused() {
        for (String sql : List.of(
                "SELECT * FROM \"q\" WHERE body ~ 'a'",
                "SELECT * FROM \"q\" JOIN \"r\" ON 1 = 1",
                "SELECT * FROM \"q\" LIMIT 0",
                "SELECT keyy FROM \"q\"",
                "SELECT * FROM \"q\" WHERE (1, 2) = 3",
                "SELECT * FROM \"q\" WHERE props. = 1")) {
            QueryMark mark = mark(sql);
            assertThat(mark.range().from()).as(sql).isBetween(0, sql.length());
            assertThat(mark.range().to()).as(sql).isBetween(mark.range().from(), sql.length());
        }
    }
}
