package io.github.sudoitir.rahdar.feature.messages.web;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappingException;
import io.github.sudoitir.rahdar.feature.messages.FilterMaskedFieldException;
import io.github.sudoitir.rahdar.feature.messages.FilterSyntaxException;
import io.github.sudoitir.rahdar.feature.messages.SendIsNotProduceException;
import io.github.sudoitir.rahdar.kernel.core.Problems;
import io.github.sudoitir.rahdar.platform.broker.InvalidRecordException;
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

    /** A record to produce that does not fit: the field is named, and never its content. */
    @ExceptionHandler(InvalidRecordException.class)
    public ProblemDetail onInvalidRecord(InvalidRecordException e) {
        ProblemDetail problem =
                Problems.of(HttpStatus.BAD_REQUEST, "invalid-record", "That record does not fit", e.getMessage());
        problem.setProperty("field", e.field());
        return problem;
    }

    /** A mapping that names a topic the cluster does not have, or one that is not a log. */
    @ExceptionHandler(DeadLetterMappingException.class)
    public ProblemDetail onMapping(DeadLetterMappingException e) {
        ProblemDetail problem = Problems.of(
                HttpStatus.BAD_REQUEST, e.code(), "That dead-letter mapping cannot be saved", e.getMessage());
        problem.setProperty("field", e.field());
        return problem;
    }

    /** A send to a Kafka topic: produce is the way. */
    @ExceptionHandler(SendIsNotProduceException.class)
    public ProblemDetail onSendIsNotProduce(SendIsNotProduceException e) {
        return Problems.of(
                HttpStatus.BAD_REQUEST, "send-is-not-produce", "A topic is produced to, not sent to", e.getMessage());
    }
}
