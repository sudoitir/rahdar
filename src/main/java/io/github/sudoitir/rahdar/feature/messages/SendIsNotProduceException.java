package io.github.sudoitir.rahdar.feature.messages;

/**
 * A send to a Kafka topic (ADR-0240). A topic is produced to, with a key, headers and a partition, previewed and
 * gated; sending is for queues and exchanges. Refused as a bad request that names the way to do it.
 */
public class SendIsNotProduceException extends RuntimeException {

    public SendIsNotProduceException(String message) {
        super(message);
    }

    /** The refusal for a topic, naming the screen and the tool that produce. */
    public static SendIsNotProduceException forTopic(String topic) {
        return new SendIsNotProduceException("A Kafka topic is produced to, not sent to: " + topic
                + " takes a record with a key, headers and a partition. Use produce (the preview, then the produce"
                + " endpoint) or the produce_record tool.");
    }
}
