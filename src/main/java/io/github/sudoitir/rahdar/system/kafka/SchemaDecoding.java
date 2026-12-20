package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.schema.DecodedRecord;
import io.github.sudoitir.openbroker.kafka.schema.SchemaCatalog;
import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.rahdar.kernel.core.DecodedRecordView;
import io.github.sudoitir.rahdar.platform.broker.SchemaDecoder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a payload into a {@link DecodedRecordView}. A truncated body is not decoded. A tombstone is
 * {@code no-schema-id}, not an empty record. A payload with no registry framing where the serde has a plain form (none
 * bound, or {@code json}) is not a registry record at all, so it is left as the plain value it is rather than reported
 * as a failure to decode.
 */
final class SchemaDecoding implements SchemaDecoder.RecordDecoder {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String JSON_SERDE = "json";

    private final SchemaCatalog catalog;
    private final String serde;

    SchemaDecoding(SchemaCatalog catalog, String serde) {
        this.catalog = catalog;
        this.serde = serde;
    }

    @Override
    public DecodedRecordView value(MessageBody body, boolean truncated) {
        if (catalog == null) {
            return null;
        }
        if (truncated) {
            return DecodedRecordView.undecoded(DecodedRecord.TRUNCATED);
        }
        if (body.isTombstone()) {
            return DecodedRecordView.undecoded(DecodedRecord.NO_SCHEMA_ID);
        }
        return view(catalog.decode(serde, body));
    }

    /** A key has no tombstone. A missing key is not decoded. */
    DecodedRecordView key(Blob key) {
        if (catalog == null || key == null) {
            return null;
        }
        return view(catalog.decode(serde, MessageBody.of(key.toByteArray())));
    }

    /**
     * The registry is asked about every payload, so one with no schema id comes back {@code no-schema-id}. That is a
     * failure only where the topic is meant to carry registry records and has no plain form: an {@code avro} or
     * {@code protobuf} binding. With no serde bound, or the {@code json} one, an unframed payload is plain JSON (or
     * plain text), which is a value to show as it is and no claim to make about it.
     */
    private DecodedRecordView view(DecodedRecord decoded) {
        if (hasPlainForm()
                && decoded instanceof DecodedRecord.Undecoded(var reason)
                && DecodedRecord.NO_SCHEMA_ID.equals(reason)) {
            return null;
        }
        return decodedView(decoded);
    }

    private boolean hasPlainForm() {
        return serde == null || JSON_SERDE.equals(serde);
    }

    static DecodedRecordView decodedView(DecodedRecord decoded) {
        return switch (decoded) {
            case DecodedRecord.Undecoded(var reason) -> DecodedRecordView.undecoded(reason);
            case DecodedRecord.Decoded(var type, var id, var subject, var record) -> {
                String serialized = JSON.writeValueAsString(record);
                yield new DecodedRecordView(type.name(), id, subject, record, null, serialized, paths(record, ""));
            }
        };
    }

    private static Map<String, String> paths(Object node, String path) {
        Map<String, String> out = new LinkedHashMap<>();
        if (node instanceof Map<?, ?> object) {
            object.forEach((key, value) -> {
                String next = path.isEmpty() ? String.valueOf(key) : path + "." + key;
                out.putAll(paths(value, next));
            });
            return out;
        }
        if (node instanceof List<?> list) {
            for (Object value : list) {
                out.putAll(paths(value, path + "[*]"));
            }
            return out;
        }
        if (!path.isEmpty() && node != null) {
            out.put(path, String.valueOf(node));
        }
        return out;
    }
}
