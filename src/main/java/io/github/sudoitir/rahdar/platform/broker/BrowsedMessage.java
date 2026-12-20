package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.rahdar.kernel.core.DecodedRecordView;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** One decoded message: the header set plus five typed property maps and the body. */
public record BrowsedMessage(
        String messageId,
        int type,
        boolean durable,
        int priority,
        long timestamp,
        long expiration,
        long size,
        String groupId,
        String correlationId,
        String replyTo,
        String userId,
        String body,
        BodyEncoding bodyEncoding,
        BodyDecoder.Compression bodyCompression,
        String contentType,
        boolean bodyTruncated,
        Integer observedLimitBytes,
        Map<String, String> stringProperties,
        Map<String, Long> intProperties,
        Map<String, Long> longProperties,
        Map<String, Double> doubleProperties,
        Map<String, Boolean> booleanProperties,
        DecodedRecordView decoded,
        DecodedRecordView decodedKey,
        Set<String> binaryProperties) {

    public BrowsedMessage {
        binaryProperties = binaryProperties == null ? Set.of() : Set.copyOf(binaryProperties);
    }

    /** A message whose payload was not passed to a schema registry. */
    public BrowsedMessage(
            String messageId,
            int type,
            boolean durable,
            int priority,
            long timestamp,
            long expiration,
            long size,
            String groupId,
            String correlationId,
            String replyTo,
            String userId,
            String body,
            BodyEncoding bodyEncoding,
            BodyDecoder.Compression bodyCompression,
            String contentType,
            boolean bodyTruncated,
            Integer observedLimitBytes,
            Map<String, String> stringProperties,
            Map<String, Long> intProperties,
            Map<String, Long> longProperties,
            Map<String, Double> doubleProperties,
            Map<String, Boolean> booleanProperties) {
        this(
                messageId,
                type,
                durable,
                priority,
                timestamp,
                expiration,
                size,
                groupId,
                correlationId,
                replyTo,
                userId,
                body,
                bodyEncoding,
                bodyCompression,
                contentType,
                bodyTruncated,
                observedLimitBytes,
                stringProperties,
                intProperties,
                longProperties,
                doubleProperties,
                booleanProperties,
                null,
                null,
                Set.of());
    }

    /** The position as a number, for a log whose positions are offsets. */
    public long offset() {
        return Long.parseLong(messageId);
    }

    public int propertyCount() {
        return stringProperties.size()
                + intProperties.size()
                + longProperties.size()
                + doubleProperties.size()
                + booleanProperties.size();
    }

    /** The same message with one more integer property, such as the partition a record was read from. */
    public BrowsedMessage withLongProperty(String name, long value) {
        Map<String, Long> extended = new HashMap<>(longProperties);
        extended.put(name, value);
        return new BrowsedMessage(
                messageId,
                type,
                durable,
                priority,
                timestamp,
                expiration,
                size,
                groupId,
                correlationId,
                replyTo,
                userId,
                body,
                bodyEncoding,
                bodyCompression,
                contentType,
                bodyTruncated,
                observedLimitBytes,
                stringProperties,
                intProperties,
                Map.copyOf(extended),
                doubleProperties,
                booleanProperties,
                decoded,
                decodedKey,
                binaryProperties);
    }

    /** The same message with one more text property, such as a column only the message's system has. */
    public BrowsedMessage withStringProperty(String name, String value) {
        Map<String, String> extended = new HashMap<>(stringProperties);
        extended.put(name, value);
        return new BrowsedMessage(
                messageId,
                type,
                durable,
                priority,
                timestamp,
                expiration,
                size,
                groupId,
                correlationId,
                replyTo,
                userId,
                body,
                bodyEncoding,
                bodyCompression,
                contentType,
                bodyTruncated,
                observedLimitBytes,
                Map.copyOf(extended),
                intProperties,
                longProperties,
                doubleProperties,
                booleanProperties,
                decoded,
                decodedKey,
                binaryProperties);
    }

    /** The same message with one more boolean property, such as a log record that is a tombstone. */
    public BrowsedMessage withBooleanProperty(String name, boolean value) {
        Map<String, Boolean> extended = new HashMap<>(booleanProperties);
        extended.put(name, value);
        return new BrowsedMessage(
                messageId,
                type,
                durable,
                priority,
                timestamp,
                expiration,
                size,
                groupId,
                correlationId,
                replyTo,
                userId,
                body,
                bodyEncoding,
                bodyCompression,
                contentType,
                bodyTruncated,
                observedLimitBytes,
                stringProperties,
                intProperties,
                longProperties,
                doubleProperties,
                Map.copyOf(extended),
                decoded,
                decodedKey,
                binaryProperties);
    }

    /**
     * The message as its schema reads it: a record the registry decoded carries the record's JSON as its body, so a
     * predicate over the body, the summary and a masking rule over its fields see what the producer wrote and not the
     * wire bytes. A record that did not decode, or has no schema, is returned as it is.
     */
    public BrowsedMessage readAsDecoded() {
        if (decoded == null || !decoded.decoded() || decoded.serialized() == null) {
            return this;
        }
        return new BrowsedMessage(
                messageId,
                type,
                durable,
                priority,
                timestamp,
                expiration,
                size,
                groupId,
                correlationId,
                replyTo,
                userId,
                decoded.serialized(),
                BodyEncoding.TEXT,
                BodyDecoder.Compression.NONE,
                contentType,
                bodyTruncated,
                observedLimitBytes,
                stringProperties,
                intProperties,
                longProperties,
                doubleProperties,
                booleanProperties,
                decoded,
                decodedKey,
                binaryProperties);
    }

    /** The same message with its key decoded by the key binding. */
    public BrowsedMessage withDecodedKey(DecodedRecordView decodedKey) {
        return new BrowsedMessage(
                messageId,
                type,
                durable,
                priority,
                timestamp,
                expiration,
                size,
                groupId,
                correlationId,
                replyTo,
                userId,
                body,
                bodyEncoding,
                bodyCompression,
                contentType,
                bodyTruncated,
                observedLimitBytes,
                stringProperties,
                intProperties,
                longProperties,
                doubleProperties,
                booleanProperties,
                decoded,
                decodedKey,
                binaryProperties);
    }

    /** First ~200 chars of the body, for the grid cell. */
    public String bodyPreview() {
        if (body == null) {
            return null;
        }
        return body.length() <= 200 ? body : body.substring(0, 200);
    }
}
