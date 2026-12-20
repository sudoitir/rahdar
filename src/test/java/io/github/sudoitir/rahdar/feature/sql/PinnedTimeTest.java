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
}
