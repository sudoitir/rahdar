package io.github.sudoitir.rahdar.feature.sql.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.CostRefusedException;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan;
import io.github.sudoitir.rahdar.feature.sql.GovernanceRefusedException;
import io.github.sudoitir.rahdar.feature.sql.InvalidCursorException;
import io.github.sudoitir.rahdar.feature.sql.InvalidSearchException;
import io.github.sudoitir.rahdar.feature.sql.QueryMark;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Edit;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Fix;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Severity;
import io.github.sudoitir.rahdar.feature.sql.SqlProblems;
import io.github.sudoitir.rahdar.feature.sql.SqlSyntaxException;
import io.github.sudoitir.rahdar.feature.sql.TailTooWideException;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.FixView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.MarkView;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * Every refusal a search can end in has one problem shape, shared by the JSON API and the stream's {@code error}
 * frame: the type the console switches on, and the positions and fixes the editor puts on the query text.
 */
class SqlProblemAdviceTest {

    private final SqlProblemAdvice advice = new SqlProblemAdvice(new SqlViewMapper());

    private static final QueryMark MARK = new QueryMark(
            Severity.ERROR,
            "UNKNOWN_COLUMN",
            "No column called statu.",
            new Range(14, 18),
            List.of(new Fix("Use status", List.of(new Edit(14, 18, "status")))));

    @SuppressWarnings("unchecked")
    private static List<MarkView> marks(ProblemDetail problem) {
        return (List<MarkView>) problem.getProperties().get("marks");
    }

    @Test
    void aSyntaxErrorCarriesTheWordTheSuggestionAndWhereItIs() {
        ProblemDetail problem = advice.onSqlSyntax(new SqlSyntaxException("Unexpected token.", "FORM", "FROM", MARK));

        assertThat(problem.getType()).isEqualTo(SqlProblems.SQL_SYNTAX.uri());
        assertThat(problem.getDetail()).isEqualTo("Unexpected token.");
        assertThat(problem.getProperties()).containsEntry("offending", "FORM").containsEntry("suggestion", "FROM");
        MarkView placed = marks(problem).getFirst();
        assertThat(placed.severity()).isEqualTo("error");
        assertThat(placed.code()).isEqualTo("UNKNOWN_COLUMN");
        assertThat(placed.range()).isEqualTo(new SqlViews.RangeView(14, 18));
        assertThat(placed.fixes()).extracting(FixView::label).containsExactly("Use status");
        assertThat(placed.fixes().getFirst().edits()).containsExactly(new SqlViews.EditView(14, 18, "status"));
    }

    @Test
    void aSyntaxErrorWithNothingToPointAtOmitsThoseProperties() {
        ProblemDetail problem = advice.onSqlSyntax(new SqlSyntaxException("Empty query."));

        assertThat(problem.getProperties()).isNull();
    }

    @Test
    void aSearchOverWhatTheCallerCannotSearchListsEveryFinding() {
        QueryMark second = new QueryMark(Severity.WARNING, "NO_CLUSTER", "No such cluster.", new Range(0, 3), null);

        ProblemDetail problem = advice.onInvalidSearch(new InvalidSearchException(List.of(MARK, second)));

        assertThat(problem.getType()).isEqualTo(SqlProblems.SQL_SYNTAX.uri());
        assertThat(problem.getDetail()).isEqualTo("No column called statu.");
        assertThat(marks(problem)).extracting(MarkView::code).containsExactly("UNKNOWN_COLUMN", "NO_CLUSTER");
        assertThat(marks(problem).get(1).severity()).isEqualTo("warning");
        assertThat(marks(problem).get(1).fixes()).isEmpty();
    }

    @Test
    void aSearchWithNoFindingsStillSaysItCannotRun() {
        ProblemDetail problem = advice.onInvalidSearch(new InvalidSearchException(List.of()));

        assertThat(problem.getDetail()).isEqualTo("The search cannot run.");
        assertThat(marks(problem)).isEmpty();
    }

