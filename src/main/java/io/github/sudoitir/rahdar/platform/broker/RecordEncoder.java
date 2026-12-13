package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Turns what an operator typed for one side of a record into the bytes to write (ADR-0240). A system with no schema
 * registry refuses the {@code REGISTRY} encoding; the others need none. Encoding never registers a schema.
 */
public interface RecordEncoder {

    /** How a side's content is written. */
    enum Encoding {
        NONE,
        TEXT,
        JSON,
        BASE64,
        REGISTRY
    }

    /** The side of a record. */
    enum Side {
        KEY,
        VALUE;

        /** The name the API and a problem use for it. */
        public String field() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** What the operator typed for one side. {@code version} and {@code messageName} apply to {@code REGISTRY}. */
    record Input(Encoding encoding, String content, Integer version, String messageName) {}

    /**
     * One side as it will be written. {@code bytes} is null for {@code NONE}: no key, or a tombstone. The schema
     * fields are null unless the side was encoded through the registry.
     */
    record Encoded(
            byte[] bytes,
            Encoding encoding,
            String subject,
            Integer version,
            Integer schemaId,
            String type,
            String messageName,
            boolean validated) {

        public int size() {
            return bytes == null ? 0 : bytes.length;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Encoded e
                    && validated == e.validated
                    && encoding == e.encoding
                    && Objects.equals(subject, e.subject)
                    && Objects.equals(version, e.version)
                    && Objects.equals(schemaId, e.schemaId)
                    && Objects.equals(type, e.type)
                    && Objects.equals(messageName, e.messageName)
                    && Arrays.equals(bytes, e.bytes);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(encoding, subject, version, schemaId, type, messageName, validated)
                    + Arrays.hashCode(bytes);
        }

        /** Describes the side and its size, never its bytes. */
        @Override
        public String toString() {
            return "Encoded[bytes=" + size() + ", encoding=" + encoding + ", subject=" + subject + ", version="
                    + version + ", schemaId=" + schemaId + ", type=" + type + ", messageName=" + messageName
                    + ", validated=" + validated + "]";
        }
    }

    /** Whether the topic's side has a serde bound, so that {@code REGISTRY} can be used. */
    boolean bound(UUID clusterId, String topic, Side side);

    /**
     * Encodes one side. Throws {@link InvalidRecordException} for content that does not fit (naming the side, never
     * the content) and {@code NotFoundException} for a subject or version the registry does not have.
     */
    Encoded encode(UUID clusterId, String topic, Side side, Input input);

    /** For a system with no encoder: a produce is refused as unavailable, honestly, and nothing is bound. */
    static RecordEncoder unavailable() {
        return new RecordEncoder() {
            @Override
            public boolean bound(UUID clusterId, String topic, Side side) {
                return false;
            }

            @Override
            public Encoded encode(UUID clusterId, String topic, Side side, Input input) {
                throw new ConflictException(
                        BrokerProblems.PRODUCE_UNAVAILABLE,
                        "This cluster's system cannot produce a record from Rahdar.");
            }
        };
    }
}
