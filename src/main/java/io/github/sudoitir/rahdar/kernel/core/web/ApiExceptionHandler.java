package io.github.sudoitir.rahdar.kernel.core.web;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CoreProblems;
import io.github.sudoitir.rahdar.kernel.core.HeavyLimitException;
import io.github.sudoitir.rahdar.kernel.core.HeavyTimeoutException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.accept.InvalidApiVersionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;

/**
 * The failure modes every module shares, as problem details ({@link Problems}).
 * A failure that belongs to one module — a broker refusal, a SQL dialect error, a
 * login throttle — is mapped by that module's own advice. Framework exceptions (a bad body, a wrong
 * method, an unknown route) go through {@link ResponseEntityExceptionHandler}; what nothing maps is
 * {@link UnexpectedFailureResolver}'s 500.
 */
@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(NotFoundException.class)
    ProblemDetail onNotFound(NotFoundException e) {
        return Problems.of(CoreProblems.NOT_FOUND_TYPE, e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail onIllegalArgument(IllegalArgumentException e) {
        return Problems.of(CoreProblems.INVALID_VALUE, e.getMessage());
    }

    @ExceptionHandler(HeavyLimitException.class)
    ResponseEntity<ProblemDetail> onHeavyLimit(HeavyLimitException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Integer.toString(Problems.HEAVY_RETRY_AFTER_SECONDS))
                .body(Problems.heavyLimit(e));
    }

    @ExceptionHandler(HeavyTimeoutException.class)
    ProblemDetail onHeavyTimeout(HeavyTimeoutException e) {
        return Problems.heavyTimeout(e);
    }

    @ExceptionHandler(StalePreviewException.class)
    ProblemDetail onStale(StalePreviewException e) {
        return Problems.of(CoreProblems.STALE_PREVIEW, HttpStatus.PRECONDITION_FAILED, e.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    ProblemDetail onConflict(ConflictException e) {
        return Problems.of(e.type(), HttpStatus.CONFLICT, e.getMessage());
    }

    /**
     * A last line of defence, not the intended path. Services check for a conflict
     * up front and throw {@link ConflictException}; this keeps any constraint that
     * slips through from reaching the client as a 500 with no usable body.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail onDataIntegrityViolation(DataIntegrityViolationException e) {
        log.warn("Unmapped constraint violation surfaced to the API", e);
        return Problems.of(CoreProblems.CONSTRAINT_VIOLATION, "This conflicts with something that already exists.");
    }

    @ExceptionHandler(InvalidApiVersionException.class)
    ProblemDetail onInvalidApiVersion(InvalidApiVersionException e) {
        return Problems.of(
                CoreProblems.INVALID_API_VERSION, "API version '" + e.getVersion() + "' is not supported. Use v1.");
    }

    @ExceptionHandler(ResourceForbiddenException.class)
    ProblemDetail onResourceForbidden(ResourceForbiddenException e) {
        ProblemDetail problem = Problems.of(CoreProblems.RESOURCE_FORBIDDEN, e.getMessage());
        problem.setProperty("permission", e.permission());
        problem.setProperty("resource", Map.of("kind", e.kind(), "name", e.name()));
        return problem;
    }

    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail onAccessDenied(AccessDeniedException e) {
        return Problems.of(CoreProblems.ACCESS_DENIED, e.getMessage());
    }

    @ExceptionHandler(AuthenticationException.class)
    ProblemDetail onAuthentication(AuthenticationException e) {
        return Problems.of(CoreProblems.UNAUTHENTICATED, e.getMessage());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = Problems.of(CoreProblems.VALIDATION, "One or more fields are invalid.");
        List<Map<String, String>> errors = e.getBindingResult().getFieldErrors().stream()
                .map(fe -> Map.of("field", fe.getField(), "message", String.valueOf(fe.getDefaultMessage())))
                .toList();
        problem.setProperty("errors", errors);
        return handleExceptionInternal(e, problem, headers, status, request);
    }

    /**
     * A body that cannot be read names the field it failed on, so a client sees what to send and the log shows
     * which call sent it. The parser's own message is left out: it can quote the value.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String field = fieldOf(e);
        log.info(
                "Unreadable request body on {}{}",
                request.getDescription(false),
                field == null ? "" : ", at field " + field);
        ProblemDetail problem = Problems.of(
                CoreProblems.BAD_REQUEST_TYPE,
                HttpStatus.BAD_REQUEST,
                field == null
                        ? "The request body could not be read as JSON of the expected shape."
                        : "The request body could not be read: field '" + field
                                + "' is missing or has the wrong type.");
        if (field != null) {
            problem.setProperty("field", field);
        }
        return handleExceptionInternal(e, problem, headers, status, request);
    }

    static @Nullable String fieldOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof JacksonException je && !je.getPath().isEmpty()) {
                StringBuilder path = new StringBuilder();
                for (JacksonException.Reference ref : je.getPath()) {
                    if (ref.getPropertyName() != null) {
                        path.append(path.isEmpty() ? "" : ".").append(ref.getPropertyName());
                    } else if (ref.getIndex() >= 0) {
                        path.append('[').append(ref.getIndex()).append(']');
                    }
                }
                return path.isEmpty() ? null : path.toString();
            }
        }
        return null;
    }

    /** Gives every framework problem a type from the same scheme, keyed by its status. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception e, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        // The base class passes a null body and reads the problem off the exception itself.
        ProblemDetail problem = null;
        if (body instanceof ProblemDetail p) {
            problem = p;
        } else if (e instanceof ErrorResponse er) {
            problem = er.getBody();
        }
        if (problem != null && !String.valueOf(problem.getType()).startsWith(Problems.TYPE_BASE)) {
            ProblemType type = typeFor(status);
            problem.setType(type.uri());
            problem.setTitle(type.title());
        }
        return super.handleExceptionInternal(e, body, headers, status, request);
    }

    private static ProblemType typeFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> CoreProblems.NOT_FOUND_TYPE;
            case 405 -> CoreProblems.METHOD_NOT_ALLOWED_TYPE;
            case 406 -> CoreProblems.NOT_ACCEPTABLE_TYPE;
            case 415 -> CoreProblems.UNSUPPORTED_MEDIA_TYPE_TYPE;
            default -> status.is4xxClientError() ? CoreProblems.BAD_REQUEST_TYPE : CoreProblems.INTERNAL_ERROR;
        };
    }
}
