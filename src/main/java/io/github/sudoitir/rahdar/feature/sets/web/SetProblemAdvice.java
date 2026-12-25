package io.github.sudoitir.rahdar.feature.sets.web;

import io.github.sudoitir.rahdar.feature.sets.SetInvalidException;
import io.github.sudoitir.rahdar.feature.sets.SetTooLargeException;
import io.github.sudoitir.rahdar.feature.sets.SetsProblems;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * A set with mistakes: all of them, so that they are corrected in one go. It comes before the general handler, for which a
 * body that was cut off is JSON that cannot be read.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
class SetProblemAdvice {

    @ExceptionHandler(SetTooLargeException.class)
    ProblemDetail onTooLarge(SetTooLargeException e) {
        return Problems.of(SetsProblems.SET_TOO_LARGE, e.getMessage());
    }

    @ExceptionHandler(SetInvalidException.class)
    ProblemDetail onInvalid(SetInvalidException e) {
        ProblemDetail problem = Problems.of(SetsProblems.SET_INVALID, e.getMessage());
        problem.setProperty("total", e.total());
        problem.setProperty("problems", e.problems());
        return problem;
    }
}
