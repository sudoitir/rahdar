package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigPreview;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** What a change of settings says to whoever approves it: each setting with its value now and after. */
final class KafkaConfigRows {

    private static final String NOT_READ = "changes; its value could not be read";

    private KafkaConfigRows() {}

    /** The rows of the preview, in which a sensitive value is masked; the names alone when the settings cannot be read. */
    static List<DisplayRow> of(ConfigChangeRequest request, Supplier<ConfigPreview> preview) {
        List<ConfigChangeRow> changes;
        try {
            changes = preview.get().changes();
        } catch (RuntimeException _) {
            List<DisplayRow> rows = new ArrayList<>();
            if (request.set() != null) {
                request.set().keySet().stream().sorted().forEach(name -> rows.add(DisplayRow.of(name, NOT_READ)));
            }
            if (request.remove() != null) {
                request.remove().forEach(name -> rows.add(DisplayRow.of(name, "its override is removed")));
            }
            return rows;
        }
        return changes.stream()
                .map(row -> new DisplayRow(row.name(), said(row.name(), row.before()), after(row)))
                .toList();
    }

    /** An override with the value it has now is a change too: a later change of the default no longer reaches it. */
    private static String after(ConfigChangeRow row) {
        if (row.after() != null) {
            String after = said(row.name(), row.after());
            return row.after().equals(row.before()) ? after + ", whatever the default becomes" : after;
        }
        return row.fallback() == null ? null : said(row.name(), row.fallback()) + ", the default";
    }

    /** A time or a size with what it comes to: "604800000 (7 days)". */
    static String said(String name, String value) {
        if (value == null || !value.matches("\\d{1,18}")) {
            return value;
        }
        long number = Long.parseLong(value);
        if (name.endsWith(".ms")) {
            return in(
                    value,
                    number,
                    new long[] {86_400_000, 3_600_000, 60_000, 1_000},
                    "day",
                    "hour",
                    "minute",
                    "second");
        }
        if (name.endsWith(".bytes")) {
            return in(value, number, new long[] {1L << 40, 1L << 30, 1L << 20, 1L << 10}, "TiB", "GiB", "MiB", "KiB");
        }
        return value;
    }

    /** In the largest unit that says it exactly. */
    private static String in(String value, long number, long[] sizes, String... units) {
        for (int i = 0; i < sizes.length; i++) {
            if (number > 0 && number % sizes[i] == 0) {
                long count = number / sizes[i];
                String unit = units[i].endsWith("iB") || count == 1 ? units[i] : units[i] + "s";
                return value + " (" + count + " " + unit + ")";
            }
        }
        return value;
    }
}
