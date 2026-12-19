package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.sql.CostRefusedException;
import io.github.sudoitir.rahdar.feature.sql.GovernanceRefusedException;
import io.github.sudoitir.rahdar.feature.sql.InvalidCursorException;
import io.github.sudoitir.rahdar.feature.sql.InvalidSearchException;
import io.github.sudoitir.rahdar.feature.sql.QueryMark;
import io.github.sudoitir.rahdar.feature.sql.SqlProblems;
import io.github.sudoitir.rahdar.feature.sql.SqlSyntaxException;
import io.github.sudoitir.rahdar.feature.sql.TailTooWideException;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Search refusals as problem details. Public because the stream controller reports the same refusals inside an event
 * stream rather than as a response.
 */
@RestControllerAdvice
@RequiredArgsConstructor
public class SqlProblemAdvice {

    /** How long a caller who has too many searches running is told to wait. */
    static final int RETRY_AFTER_SECONDS = 5;

    private final SqlViewMapper mapper;

    /**
     * A query that is not in the dialect (ADR-0058 D2). Its findings, with their places and fixes, travel as {@code
     * marks}, so the editor can put the caret on the word.
     */
    @ExceptionHandler(SqlSyntaxException.class)
    public ProblemDetail onSqlSyntax(SqlSyntaxException e) {
        ProblemDetail problem = Problems.of(SqlProblems.SQL_SYNTAX, e.getMessage());
        if (e.offending() != null) {
            problem.setProperty("offending", e.offending());
        }
        if (e.suggestion() != null) {
            problem.setProperty("suggestion", e.suggestion());
        }
        if (e.mark() != null) {
            problem.setProperty("marks", marks(List.of(e.mark())));
        }
        return problem;
    }

    /** A search that names something the caller cannot search: every finding, placed. */
    @ExceptionHandler(InvalidSearchException.class)
    public ProblemDetail onInvalidSearch(InvalidSearchException e) {
        ProblemDetail problem = Problems.of(SqlProblems.SQL_SYNTAX, e.getMessage());
        problem.setProperty("marks", marks(e.marks()));
        return problem;
    }

    /**
     * A query refused before its first broker call (ADR-0058 D6). It carries the estimate, the ceiling and the edits
     * that bring it under, because "too expensive" with no number is not something an operator can act on.
     */
    @ExceptionHandler(CostRefusedException.class)
    public ProblemDetail onCostRefused(CostRefusedException e) {
        ProblemDetail problem = Problems.of(SqlProblems.QUERY_TOO_EXPENSIVE, e.getMessage());
        problem.setProperty("estimate", e.estimate());
        problem.setProperty("ceiling", e.ceiling());
        problem.setProperty("costCeiling", e.ceiling());
        problem.setProperty("hint", e.hint());
        problem.setProperty("fixes", e.fixes().stream().map(mapper::toView).toList());
        return problem;
    }

    /** A predicate or ordering on a masked field from a caller without clear access (sql-console spec). */
    @ExceptionHandler(GovernanceRefusedException.class)
    public ProblemDetail onGovernanceRefused(GovernanceRefusedException e) {
        ProblemDetail problem = Problems.of(SqlProblems.MASKED_FIELD_PREDICATE, e.getMessage());
        problem.setProperty("field", e.field());
        if (e.cluster() != null) {
            problem.setProperty("cluster", e.cluster());
        }
        problem.setProperty("marks", marks(e.marks()));
        return problem;
    }

    /** A live tail asked for on a search too wide to follow, with the reason and the edit that narrows it. */
    @ExceptionHandler(TailTooWideException.class)
    public ProblemDetail onTailTooWide(TailTooWideException e) {
        ProblemDetail problem = Problems.of(SqlProblems.TAIL_TOO_WIDE, e.getMessage());
        problem.setProperty("reason", e.reason());
        problem.setProperty("fix", e.fix() == null ? null : mapper.toView(e.fix()));
        return problem;
    }

    @ExceptionHandler(InvalidCursorException.class)
    public ProblemDetail onInvalidCursor(InvalidCursorException e) {
        return Problems.of(SqlProblems.CURSOR_INVALID, e.getMessage());
    }

    /** More searches running than one operator may have. */
    @ExceptionHandler(HeavyLimitException.class)
    public ResponseEntity<ProblemDetail> onBusy(HeavyLimitException e) {
        return ResponseEntity.status(429)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS))
                .body(busy(e));
    }

    /** The same refusal as a body alone, for the stream. */
    public ProblemDetail busy(HeavyLimitException e) {
        ProblemDetail problem = Problems.of(SqlProblems.BUSY, e.getMessage());
        problem.setProperty("running", e.cap());
        problem.setProperty("retryAfterSeconds", RETRY_AFTER_SECONDS);
        return problem;
    }

    private List<SqlViews.MarkView> marks(List<QueryMark> marks) {
        return marks.stream().map(mapper::toView).toList();
    }
}
