package io.github.sudoitir.rahdar.platform.clusters.web;

import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.platform.clusters.CreationRefusedException;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** A refused creation with its reasons by field. It goes first: the exception is also a conflict, which another advice answers. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class CreationRuleAdvice {

    @ExceptionHandler(CreationRefusedException.class)
    ProblemDetail onRefused(CreationRefusedException e) {
        ProblemDetail problem = Problems.of(e.type(), e.getMessage());
        problem.setProperty(
                "errors",
                e.violations().stream()
                        .map(v -> Map.of("field", v.field(), "message", v.message()))
                        .toList());
        return problem;
    }
}
