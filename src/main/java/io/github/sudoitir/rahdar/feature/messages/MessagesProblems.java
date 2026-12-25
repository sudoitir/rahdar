package io.github.sudoitir.rahdar.feature.messages;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.GONE;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of browsing, sending and tailing messages and of dead-letter mappings and rules (ADR-0260). */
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

    public static final ProblemType RETRY_NOT_DEAD_LETTER = ProblemType.define(
            "retry-not-dead-letter",
            "Retry needs a dead-letter queue",
            "Retry sends dead letters back where they came from, so it applies only to a dead-letter queue. Use Move to send messages from another queue.",
            CONFLICT);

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

    public static final ProblemType INVALID_DEAD_LETTER_RULE = ProblemType.define(
            "invalid-dead-letter-rule",
            "That naming rule cannot be saved",
            "The pattern breaks the rule grammar (400, with field pattern), repeats an existing rule (409), exceeds the 50 custom rules a cluster keeps (409), or names a built-in rule to remove (409). The detail says which.",
            BAD_REQUEST,
            CONFLICT);

    public static final ProblemType DEAD_LETTER_TOPIC_MAPPED = ProblemType.define(
            "dead-letter-topic-mapped",
            "That topic is mapped by an operator",
            "A mapped dead-letter topic cannot be excluded. Remove the mapping first.",
            CONFLICT);

    public static final ProblemType MESSAGES_PARTLY_DONE = ProblemType.define(
            "messages-partly-done",
            "Not every message was reached",
            "An action on messages that was run by its operation type did not reach them all. What was done stays done, and nothing is in doubt. The detail says how many were done and why the others were not. Look at the queue, then run it again for what is left.",
            BAD_GATEWAY);

    private MessagesProblems() {}
}
