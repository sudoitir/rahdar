package io.github.sudoitir.rahdar.feature.messages.web;

import io.github.sudoitir.rahdar.feature.messages.FilterMaskedFieldException;
import io.github.sudoitir.rahdar.feature.messages.FilterSyntaxException;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Refusals of a log filter as problem details (ADR-0241). A filter can carry sensitive literals, so a problem names
 * the construct or the column and never repeats what the operator wrote in a string.
 */
@RestControllerAdvice
public class MessageProblemAdvice {

    /** A filter that is not in the dialect, or names a column a log record does not have. */
    @ExceptionHandler(FilterSyntaxException.class)
    public ProblemDetail onInvalidFilter(FilterSyntaxException e) {
        ProblemDetail problem = Problems.of(
                HttpStatus.BAD_REQUEST, "invalid-filter", "That filter is not in the dialect", e.getMessage());
        if (e.suggestion() != null) {
            problem.setProperty("suggestion", e.suggestion());
        }
        return problem;
    }

    /** A filter on a field the content policy masks, from a caller without clear access. */
    @ExceptionHandler(FilterMaskedFieldException.class)
    public ProblemDetail onMaskedField(FilterMaskedFieldException e) {
        ProblemDetail problem = Problems.of(
                HttpStatus.FORBIDDEN, "filter-masked-field", "The filter names a masked field", e.getMessage());
        problem.setProperty("field", e.field());
        return problem;
    }
}
