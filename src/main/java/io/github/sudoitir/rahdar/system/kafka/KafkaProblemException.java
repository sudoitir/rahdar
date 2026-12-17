package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.platform.mcp.McpReportable;
import java.util.Set;

/**
 * A Kafka problem that does not answer a plain 409: its type carries the status, its message the detail, and
 * {@link #refusedBy()} the system that refused, so a screen names the Connect worker or the broker, not "the
 * broker" for both. An MCP caller reads the detail, since it names what to correct; for a change in doubt it also
 * says to read the connector again first.
 */
public class KafkaProblemException extends RuntimeException implements McpReportable {

    /** Who refused: the machine-readable system and the words a sentence uses for it. */
    public enum Refuser {
        BROKER("kafka-broker", "the Kafka broker"),
        CONNECT("kafka-connect", "the Kafka Connect worker");

        private final String system;
        private final String words;

        Refuser(String system, String words) {
            this.system = system;
            this.words = words;
        }

        public String system() {
            return system;
        }

        public String words() {
            return words;
        }
    }

    private static final Set<ProblemType> CONNECT_TYPES = Set.of(
            KafkaProblems.CONNECT_UNREACHABLE,
            KafkaProblems.CONNECTOR_NOT_FOUND,
            KafkaProblems.CONNECTOR_EXISTS,
            KafkaProblems.CONNECT_REBALANCING,
            KafkaProblems.INVALID_CONNECTOR_CONFIG,
            KafkaProblems.CONNECTOR_IN_DOUBT);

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

    public Refuser refusedBy() {
        return CONNECT_TYPES.contains(type) ? Refuser.CONNECT : Refuser.BROKER;
    }

    @Override
    public String mcpMessage() {
        return type == KafkaProblems.CONNECTOR_IN_DOUBT ? getMessage() + IN_DOUBT_ADVICE : getMessage();
    }
}
