package io.github.sudoitir.rahdar.feature.messages;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.GONE;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of browsing, sending and tailing messages and of dead-letter mappings (ADR-0260). */
public final class MessagesProblems {

    public static final ProblemType INVALID_FILTER = ProblemType.define(
            "invalid-filter",
            "That filter is not in the dialect",
            "The log filter is not in the filter dialect, or names a column a log record does not have. The detail names the construct and may suggest a fix; it never repeats the literals you wrote.",
            BAD_REQUEST);

    public static final ProblemType FILTER_MASKED_FIELD = ProblemType.define(
            "filter-masked-field",
            "The filter names a masked field",
            "The filter reads a field the content policy masks, and the caller has no clear access to it. Remove the field from the filter or ask for clear access.",
            FORBIDDEN);

    public static final ProblemType INVALID_RECORD = ProblemType.define(
            "invalid-record",
            "That record does not fit",
            "The record to produce does not fit the topic or its encoding. The field property names the part to fix; the content is never echoed.",
            BAD_REQUEST);

    public static final ProblemType SEND_IS_NOT_PRODUCE = ProblemType.define(
            "send-is-not-produce",
            "A topic is produced to, not sent to",
            "A message was sent to a Kafka topic, which is produced to instead. Use the produce action.",
            BAD_REQUEST);

    public static final ProblemType LOG_TAIL_TICKET_GONE = ProblemType.define(
            "log-tail-ticket-gone",
            "The tail could not be opened",
            "The reference for a tail is single use and expires after a minute, and this one is no longer valid. Follow the topic again.",
            GONE);

    public static final ProblemType TOO_MANY_STREAMS = ProblemType.define(
            "too-many-streams",
            "Too many streams open",
            "The caller already has the most tails open that Rahdar allows. Close one and try again.",
            TOO_MANY_REQUESTS);

    public static final ProblemType LOG_TAIL_FAILED = ProblemType.define(
            "log-tail-failed",
            "The tail stopped",
            "Rahdar could not keep reading the topic and stopped the tail. Follow the topic again; if it repeats, check the cluster's connection.",
            BAD_GATEWAY);

    public static final ProblemType UNKNOWN_TOPIC = ProblemType.define(
            "unknown-topic",
            "That dead-letter mapping cannot be saved",
            "A dead-letter mapping names a topic that is not an id, or that the cluster does not have. The field property says which one; choose an existing topic.",
            BAD_REQUEST);

    public static final ProblemType NOT_A_LOG = ProblemType.define(
            "not-a-log",
            "That dead-letter mapping cannot be saved",
            "The resource is not a log (a partitioned topic), or the cluster's system has no logs. Choose a topic.",
            BAD_REQUEST,
            CONFLICT);

    private MessagesProblems() {}
}
