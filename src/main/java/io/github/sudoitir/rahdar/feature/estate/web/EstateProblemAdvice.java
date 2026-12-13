package io.github.sudoitir.rahdar.feature.estate.web;

import io.github.sudoitir.rahdar.feature.estate.EstateProblems;
import io.github.sudoitir.rahdar.feature.estate.QueryTooShortException;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** A find query that is too short is a 400 of its own type, so the palette can say what to do. */
@RestControllerAdvice
class EstateProblemAdvice {

    @ExceptionHandler(QueryTooShortException.class)
    ProblemDetail onQueryTooShort(QueryTooShortException e) {
        return Problems.of(EstateProblems.QUERY_TOO_SHORT, e.getMessage());
    }
}
