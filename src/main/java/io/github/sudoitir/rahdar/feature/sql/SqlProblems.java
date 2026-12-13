package io.github.sudoitir.rahdar.feature.sql;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.GONE;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of the SQL console and the message index (ADR-0260). */
public final class SqlProblems {

    public static final ProblemType SQL_SYNTAX = ProblemType.define(
            "sql-syntax",
            "That is not the console's dialect",
            "The query is not in the console's SQL dialect. The offending and suggestion properties point at the part to change.",
            BAD_REQUEST);

    public static final ProblemType QUERY_TOO_EXPENSIVE = ProblemType.define(
            "query-too-expensive",
            "Query refused before it was started",
            "The query would examine more messages than the ceiling allows, so it was not started. The estimate and ceiling properties give the numbers; narrow the query.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType MASKED_FIELD_PREDICATE = ProblemType.define(
            "masked-field-predicate",
            "The query filters on a masked field",
            "The query filters on a field the content policy masks, and the caller has no clear access to it. Remove the condition or ask for clear access.",
            FORBIDDEN);

    public static final ProblemType NO_NODE = ProblemType.define(
            "no-node",
            "Conflict",
            "The cluster has no node to read from. Register or repair a node, then retry.",
            CONFLICT);

    public static final ProblemType NOT_BROWSABLE = ProblemType.define(
            "not-browsable",
            "Conflict",
            "The named queues cannot be read as logs, for example because they can only be consumed. The detail names them and the reason.",
            CONFLICT);

    public static final ProblemType QUERY_TICKET_GONE = ProblemType.define(
            "query-ticket-gone",
            "The query could not be run",
            "The reference for a query stream is single use and expires after a minute, and this one is no longer valid. Run the query again.",
            GONE);

    public static final ProblemType QUERY_FAILED = ProblemType.define(
            "query-failed",
            "The query could not be run",
            "The query failed while it ran, for a reason the console does not map to a more specific type. The detail has the broker's message with secrets removed; check the cluster's connection and try again.",
            BAD_GATEWAY);

    private SqlProblems() {}
}
