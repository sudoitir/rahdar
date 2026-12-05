package io.github.sudoitir.rahdar.feature.estate.web;

import io.github.sudoitir.rahdar.feature.estate.EstateRange;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * A range the estate does not offer is a 400 of its own type, {@code range-unknown}, so the Dashboard can say which
 * ranges there are. Scoped to the estate controller: the argument mismatches of other controllers are not its to answer.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = EstateController.class)
class EstateRangeAdvice {

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail onUnknownRange(MethodArgumentTypeMismatchException e) {
        String offered =
                Arrays.stream(EstateRange.values()).map(EstateRange::wire).collect(Collectors.joining(", "));
        return Problems.of(
                HttpStatus.BAD_REQUEST,
                "range-unknown",
                "The range is not offered",
                "The range \"" + e.getValue() + "\" is not offered. Use one of " + offered + ".");
    }
}
