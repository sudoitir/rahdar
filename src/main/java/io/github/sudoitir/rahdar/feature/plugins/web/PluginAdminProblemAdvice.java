package io.github.sudoitir.rahdar.feature.plugins.web;

import static io.github.sudoitir.rahdar.kernel.plugin.internal.trust.PluginTrust.CONFIGURED_KEY;

import io.github.sudoitir.rahdar.feature.plugins.PluginAccessDeniedException;
import io.github.sudoitir.rahdar.feature.plugins.PluginsProblems;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.plugin.internal.host.PluginRefusedException;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Plugin refusals as problem details. A refusal lists every reason in {@code violations} — each
 * with what the plugin's author (or the operator) must change — so the review screen can show
 * them all at once instead of one per attempt.
 */
@RestControllerAdvice(assignableTypes = PluginAdminController.class)
class PluginAdminProblemAdvice {

    private static final Set<String> CONFLICTS =
            Set.of("lifecycle-busy", "already-active", "key-exists", "acknowledgement-required", CONFIGURED_KEY);

    private static HttpStatus statusOf(String firstViolationCode) {
        if ("not-found".equals(firstViolationCode)) {
            return HttpStatus.NOT_FOUND;
        }
        if ("license-empty".equals(firstViolationCode)) {
            return HttpStatus.BAD_REQUEST;
        }
        if ("license-too-large".equals(firstViolationCode)) {
            return HttpStatus.CONTENT_TOO_LARGE;
        }
        return CONFLICTS.contains(firstViolationCode) ? HttpStatus.CONFLICT : HttpStatus.UNPROCESSABLE_CONTENT;
    }

    @ExceptionHandler(PluginRefusedException.class)
    ProblemDetail onRefused(PluginRefusedException e) {
        String first = e.violations().isEmpty() ? "" : e.violations().getFirst().code();
        HttpStatus status = statusOf(first);
        // A key the configuration pins has its own type, so a client can tell it from any other conflict.
        ProblemType type =
                CONFIGURED_KEY.equals(first) ? PluginsProblems.CONFIGURED_KEY : PluginsProblems.PLUGIN_REFUSED;
        ProblemDetail problem = Problems.of(type, status, e.getMessage());
        problem.setProperty(
                "violations",
                e.violations().stream().map(PluginAdminController::violation).toList());
        return problem;
    }

    @ExceptionHandler(PluginAccessDeniedException.class)
    ProblemDetail onDenied(PluginAccessDeniedException e) {
        return Problems.of(e.type(), e.getMessage());
    }

    @ExceptionHandler(PluginUploadTooLargeException.class)
    ProblemDetail onTooLarge(PluginUploadTooLargeException e) {
        return Problems.of(PluginsProblems.PLUGIN_TOO_LARGE, e.getMessage());
    }
}
