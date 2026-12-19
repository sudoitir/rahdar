package io.github.sudoitir.rahdar.platform.broker;

import java.util.List;
import java.util.Map;

/**
 * One page of a partition of a log: its records in offset order, and the offset to continue from, or {@code null}
 * when the page reached the end. A page cut short at the byte budget is {@code truncated} and its {@code next} is the
 * first record left out. A record's {@code ext} holds what its system says that no header has: a Kafka record's
 * {@code timestamp_type}, a RabbitMQ message's {@code exchange} and {@code routing_key}.
 */
public record LogPage(List<LogRecord> records, Long next, boolean truncated) {

    /** A page that was not cut short. */
    public LogPage(List<LogRecord> records, Long next) {
        this(records, next, false);
    }

    /**
     * A record as shown: the decoded message, whether it is a tombstone (no value), and its key, as text when it reads
     * as text and as base64 when it does not, which {@code keyEncoding} says; both are null for a record with no key.
     */
    public record LogRecord(
            BrowsedMessage message, boolean tombstone, String key, BodyEncoding keyEncoding, Map<String, String> ext) {

        public LogRecord {
            ext = ext == null ? Map.of() : Map.copyOf(ext);
        }

        /** A record that carries nothing of its system's own beyond what the message shows. */
        public LogRecord(BrowsedMessage message, boolean tombstone, String key, BodyEncoding keyEncoding) {
            this(message, tombstone, key, keyEncoding, Map.of());
        }

        /** A record whose key is text. */
        public LogRecord(BrowsedMessage message, boolean tombstone, String key) {
            this(message, tombstone, key, key == null ? null : BodyEncoding.TEXT);
        }
    }
}
