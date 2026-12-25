package io.github.sudoitir.rahdar.feature.sets;

import io.github.sudoitir.rahdar.feature.sets.SetYaml.Blank;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Field;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Fields;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Items;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Text;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Value;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Puts the values of an environment where the set refers to them. A reference is a whole value and becomes a whole
 * value: nothing is pasted into text, so a value cannot add fields. Nothing is read from the server's files or
 * environment, which would hand them to whoever sends a set.
 */
final class SetValues {

    /** The most values a set may have once its references are replaced: a long list can be referred to many times. */
    static final int MAX_VALUES = 200_000;

    private static final Pattern REFERENCE = Pattern.compile("\\$\\{([A-Za-z0-9_.-]{1,100})}");

    private final Fields values;
    private final SetMistakes mistakes;
    private final Set<String> used = new HashSet<>();
    private int count;

    SetValues(Fields values, SetMistakes mistakes) {
        this.values = values;
        this.mistakes = mistakes;
        if (values != null) {
            values.fields().forEach(this::check);
        }
    }

    private void check(String name, Field field) {
        boolean plain =
                switch (field.value()) {
                    case Text text -> !refers(text);
                    case Items items -> items.items().stream().allMatch(i -> i instanceof Text text && !refers(text));
                    case Fields _, Blank _ -> false;
                };
        if (!plain) {
            mistakes.add(
                    SetProblem.VALUES,
                    field.line(),
                    null,
                    "values." + SetYaml.shown(name),
                    field.value() instanceof Blank
                            ? SetBinder.BLANK
                            : "It must be one value or a list of values, without a reference in it.");
        }
    }

    private static boolean refers(Text text) {
        return text.text() != null && text.text().contains("${");
    }

    /** The same tree with every reference replaced; the lines stay those of the set. */
    Value resolve(Value value) {
        return switch (value) {
            case Fields fields -> {
                Map<String, Field> resolved = new LinkedHashMap<>();
                fields.fields().forEach((k, f) -> resolved.put(k, new Field(resolve(f.value()), f.line())));
                yield new Fields(resolved, fields.line());
            }
            case Items items ->
                new Items(items.items().stream().map(this::resolve).toList(), items.line());
            case Text text -> resolve(text);
            case Blank blank -> blank;
        };
    }

    private Value resolve(Text text) {
        counted(1, text.line());
        if (!refers(text)) {
            return text;
        }
        Matcher reference = REFERENCE.matcher(text.text());
        if (!reference.matches()) {
            boolean outside = text.text().contains("${file:") || text.text().contains("${env:");
            mistakes.add(
                    SetProblem.SET,
                    text.line(),
                    null,
                    null,
                    outside
                            ? "The server reads no files or environment variables for a set. Put the value in values, or"
                                    + " a secret behind secret: { ref: … }."
                            : "A reference must be the whole value, as in ${name}. Put the whole text in values.");
            return new Text(null, text.line());
        }
        String name = reference.group(1);
        Field found = values == null ? null : values.fields().get(name);
        if (found == null) {
            mistakes.add(
                    SetProblem.SET,
                    text.line(),
                    null,
                    null,
                    "values has no " + name + ". Add it to the values document.");
            return new Text(null, text.line());
        }
        used.add(name);
        return switch (found.value()) {
            case Text value -> new Text(value.text(), text.line());
            case Items list -> {
                counted(list.items().size(), text.line());
                yield new Items(list.items(), text.line());
            }
            case Fields _, Blank _ -> new Text(null, text.line());
        };
    }

    private void counted(int more, int line) {
        count += more;
        if (count > MAX_VALUES) {
            mistakes.add(
                    SetProblem.SET, line, null, null, "The set has more than " + MAX_VALUES + " values. Split it.");
            mistakes.throwIfAny();
        }
    }

    /** After everything was resolved: a value nothing refers to is a name spelled wrongly. */
    void refuseUnused() {
        if (values != null) {
            values.fields().forEach((name, field) -> {
                if (!used.contains(name)) {
                    mistakes.add(
                            SetProblem.VALUES,
                            field.line(),
                            null,
                            "values." + SetYaml.shown(name),
                            "Nothing in the set uses it. Remove it, or correct its name.");
                }
            });
        }
    }
}
