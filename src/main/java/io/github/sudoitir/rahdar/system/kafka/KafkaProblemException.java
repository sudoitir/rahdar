package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.platform.mcp.McpReportable;

/**
 * A Kafka problem that does not answer 409: its type carries the status, its message the detail. An MCP caller reads
 * the detail, since it names what to correct; for a change in doubt it also says to read the connector again first.
 */
public class KafkaProblemException extends RuntimeException implements McpReportable {

    private static final String IN_DOUBT_ADVICE = " The change may have been applied. Read the connector again with"
            + " kafka_describe_connector before repeating it.";

    private final transient ProblemType type;

    public KafkaProblemException(ProblemType type, String message) {
        super(message);
        this.type = type;
    }

    public KafkaProblemException(ProblemType type, String message, Throwable cause) {
        super(message, cause);
        this.type = type;
    }

    public ProblemType type() {
        return type;
    }

    @Override
    public String mcpMessage() {
        return type == KafkaProblems.CONNECTOR_IN_DOUBT ? getMessage() + IN_DOUBT_ADVICE : getMessage();
    }
}
