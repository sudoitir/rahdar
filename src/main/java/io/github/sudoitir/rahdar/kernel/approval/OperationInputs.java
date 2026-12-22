package io.github.sudoitir.rahdar.kernel.approval;

import io.swagger.v3.oas.annotations.media.Schema;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a caller sends for an operation run by its type: described as JSON Schema from the input record, and read into
 * it. Reading is strict, because a misspelt field that was ignored would run something other than what was meant, and
 * an error names the field but never its value, which may be a secret.
 *
 * <p>Nothing is cached, neither the schema nor a mapper, so that no plugin's classes are kept after it is unloaded.
 */
final class OperationInputs {

    private OperationInputs() {}

    static <I extends Record> I read(Map<String, Object> input, Class<I> type) {
        if (input == null) {
            throw new IllegalArgumentException("Send the operation's input.");
        }
        for (RecordComponent field : type.getRecordComponents()) {
            if (required(field) && input.get(field.getName()) == null) {
                throw missing(field.getName());
            }
        }
        I read;
        try {
            read = JsonMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                    .build()
                    .convertValue(input, type);
        } catch (JacksonException e) {
            throw new IllegalArgumentException(problem(e));
        }
        requireComplete(read, "");
        return read;
    }

    /** Refuses a missing field of a nested record, and an empty place in a list or a map, naming where it is. */
    private static void requireComplete(Object value, String path) {
        switch (value) {
            case Record nested -> {
                for (RecordComponent field : nested.getClass().getRecordComponents()) {
                    Object inner = valueOf(field, nested);
                    if (inner != null) {
                        requireComplete(inner, path + field.getName() + ".");
                    } else if (required(field)) {
                        throw missing(path + field.getName());
                    }
                }
            }
            case Collection<?> list -> {
                int at = 0;
                for (Object item : list) {
                    requireItem(item, path + at++);
                }
            }
            case Map<?, ?> map -> map.forEach((key, item) -> requireItem(item, path + key));
            default -> {
                // A plain value was checked when it was read.
            }
        }
    }

    private static void requireItem(Object item, String path) {
        if (item == null) {
            throw missing(path);
        }
        requireComplete(item, path + ".");
    }

    private static Object valueOf(RecordComponent field, Record owner) {
        try {
            field.getAccessor().setAccessible(true);
            return field.getAccessor().invoke(owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not read the input field " + field.getName(), e);
        }
    }

    private static IllegalArgumentException missing(String field) {
        return new IllegalArgumentException("The input needs \"" + field + "\".");
    }

    private static String problem(JacksonException e) {
        String path = e.getPath().stream()
                .map(step -> step.getPropertyName() == null ? String.valueOf(step.getIndex()) : step.getPropertyName())
                .collect(Collectors.joining("."));
        return path.isEmpty()
                ? "The input does not fit this operation."
                : "The input field \"" + path + "\" is unknown, or its value does not fit.";
    }

    /** The JSON Schema of an input record. */
    static Map<String, Object> schema(Class<?> type) {
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (RecordComponent field : type.getRecordComponents()) {
            Map<String, Object> property = new LinkedHashMap<>(of(field.getGenericType()));
            Schema described = field.getAccessor().getAnnotation(Schema.class);
            if (described != null && !described.description().isEmpty()) {
                property.put("description", described.description());
            }
            if (described != null && described.allowableValues().length > 0) {
                property.put("enum", List.of(described.allowableValues()));
            }
            properties.put(field.getName(), property);
            if (required(field)) {
                required.add(field.getName());
            }
        }
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    private static boolean required(RecordComponent field) {
        Schema described = field.getAccessor().getAnnotation(Schema.class);
        return field.getType().isPrimitive()
                || (described != null && described.requiredMode() == Schema.RequiredMode.REQUIRED);
    }

    private static Map<String, Object> of(Type type) {
        if (type instanceof ParameterizedType generic && generic.getRawType() instanceof Class<?> raw) {
            Type[] arguments = generic.getActualTypeArguments();
            if (Collection.class.isAssignableFrom(raw)) {
                return Map.of("type", "array", "items", of(arguments[0]));
            }
            if (Map.class.isAssignableFrom(raw)) {
                return Map.of("type", "object", "additionalProperties", of(arguments[1]));
            }
        }
        if (type instanceof Class<?> plain) {
            return ofClass(plain);
        }
        throw new IllegalStateException("An operation's input cannot have a field of type " + type);
    }

    private static Map<String, Object> ofClass(Class<?> type) {
        if (type.isRecord()) {
            return schema(type);
        }
        if (type.isEnum()) {
            return Map.of(
                    "type",
                    "string",
                    "enum",
                    Arrays.stream(type.getEnumConstants())
                            .map(value -> ((Enum<?>) value).name())
                            .toList());
        }
        if (type == String.class) {
            return Map.of("type", "string");
        }
        if (type == UUID.class) {
            return Map.of("type", "string", "format", "uuid");
        }
        if (type == Instant.class) {
            return Map.of("type", "string", "format", "date-time");
        }
        if (type == boolean.class || type == Boolean.class) {
            return Map.of("type", "boolean");
        }
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class) {
            return Map.of("type", "integer");
        }
        if (type == double.class || type == Double.class) {
            return Map.of("type", "number");
        }
        throw new IllegalStateException("An operation's input cannot have a field of type " + type.getName());
    }
}
