package io.github.sudoitir.rahdar.feature.sets;

import io.github.sudoitir.rahdar.feature.sets.SetYaml.Blank;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Field;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Fields;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Items;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Text;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Value;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Turns the fields of an entry into the record of its kind and names every field that does not fit, where a JSON mapper
 * stops at the first. A component is text, a whole number, a number, true or false, an enum, a list of text, a map of
 * text to text or numbers, or such a record.
 */
@Component
@RequiredArgsConstructor
class SetBinder {

    static final String BLANK = "It is blank. Give it a value, or write null where that takes away what is there.";

    /** Java reads more as a number, such as 0x1p3 and 10d. */
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?");

    private static final Pattern WHOLE = Pattern.compile("-?(0|[1-9]\\d*)");

    private final Validator validator;

    /** Where a mistake is told. */
    interface Report {
        void add(int line, String field, String message);
    }

    /** A field does not fit; the message never repeats the value. */
    private static final class Unfit extends RuntimeException {
        Unfit(String message) {
            super(message, null, false, false);
        }
    }

    /** One entry as it is read. */
    private record Reading(
            Set<String> clearable, Set<String> secrets, Set<String> cleared, Set<String> unfit, Report report) {
        void unfit(int line, String path, String message) {
            unfit.add(path);
            report.add(line, path, message);
        }
    }

    /**
     * The entry, or null when a field does not fit.
     *
     */
    <E extends Record> Declared<E> bind(SetKind<E> kind, Fields fields, Report report) {
        Reading reading = new Reading(kind.clearable(), kind.secrets(), new HashSet<>(), new HashSet<>(), report);
        E entry = record(kind.entryType(), fields, "", reading);
        for (ConstraintViolation<E> violation : validator.validate(entry)) {
            // The element of a list is told as the list.
            String path = violation.getPropertyPath().toString().replaceFirst("\\[.*", "");
            if (reading.unfit().stream().anyMatch(u -> path.equals(u) || path.startsWith(u + "."))) {
                continue;
            }
            Field at = find(fields, path);
            reading.unfit(
                    at == null ? lineOf(fields, path) : at.line(),
                    path,
                    at == null ? "It is missing. Add it." : "It " + violation.getMessage() + ".");
        }
        return reading.unfit().isEmpty() ? new Declared<>(entry, Set.copyOf(reading.cleared())) : null;
    }

    private <R extends Record> R record(Class<R> type, Fields fields, String prefix, Reading reading) {
        String holder = prefix.isEmpty() ? prefix : prefix.substring(0, prefix.length() - 1);
        RecordComponent[] components = type.getRecordComponents();
        Set<String> known =
                Arrays.stream(components).map(RecordComponent::getName).collect(Collectors.toSet());
        fields.fields().forEach((name, field) -> {
            if (!known.contains(name)) {
                reading.unfit(
                        field.line(),
                        reading.secrets().contains(holder) ? holder : prefix + SetYaml.shown(name),
                        "There is no such field. Use "
                                + Arrays.stream(components)
                                        .map(RecordComponent::getName)
                                        .collect(Collectors.joining(", "))
                                + ".");
            }
        });
        Object[] arguments = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            Field field = fields.fields().get(components[i].getName());
            if (field != null) {
                arguments[i] = component(components[i], field, prefix + components[i].getName(), reading);
            }
        }
        try {
            Constructor<R> constructor = type.getDeclaredConstructor(
                    Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
            constructor.setAccessible(true);
            return constructor.newInstance(arguments);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("The entry type " + type + " cannot be made", e);
        }
    }

    private Object component(RecordComponent component, Field field, String path, Reading reading) {
        if (field.value() instanceof Blank) {
            reading.unfit(field.line(), path, BLANK);
            return null;
        }
        if (field.value() instanceof Text text && text.text() == null) {
            if (reading.clearable().contains(path)) {
                reading.cleared().add(path);
            } else {
                reading.unfit(field.line(), path, "It has no value. Give it one, or leave the field out.");
            }
            return null;
        }
        Class<?> type = component.getType();
        if (type.isRecord()) {
            if (field.value() instanceof Fields nested) {
                return record(type.asSubclass(Record.class), nested, path + ".", reading);
            }
            reading.unfit(field.line(), path, "It must hold fields of its own.");
            return null;
        }
        if (type == Map.class) {
            return map(component, field, path, reading);
        }
        try {
            return type == List.class ? list(field.value()) : single(type, field.value());
        } catch (Unfit e) {
            reading.unfit(field.line(), path, e.getMessage());
            return null;
        }
    }

