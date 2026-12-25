package io.github.sudoitir.rahdar.platform.pluginclusters.web;

import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.platform.pluginclusters.InvalidClusterException;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterUnavailableException;
import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClustersProblems;
import io.github.sudoitir.rahdar.platform.pluginclusters.TooManyChecksException;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class PluginClusterAdvice {

    @ExceptionHandler(InvalidClusterException.class)
    ProblemDetail onInvalid(InvalidClusterException e) {
        ProblemDetail problem = Problems.of(PluginClustersProblems.CONFIG_INVALID, e.getMessage());
        problem.setProperty(
                "errors",
                e.mistakes().stream()
                        .map(m -> Map.of("field", m.field(), "message", m.message()))
                        .toList());
        return problem;
    }

    @ExceptionHandler(TooManyChecksException.class)
    ResponseEntity<ProblemDetail> onTooMany(TooManyChecksException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfter().toSeconds()))
                .body(Problems.of(PluginClustersProblems.TOO_MANY_CHECKS, e.getMessage()));
    }

    @ExceptionHandler(PluginClusterUnavailableException.class)
    ProblemDetail onUnavailable(PluginClusterUnavailableException e) {
        return Problems.of(PluginClustersProblems.KIND_UNAVAILABLE, e.getMessage());
    }
}
