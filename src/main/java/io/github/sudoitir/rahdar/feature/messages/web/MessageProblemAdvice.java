package io.github.sudoitir.rahdar.feature.messages.web;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappingException;
import io.github.sudoitir.rahdar.feature.messages.FilterMaskedFieldException;
import io.github.sudoitir.rahdar.feature.messages.FilterSyntaxException;
import io.github.sudoitir.rahdar.feature.messages.MessagesPartlyDoneException;
import io.github.sudoitir.rahdar.feature.messages.MessagesProblems;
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
        ProblemDetail problem = Problems.of(MessagesProblems.INVALID_FILTER, e.getMessage());
        if (e.suggestion() != null) {
            problem.setProperty("suggestion", e.suggestion());
        }
        return problem;
    }

    /** A filter on a field the content policy masks, from a caller without clear access. */
    @ExceptionHandler(FilterMaskedFieldException.class)
    public ProblemDetail onMaskedField(FilterMaskedFieldException e) {
        ProblemDetail problem = Problems.of(MessagesProblems.FILTER_MASKED_FIELD, e.getMessage());
        problem.setProperty("field", e.field());
        return problem;
    }

    /** A record to produce that does not fit: the field is named, and never its content. */
    @ExceptionHandler(InvalidRecordException.class)
    public ProblemDetail onInvalidRecord(InvalidRecordException e) {
        ProblemDetail problem = Problems.of(MessagesProblems.INVALID_RECORD, e.getMessage());
        problem.setProperty("field", e.field());
        return problem;
    }

    /** A mapping that names a topic the cluster does not have, or one that is not a log. */
    @ExceptionHandler(DeadLetterMappingException.class)
    public ProblemDetail onMapping(DeadLetterMappingException e) {
        ProblemDetail problem = Problems.of(e.type(), HttpStatus.BAD_REQUEST, e.getMessage());
        problem.setProperty("field", e.field());
        return problem;
    }

    /** An action on messages, run by its type, that did not reach them all. */
    @ExceptionHandler(MessagesPartlyDoneException.class)
    public ProblemDetail onPartlyDone(MessagesPartlyDoneException e) {
        return Problems.of(MessagesProblems.MESSAGES_PARTLY_DONE, e.getMessage());
    }

    /** A send to a Kafka topic: produce is the way. */
    @ExceptionHandler(SendIsNotProduceException.class)
    public ProblemDetail onSendIsNotProduce(SendIsNotProduceException e) {
        return Problems.of(MessagesProblems.SEND_IS_NOT_PRODUCE, e.getMessage());
    }
}
