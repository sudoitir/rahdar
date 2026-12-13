package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.sql.CostRefusedException;
import io.github.sudoitir.rahdar.feature.sql.GovernanceRefusedException;
import io.github.sudoitir.rahdar.feature.sql.SqlProblems;
import io.github.sudoitir.rahdar.feature.sql.SqlSyntaxException;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * SQL console refusals as problem details. Public because the stream controller
 * reports the same refusals inside an event stream rather than as a response.
 */
@RestControllerAdvice
public class SqlProblemAdvice {

    /**
     * A query that is not in the dialect (ADR-0058 D2). The offending token and the
     * near match travel as properties so the editor can put the caret on the word.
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
        return problem;
    }

    /**
     * A query refused before its first broker call (ADR-0058 D6). It carries the
     * estimate, the ceiling and the way to narrow it, because "too expensive" with no
     * number is not something an operator can act on.
     */
    @ExceptionHandler(CostRefusedException.class)
    public ProblemDetail onCostRefused(CostRefusedException e) {
        ProblemDetail problem = Problems.of(SqlProblems.QUERY_TOO_EXPENSIVE, e.getMessage());
        problem.setProperty("estimate", e.estimate());
        problem.setProperty("ceiling", e.ceiling());
        problem.setProperty("hint", e.hint());
        return problem;
    }

    /** A predicate or ordering on a masked field from a caller without clear access (sql-console spec). */
    @ExceptionHandler(GovernanceRefusedException.class)
    public ProblemDetail onGovernanceRefused(GovernanceRefusedException e) {
        ProblemDetail problem = Problems.of(SqlProblems.MASKED_FIELD_PREDICATE, e.getMessage());
        problem.setProperty("field", e.field());
        return problem;
    }
}
