package io.github.sudoitir.rahdar.system.kafka.web;

import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.core.UnknownOutcome;
import io.github.sudoitir.rahdar.system.kafka.KafkaProblemException;
import io.github.sudoitir.rahdar.system.kafka.KafkaProblems;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * A Kafka problem whose type is not a conflict, answered with the status its type declares. It goes first: a Kafka
 * problem raised over a broker failure keeps that failure as its cause, and an advice that is asked first would
 * otherwise answer for the cause and replace the problem with the generic broker one.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class KafkaProblemAdvice {

    @ExceptionHandler(KafkaProblemException.class)
    public ProblemDetail onProblem(KafkaProblemException e, HttpServletRequest request) {
        if (KafkaProblems.CONNECTOR_IN_DOUBT.equals(e.type())) {
            UnknownOutcome.mark(request);
        }
        ProblemDetail problem = Problems.of(e.type(), e.getMessage());
        problem.setProperty("system", e.refusedBy().system());
        problem.setProperty("refusedBy", e.refusedBy().words());
        return problem;
    }
}
