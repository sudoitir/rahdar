package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Operator;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import org.junit.jupiter.api.Test;

class MessageFilterParserTest {

    private final MessageFilterParser parser = new MessageFilterParser();

    @Test
    void aBareConditionParsesToThePredicateAst() {
        Predicate where = parser.parseWhere("props.tenant = 'eu' AND size > 10");

        assertThat(where).isInstanceOf(Predicate.And.class);
        Predicate.And and = (Predicate.And) where;
        assertThat(and.parts().get(0))
                .isEqualTo(new Predicate.Compare(new Term.PropertyTerm("tenant"), Operator.EQ, new Literal.Str("eu")));
    }

    @Test
    void anUnknownColumnIsRefusedWithASuggestion() {
        assertThatThrownBy(() -> parser.parseWhere("sizee > 10"))
                .isInstanceOf(FilterSyntaxException.class)
                .satisfies(e ->
                        assertThat(((FilterSyntaxException) e).suggestion()).isEqualTo("size"));
    }

    @Test
    void aSyntaxErrorNeverEchoesALiteral() {
        assertThatThrownBy(() -> parser.parseWhere("props.card = 'tok-4111-secret' AND AND"))
                .isInstanceOf(FilterSyntaxException.class)
                .satisfies(e -> {
                    FilterSyntaxException syntax = (FilterSyntaxException) e;
                    assertThat(syntax.getMessage()).doesNotContain("tok-4111-secret");
                    assertThat(String.valueOf(syntax.offending())).doesNotContain("tok-4111-secret");
                });
    }

    @Test
    void foldingTheCaseOfAClusterOrSystemNameIsRefusedWithTheFix() {
        for (String where : new String[] {"lower(cluster) = 'prod'", "upper(system) IN ('KAFKA')"}) {
            assertThatThrownBy(() -> parser.parseWhere(where))
                    .isInstanceOf(FilterSyntaxException.class)
                    .satisfies(e -> {
                        FilterSyntaxException syntax = (FilterSyntaxException) e;
                        assertThat(syntax.getMessage())
                                .contains("compare exactly")
                                .contains("= 'name'");
                        assertThat(syntax.code()).isEqualTo("NOT_IN_DIALECT");
                    });
        }
    }

    @Test
    void aBlankFilterIsRefused() {
        assertThatThrownBy(() -> parser.parseWhere("  ")).isInstanceOf(FilterSyntaxException.class);
    }

    @Test
    void aLogFilterMayUseKeyPartitionOffsetBodyAndProperties() {
        assertThat(parser.parseLog("key LIKE 'eu-%' AND partition = 2 AND offset >= 10 AND props.tenant = 'a'"))
                .isNotNull();
        assertThat(parser.parseLog("body->>'order' = '7' OR size > 100 OR messageId = '4'"))
                .isNotNull();
    }

    @Test
    void aLogFilterRefusesWhatALogDoesNotHave() {
        for (String filter : new String[] {
            "subscription = 'a'", "node = 'n'", "priority > 3", "observedAt > now()", "MATCH (body) AGAINST ('x')"
        }) {
            assertThatThrownBy(() -> parser.parseLog(filter)).as(filter).isInstanceOf(FilterSyntaxException.class);
        }
    }

    @Test
    void theLogOnlyColumnsAreMarked() {
        assertThat(ColumnCatalogue.find("key").orElseThrow().logOnly()).isTrue();
        assertThat(ColumnCatalogue.find("partition").orElseThrow().logOnly()).isTrue();
        assertThat(ColumnCatalogue.find("offset").orElseThrow().logOnly()).isTrue();
        assertThat(ColumnCatalogue.find("size").orElseThrow().logOnly()).isFalse();
    }

    @Test
    void aSyntaxErrorNamesAKeywordAndItsPosition() {
        assertThatThrownBy(() -> parser.parseWhere("size > 1 AND AND"))
                .isInstanceOf(FilterSyntaxException.class)
                .hasMessageContaining("AND")
                .hasMessageContaining("position 14");
    }

    @Test
    void aSyntaxErrorAtALiteralGivesOnlyThePosition() {
        assertThatThrownBy(() -> parser.parseWhere("size > 'abc' 'tok-secret'"))
                .isInstanceOf(FilterSyntaxException.class)
                .hasMessageContaining("literal")
                .hasMessageContaining("position 14")
                .hasMessageNotContaining("tok-secret")
                .satisfies(
                        e -> assertThat(((FilterSyntaxException) e).offending()).isNull());
        assertThatThrownBy(() -> parser.parseWhere("size > 12 345"))
                .isInstanceOf(FilterSyntaxException.class)
                .hasMessageContaining("position 11")
                .hasMessageNotContaining("345");
    }

    @Test
    void anUnknownColumnIsNamedWithItsPosition() {
        assertThatThrownBy(() -> parser.parseWhere("size > 1 AND sizee > 10"))
                .isInstanceOf(FilterSyntaxException.class)
                .hasMessageContaining("sizee")
                .hasMessageContaining("position 14");
    }

    @Test
    void whatIsNotASingleConditionIsRefused() {
        for (String filter : new String[] {"size > 1; DROP TABLE x", "size > 1 ORDER BY key", "size > 1 LIMIT 3"}) {
            assertThatThrownBy(() -> parser.parseWhere(filter)).as(filter).isInstanceOf(FilterSyntaxException.class);
        }
    }

    @Test
    void aSemicolonInsideAStringIsNotASeparator() {
        assertThat(parser.parseWhere("body = 'a;b'")).isNotNull();
    }
}