    /** Each value on its own, so that every wrong one is told. A null value stays, and says to take that one away. */
    private static Map<String, Object> map(RecordComponent component, Field field, String path, Reading reading) {
        if (!(field.value() instanceof Fields nested)) {
            reading.unfit(field.line(), path, "It must hold fields of its own.");
            return null;
        }
        Type of = ((ParameterizedType) component.getGenericType()).getActualTypeArguments()[1];
        Map<String, Object> map = new LinkedHashMap<>();
        nested.fields().forEach((name, value) -> {
            try {
                map.put(
                        name,
                        value.value() instanceof Text text && text.text() == null
                                ? null
                                : single((Class<?>) of, value.value()));
            } catch (Unfit e) {
                reading.unfit(value.line(), path + "." + SetYaml.shown(name), e.getMessage());
            }
        });
        return map;
    }

    private static List<String> list(Value value) {
        if (!(value instanceof Items items)) {
            throw new Unfit("It must be a list.");
        }
        List<String> list = new ArrayList<>();
        for (Value item : items.items()) {
            if (!(item instanceof Text text) || text.text() == null) {
                throw new Unfit("It must be a list of text.");
            }
            list.add(text.text());
        }
        return list;
    }

    private static Object single(Class<?> type, Value value) {
        if (value instanceof Blank) {
            throw new Unfit(BLANK);
        }
        if (!(value instanceof Text(String text, int _))) {
            throw new Unfit("It must be one value.");
        }
        if (type == String.class) {
            return text;
        }
        if (type == Integer.class) {
            return number(text, WHOLE, Integer::valueOf, "It must be a whole number.");
        }
        if (type == Double.class) {
            Double number = number(text, NUMBER, Double::valueOf, "It must be a number.");
            if (!Double.isFinite(number)) {
                throw new Unfit("It must be a number.");
            }
            return number;
        }
        if (type == Boolean.class) {
            if (!text.equals("true") && !text.equals("false")) {
                throw new Unfit("It must be true or false.");
            }
            return Boolean.valueOf(text);
        }
        if (type.isEnum()) {
            return Arrays.stream(type.getEnumConstants())
                    .filter(c -> ((Enum<?>) c).name().equals(text))
                    .findFirst()
                    .orElseThrow(() -> new Unfit("It must be one of "
                            + Arrays.stream(type.getEnumConstants())
                                    .map(c -> ((Enum<?>) c).name())
                                    .collect(Collectors.joining(", "))
                            + "."));
        }
        throw new IllegalStateException("An entry cannot hold " + type);
    }

    private static <N> N number(String text, Pattern written, Function<String, N> parse, String otherwise) {
        if (!written.matcher(text).matches()) {
            throw new Unfit(otherwise);
        }
        try {
            return parse.apply(text);
        } catch (NumberFormatException _) {
            throw new Unfit(otherwise);
        }
    }

    /** The field a path such as {@code config.port} names, or null when it was not written. */
    static Field find(Fields fields, String path) {
        Field direct = fields.fields().get(path);
        int dot = path.indexOf('.');
        if (direct != null || dot < 0) {
            return direct;
        }
        Field parent = fields.fields().get(path.substring(0, dot));
        if (parent == null) {
            return null;
        }
        return parent.value() instanceof Fields nested ? find(nested, path.substring(dot + 1)) : null;
    }

    /** Where a missing field belongs: the line of what should hold it. */
    private static int lineOf(Fields fields, String path) {
        int dot = path.lastIndexOf('.');
        if (dot < 0) {
            return fields.line();
        }
        Field parent = find(fields, path.substring(0, dot));
        return parent == null ? fields.line() : parent.line();
    }
}
