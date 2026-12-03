package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.kafka.schema.EncodeOptions;
import io.github.sudoitir.openbroker.kafka.schema.SchemaCatalog;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.InvalidRecordException;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder;
import io.github.sudoitir.rahdar.platform.broker.SchemaBindingLookup;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Encodes a record's key or value for a topic (ADR-0240). The registry encoding writes against a schema that is
 * already registered, through the side's binding, and never registers one; a record that does not fit is refused
 * with the field's path and never its value. The driver connection is unwrapped only here.
 */
@Service
@RequiredArgsConstructor
public class KafkaRecordEncoder implements RecordEncoder {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrokerGateway gateway;
    private final SchemaBindingLookup bindings;

    @Override
    public boolean bound(UUID clusterId, String topic, Side side) {
        return bindings.serde(clusterId, topic, side.field()) != null;
    }

    @Override
    public Encoded encode(UUID clusterId, String topic, Side side, Input input) {
        String field = side.field();
        Encoding encoding = input.encoding() == null ? Encoding.NONE : input.encoding();
        return switch (encoding) {
            case NONE -> new Encoded(null, Encoding.NONE, null, null, null, null, null, true);
            case TEXT -> plain(field, encoding, required(field, input).getBytes(StandardCharsets.UTF_8));
            case JSON -> {
                String content = required(field, input);
                try {
                    JSON.readTree(content);
                } catch (JacksonException _) {
                    throw new InvalidRecordException(field, "The " + field + " is not valid JSON.");
                }
                yield plain(field, encoding, content.getBytes(StandardCharsets.UTF_8));
            }
            case BASE64 -> {
                try {
                    yield plain(
                            field,
                            encoding,
                            Base64.getDecoder().decode(required(field, input).strip()));
                } catch (IllegalArgumentException _) {
                    throw new InvalidRecordException(field, "The " + field + " is not valid base64.");
                }
            }
            case REGISTRY -> registry(clusterId, topic, side, input);
        };
    }

    private static Encoded plain(String field, Encoding encoding, byte[] bytes) {
        return new Encoded(bytes, encoding, null, null, null, null, null, true);
    }

    private static String required(String field, Input input) {
        if (input.content() == null) {
            throw new InvalidRecordException(field, "The " + field + " has no content.");
        }
        return input.content();
    }

    private Encoded registry(UUID clusterId, String topic, Side side, Input input) {
        String field = side.field();
        String serde = bindings.serde(clusterId, topic, field);
        if (serde == null) {
            throw new InvalidRecordException(
                    field, "The " + field + " of " + topic + " has no schema binding, so it cannot use the registry.");
        }
        SchemaCatalog catalog =
                gateway.cluster(clusterId).unwrap(SchemaCatalog.class).orElse(null);
        if (catalog == null) {
            throw new InvalidRecordException(field, "This cluster has no schema registry to encode against.");
        }
        Map<String, ?> record;
        try {
            record = JSON.readValue(required(field, input), Map.class);
        } catch (JacksonException _) {
            throw new InvalidRecordException(field, "The " + field + " must be a JSON object for its schema.");
        }
        EncodeOptions options = EncodeOptions.latest();
        if (input.version() != null) {
            options = options.withVersion(input.version());
        }
        if (input.messageName() != null && !input.messageName().isBlank()) {
            options = options.withMessage(input.messageName());
        }
        String subject = topic + "-" + field;
        try {
            io.github.sudoitir.openbroker.kafka.schema.Encoded encoded =
                    catalog.encode(serde, subject, options, record);
            return new Encoded(
                    encoded.bytes(),
                    Encoding.REGISTRY,
                    encoded.subject(),
                    encoded.version(),
                    encoded.schemaId(),
                    encoded.type().name(),
                    encoded.messageName().orElse(null),
                    encoded.validated());
        } catch (BrokerException e) {
            if (e.status() == Status.INVALID_ARGUMENT) {
                // The driver's own text is not passed on: a serde's message can carry a value.
                throw new InvalidRecordException(
                        field, "The " + field + " does not fit the registered schema of " + subject + ".");
            }
            if (e.status() == Status.NOT_FOUND) {
                throw new NotFoundException(
                        "schema subject", subject + (input.version() == null ? "" : " version " + input.version()));
            }
            throw e;
        }
    }
}
