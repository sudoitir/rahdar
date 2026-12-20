package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class PinnedTimeTest {

    private final SqlQueryParser parser = new SqlQueryParser();

    private static Duration reach(QueryAst ast) {
        var compare = (Predicate.Compare) ast.where();
        return ((Literal.RelativeTime) compare.value()).before();
    }

    @Test
    void aRelativeWindowReachesBackByTheTimeThatPassedSinceTheFirstRun() {
        QueryAst ast = parser.parse("SELECT * FROM q WHERE timestamp > now() - interval '1 hour'");
        Instant first = Instant.parse("2026-12-20T10:00:00Z");

        QueryAst again = PinnedTime.at(ast, first, first.plusSeconds(90));

        assertThat(reach(again)).isEqualTo(Duration.ofMinutes(61).plusSeconds(30));
    }

    @Test
    void aQueryWithoutARelativeTimeIsLeftAlone() {
        QueryAst ast = parser.parse("SELECT * FROM q WHERE priority = 4");
        Instant first = Instant.parse("2026-12-20T10:00:00Z");

        assertThat(PinnedTime.at(ast, first, first.plusSeconds(90)).where()).isEqualTo(ast.where());
    }

    private static final Instant FIRST = Instant.parse("2026-12-20T10:00:00Z");

    @Test
    void everyBranchOfAConditionIsShifted() {
        QueryAst ast = parser.parse("SELECT * FROM q WHERE (timestamp > now() - interval '1 hour' AND priority = 4)"
                + " OR NOT timestamp > now() - interval '2 hours'");

        QueryAst again = PinnedTime.at(ast, FIRST, FIRST.plusSeconds(60));

        var or = (Predicate.Or) again.where();
        var and = (Predicate.And) or.parts().get(0);
        var first = (Predicate.Compare) and.parts().get(0);
        assertThat(((Literal.RelativeTime) first.value()).before()).isEqualTo(Duration.ofMinutes(61));
        assertThat(and.parts().get(1))
                .isEqualTo(((Predicate.And) ((Predicate.Or) ast.where()).parts().get(0))
                        .parts()
                        .get(1));
        var not = (Predicate.Not) or.parts().get(1);
        var inner = (Predicate.Compare) not.inner();
        assertThat(((Literal.RelativeTime) inner.value()).before()).isEqualTo(Duration.ofMinutes(121));
    }

    @Test
    void aBetweenShiftsBothEnds() {
        QueryAst ast = parser.parse(
                "SELECT * FROM q WHERE timestamp BETWEEN now() - interval '2 hours' AND now() - interval '1 hour'");

        var between = (Predicate.Between)
                PinnedTime.at(ast, FIRST, FIRST.plusSeconds(30)).where();

        assertThat(((Literal.RelativeTime) between.low()).before())
                .isEqualTo(Duration.ofHours(2).plusSeconds(30));
        assertThat(((Literal.RelativeTime) between.high()).before())
                .isEqualTo(Duration.ofHours(1).plusSeconds(30));
    }

    @Test
    void anAbsoluteTimeDoesNotMove() {
        QueryAst ast = parser.parse("SELECT * FROM q WHERE timestamp > 1766224800000");

        assertThat(PinnedTime.at(ast, FIRST, FIRST.plusSeconds(90)).where()).isEqualTo(ast.where());
    }

    @Test
    void aSearchWithNoConditionOrNoTimePassedIsReturnedAsItIs() {
        QueryAst none = parser.parse("SELECT * FROM q");
        QueryAst relative = parser.parse("SELECT * FROM q WHERE timestamp > now() - interval '1 hour'");

        assertThat(PinnedTime.at(none, FIRST, FIRST.plusSeconds(90))).isSameAs(none);
        assertThat(PinnedTime.at(relative, FIRST, FIRST)).isSameAs(relative);
        assertThat(PinnedTime.at(relative, FIRST, FIRST.minusSeconds(5))).isSameAs(relative);
    }
}
