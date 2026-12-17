package io.github.sudoitir.rahdar.system.kafka.web;

import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.system.kafka.KafkaProblemException;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** A Kafka problem whose type is not a conflict, answered with the status its type declares. */
@RestControllerAdvice
public class KafkaProblemAdvice {

    @ExceptionHandler(KafkaProblemException.class)
    public ProblemDetail onProblem(KafkaProblemException e) {
        ProblemDetail problem = Problems.of(e.type(), e.getMessage());
        problem.setProperty("system", e.refusedBy().system());
        problem.setProperty("refusedBy", e.refusedBy().words());
        return problem;
    }
}
