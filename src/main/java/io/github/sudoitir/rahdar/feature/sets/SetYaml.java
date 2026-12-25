package io.github.sudoitir.rahdar.feature.sets;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.AliasEvent;
import org.yaml.snakeyaml.events.CollectionStartEvent;
import org.yaml.snakeyaml.events.DocumentStartEvent;
import org.yaml.snakeyaml.events.Event;
import org.yaml.snakeyaml.events.MappingEndEvent;
import org.yaml.snakeyaml.events.MappingStartEvent;
import org.yaml.snakeyaml.events.NodeEvent;
import org.yaml.snakeyaml.events.ScalarEvent;
import org.yaml.snakeyaml.events.SequenceEndEvent;

/**
 * Reads YAML into a tree that knows its lines. A value stays the text that was written, so {@code 1.10} is not the
 * number 1.1 and {@code yes} is not true: the field it is for decides what it is.
 *
 * <p>It reads the parser's events, before anything is built from them, so an alias that would grow into a billion values
 * is refused where it stands.
 */
final class SetYaml {

    static final int MAX_LENGTH = 1024 * 1024;
    static final int MAX_DEPTH = 10;
    static final int MAX_TEXT = 4096;

    private static final Set<String> NOTHING = Set.of("~", "null", "Null", "NULL");

    sealed interface Value {
        int line();
    }

    /** One value as it was written; null text is a written null. */
    record Text(String text, int line) implements Value {}

    /** Nothing was written. YAML reads that as null; here it is a mistake, as null takes away what is there. */
    record Blank(int line) implements Value {}

    record Items(List<Value> items, int line) implements Value {}

    record Fields(Map<String, Field> fields, int line) implements Value {
        Value get(String name) {
            Field field = fields.get(name);
            return field == null ? null : field.value();
        }
    }

    /** @param line the line of the field's name */
    record Field(Value value, int line) {}

    /** Reading cannot go on after this one. */
    private static final class Stop extends RuntimeException {
        private final transient Integer line;

        Stop(Integer line, String message) {
            super(message, null, false, false);
            this.line = line;
        }
    }

    private final String document;
    private final SetMistakes mistakes;
    private final Iterator<Event> events;

    private SetYaml(String document, String text, SetMistakes mistakes) {
        this.document = document;
        this.mistakes = mistakes;
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(MAX_LENGTH);
        this.events = new Yaml(new SafeConstructor(options))
                .parse(new StringReader(text))
                .iterator();
    }

    /** The document's fields, or null when it could not be read; the mistakes say why. */
    static Fields read(String document, String text, SetMistakes mistakes) {
        if (text.length() > MAX_LENGTH) {
            mistakes.add(document, null, null, null, "It is longer than 1 MiB. Split it into several sets.");
            return null;
        }
        try {
            return new SetYaml(document, text, mistakes).root();
        } catch (Stop e) {
            mistakes.add(document, e.line, null, null, e.getMessage());
        } catch (MarkedYAMLException e) {
            // The parser's own message quotes the text around the mistake, which may be a secret.
            Integer line =
                    e.getProblemMark() == null ? null : e.getProblemMark().getLine() + 1;
            boolean reference = line != null
                    && text.lines().skip(line - 1L).findFirst().orElse("").contains("${");
            mistakes.add(
                    document,
                    line,
                    null,
                    null,
                    reference
                            ? "This is not YAML. Inside braces or brackets a reference needs quotes, as in \"${name}\"."
                            : "This is not YAML. Check the indentation, quotes and colons here.");
        } catch (YAMLException _) {
            mistakes.add(
                    document, null, null, null, "This is not YAML text. Save the file as UTF-8 and send it again.");
        }
        return null;
    }

    private Fields root() {
        Value root = null;
        while (events.hasNext()) {
            Event event = events.next();
            if (event instanceof DocumentStartEvent) {
                if (root != null) {
                    throw new Stop(line(event), "A second document starts here. Put it in a file of its own.");
                }
                root = value(events.next(), 1);
            }
        }
        if (root instanceof Fields fields) {
            return fields;
        }
        throw new Stop(root == null ? null : root.line(), "It must hold fields, starting with format: 1.");
    }

    private Value value(Event event, int depth) {
        int line = line(event);
        if (event instanceof AliasEvent || event instanceof NodeEvent node && node.getAnchor() != null) {
            throw new Stop(line, "Anchors and aliases (& and *) are not read. Write the value out, or use values.");
        }
        if (event instanceof ScalarEvent scalar) {
            refuseTag(scalar.getTag(), line);
            String text = scalar.getValue();
            if (text.length() > MAX_TEXT) {
                mistakes.add(document, line, null, null, "This value is longer than " + MAX_TEXT + " characters.");
                text = "";
            }
            if (scalar.isPlain() && text.isEmpty()) {
                return new Blank(line);
            }
            return new Text(scalar.isPlain() && NOTHING.contains(text) ? null : text, line);
        }
        CollectionStartEvent start = (CollectionStartEvent) event;
        refuseTag(start.getTag(), line);
        if (depth > MAX_DEPTH) {
            throw new Stop(line, "This is nested deeper than a set goes. Check the indentation.");
        }
        return start instanceof MappingStartEvent ? fields(line, depth) : items(line, depth);
    }

    private Items items(int line, int depth) {
        List<Value> items = new ArrayList<>();
        Event next = events.next();
        while (!(next instanceof SequenceEndEvent)) {
            items.add(value(next, depth + 1));
            next = events.next();
        }
        return new Items(items, line);
    }

    private Fields fields(int line, int depth) {
        Map<String, Field> fields = new LinkedHashMap<>();
        Event next = events.next();
        while (!(next instanceof MappingEndEvent)) {
            int at = line(next);
            Value name = value(next, depth + 1);
            Field field = new Field(value(events.next(), depth + 1), at);
            if (name instanceof Text key) {
                String text = key.text() == null ? "" : key.text();
                Field first = fields.putIfAbsent(text, field);
                if (first != null) {
                    mistakes.add(
                            document,
                            at,
                            null,
                            null,
                            // The name is not repeated: under a secret it may be the secret.
                            "This field is here twice: line " + first.line() + " has it too. Remove one.");
                }
            } else {
                mistakes.add(document, at, null, null, "The name of a field must be text.");
            }
            next = events.next();
        }
        return new Fields(fields, line);
    }

    private static void refuseTag(String tag, int line) {
        if (tag != null) {
            throw new Stop(line, "Tags (!) are not read. Write the value without one.");
        }
    }

    /** A field's name as a message repeats it. */
    static String shown(String name) {
        return name.length() > 80 ? name.substring(0, 80) + "…" : name;
    }

    private static int line(Event event) {
        return event.getStartMark().getLine() + 1;
    }
}
