package io.github.sudoitir.rahdar.kernel.gate;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * The rows of an edit. What stays as it is gets no row, so whoever approves reads only what changes. That is for values
 * as they are: once one is masked or cut short, two that differ can read the same, which {@link #differing} says.
 */
public final class ChangedRows {

    /** Stands for the value after a change whose two values would read the same. */
    public static final String NOT_SHOWN = "a new value, not shown";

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
        return Objects.equals(row.from(), row.to())
                ? new DisplayRow(row.label(), from, to)
                : differing(row.label(), from, to);
    }
}