    @Test
    void aRefusedCostCarriesTheEstimateTheCeilingAndTheEditsThatBringItUnder() {
        Fix narrower = new Fix("Add a time bound", List.of(new Edit(30, 30, " AND timestamp > now() - 1h")));

        ProblemDetail problem = advice.onCostRefused(
                new CostRefusedException(9_000_000, 1_000_000, "Narrow the time.", List.of(narrower)));

        assertThat(problem.getType()).isEqualTo(SqlProblems.QUERY_TOO_EXPENSIVE.uri());
        assertThat(problem.getDetail()).contains("9000000").contains("1000000");
        assertThat(problem.getProperties())
                .containsEntry("estimate", 9_000_000L)
                .containsEntry("ceiling", 1_000_000L)
                .containsEntry("costCeiling", 1_000_000L)
                .containsEntry("hint", "Narrow the time.");
        @SuppressWarnings("unchecked")
        List<FixView> fixes = (List<FixView>) problem.getProperties().get("fixes");
        assertThat(fixes).extracting(FixView::label).containsExactly("Add a time bound");
    }

    @Test
    void aMaskedFieldRefusalNamesTheFieldAndTheClusterWhenThereIsOne() {
        ProblemDetail onCluster =
                advice.onGovernanceRefused(new GovernanceRefusedException("body.card", "prod-eu", List.of(MARK)));
        ProblemDetail anywhere = advice.onGovernanceRefused(new GovernanceRefusedException("body.card"));

        assertThat(onCluster.getType()).isEqualTo(SqlProblems.MASKED_FIELD_PREDICATE.uri());
        assertThat(onCluster.getProperties())
                .containsEntry("field", "body.card")
                .containsEntry("cluster", "prod-eu");
        assertThat(marks(onCluster)).hasSize(1);
        assertThat(anywhere.getProperties()).containsEntry("field", "body.card").doesNotContainKey("cluster");
        assertThat(marks(anywhere)).isEmpty();
    }

    @Test
    void aTailThatIsTooWideSaysWhyAndOffersTheEditThatNarrowsIt() {
        Fix fix = new Fix("Search one cluster", List.of(new Edit(0, 0, "cluster = 'a' AND ")));

        ProblemDetail withFix = advice.onTailTooWide(
                new TailTooWideException(new EstatePlan.Tail(false, "Too many clusters to follow.", fix)));
        ProblemDetail withoutFix = advice.onTailTooWide(
                new TailTooWideException(new EstatePlan.Tail(false, "Too many queues to follow.", null)));

        assertThat(withFix.getType()).isEqualTo(SqlProblems.TAIL_TOO_WIDE.uri());
        assertThat(withFix.getProperties()).containsEntry("reason", "Too many clusters to follow.");
        assertThat(((FixView) withFix.getProperties().get("fix")).label()).isEqualTo("Search one cluster");
        assertThat(withoutFix.getProperties()).containsEntry("reason", "Too many queues to follow.");
        assertThat(withoutFix.getProperties().get("fix")).isNull();
    }

    @Test
    void aCursorFromAnotherSearchIsRefused() {
        ProblemDetail problem = advice.onInvalidCursor(new InvalidCursorException());

        assertThat(problem.getType()).isEqualTo(SqlProblems.CURSOR_INVALID.uri());
        assertThat(problem.getDetail()).contains("does not belong to this search");
    }

    @Test
    void tooManySearchesAnswer429WithTheWaitAndHowManyAreRunning() {
        HeavyLimitException busy = mock(HeavyLimitException.class);
        when(busy.getMessage()).thenReturn("You already have 3 searches running.");
        when(busy.cap()).thenReturn(3);

        ResponseEntity<ProblemDetail> response = advice.onBusy(busy);

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
        ProblemDetail body = response.getBody();
        assertThat(body.getType()).isEqualTo(SqlProblems.BUSY.uri());
        assertThat(body.getProperties()).containsEntry("running", 3).containsEntry("retryAfterSeconds", 5);
    }
}
