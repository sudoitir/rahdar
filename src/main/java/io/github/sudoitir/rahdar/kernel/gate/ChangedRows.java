package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * The rows of an edit. What stays as it is gets no row, so whoever approves reads only what changes. That is for values
 * as they are: once one is masked or cut short, two that differ can read the same, which {@link #differing} says.
 */
public final class ChangedRows {

    /** Stands for the value after a change whose two values would read the same. */
    public static final String NOT_SHOWN = "a new value, not shown";

    /** Stands for the value of a secret that is set. */
    public static final String SECRET = "a secret, not shown";

    private static final String HIDDEN_TOO = " (a hidden part changed too)";

    private static final String PERHAPS_HIDDEN_TOO = " (a hidden part may have changed too)";

    private ChangedRows() {}

    /** These rows without those whose value stays as it is. A row that only names something is kept. */
    public static List<DisplayRow> of(List<DisplayRow> rows) {
        return rows.stream()
                .filter(row -> row.from() == null || !row.from().equals(row.to()))
                .toList();
    }

    public static List<DisplayRow> of(DisplayRow... rows) {
        return of(Arrays.asList(rows));
    }

    /** Adds a row when the value changes. {@code null} is no value. */
    public static void add(List<DisplayRow> rows, String label, String before, String after) {
        if (!Objects.equals(before, after)) {
            rows.add(new DisplayRow(label, before, after));
        }
    }

    /**
     * Adds a row when the value itself changes, whatever {@code said} makes of it: a masked, cut or rounded value that
     * reads the same on both sides is still a change. {@code null} is no value.
     */
    public static <T> void add(
            List<DisplayRow> rows, String label, T before, T after, Function<? super T, String> said) {
        if (!Objects.equals(before, after)) {
            rows.add(differing(
                    label, before == null ? null : said.apply(before), after == null ? null : said.apply(after)));
        }
    }

    /** The row of a value that is known to change, from what may be shown of it before and after. */
    public static DisplayRow differing(String label, String before, String after) {
        return new DisplayRow(label, before, before != null && before.equals(after) ? NOT_SHOWN : after);
    }

    /** The row as {@code said} words its values, which still reads as a change when the two then read the same. */
    public static DisplayRow said(DisplayRow row, UnaryOperator<String> said) {
        String from = row.from() == null ? null : said.apply(row.from());
        String to = row.to() == null ? null : said.apply(row.to());
        if (Objects.equals(row.from(), row.to())) {
            return new DisplayRow(row.label(), from, to);
        }
        if (from == null || to == null || from.equals(to)) {
            return differing(row.label(), from, to);
        }
        String before = hidden(row.from(), from);
        String after = hidden(row.to(), to);
        boolean both = before != null && after != null && !before.equals(after);
        return new DisplayRow(row.label(), from, both ? to + HIDDEN_TOO : to);
    }

    /**
     * The row of a value that somebody sent, for that person to read. Whether its hidden part is the stored one is left
     * open: saying it would tell them whether a guess is right.
     */
    public static DisplayRow sent(DisplayRow row, UnaryOperator<String> said) {
        String to = row.to() == null ? null : said.apply(row.to());
        if (Objects.equals(row.to(), to)) {
            return said(row, said);
        }
        String from = row.from() == null ? null : said.apply(row.from());
        if (from == null || to == null || from.equals(to)) {
            return differing(row.label(), from, to);
        }
        boolean both = from.contains(SecretRedactor.MASK) && to.contains(SecretRedactor.MASK);
        return new DisplayRow(row.label(), from, both ? to + PERHAPS_HIDDEN_TOO : to);
    }

    /** The parts of {@code value} that {@code shown} masks; the whole of it when they cannot be told. */
    public static List<String> hiddenParts(String value, String shown) {
        if (value.equals(shown)) {
            return List.of();
        }
        List<String> parts = parts(value, shown);
        return parts.isEmpty() ? List.of(value) : parts;
    }

    /** What the masks of {@code shown} stand for in {@code value}; {@code null} when it has none, or that cannot be told. */
    private static String hidden(String value, String shown) {
        List<String> parts = parts(value, shown);
        return parts.isEmpty() ? null : String.join("\n", parts);
    }

    private static List<String> parts(String value, String shown) {
        String[] visible = shown.split(Pattern.quote(SecretRedactor.MASK), -1);
        if (visible.length == 1 || !value.startsWith(visible[0])) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        int at = visible[0].length();
        for (int i = 1; i < visible.length; i++) {
            boolean last = i == visible.length - 1;
            int next = last ? value.length() - visible[i].length() : value.indexOf(visible[i], at);
            if (next < at || !value.startsWith(visible[i], next)) {
                return List.of();
            }
            out.add(value.substring(at, next));
            at = next + visible[i].length();
        }
        return out;
    }
}
