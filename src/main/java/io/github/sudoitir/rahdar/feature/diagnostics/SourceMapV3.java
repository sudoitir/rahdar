package io.github.sudoitir.rahdar.feature.diagnostics;

import java.util.Arrays;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * A decoded source map, version 3: Base64 VLQ {@code mappings}, {@code sources} and {@code names}. Index maps
 * ({@code sections}) are not supported and read as unreadable (ADR-0271).
 */
public final class SourceMapV3 {

    /** An original position, 1-based, as a browser prints one. */
    public record Position(String source, int line, int column, String name) {}

    private static final int FIELDS = 5;
    private static final int CONTINUE = 0x20;
    private static final int PAYLOAD = 0x1f;

    private final String[] sources;
    private final String[] names;
    /** Per generated line, flat segments of {generated column, source, original line, original column, name or -1}. */
    private final int[][] lines;

    private SourceMapV3(String[] sources, String[] names, int[][] lines) {
        this.sources = sources;
        this.names = names;
        this.lines = lines;
    }

    /** Decodes a map; throws {@link IllegalArgumentException} when it is not a readable version 3 map. */
    public static SourceMapV3 parse(JsonNode root) {
        if (root == null || !root.isObject() || root.path("version").asInt() != 3) {
            throw new IllegalArgumentException("not a version 3 source map");
        }
        if (root.has("sections")) {
            throw new IllegalArgumentException("index maps are not supported");
        }
        JsonNode mappings = root.get("mappings");
        if (mappings == null || !mappings.isString()) {
            throw new IllegalArgumentException("no mappings");
        }
        return new SourceMapV3(strings(root.get("sources")), strings(root.get("names")), decode(mappings.asString()));
    }

    private static String[] strings(JsonNode array) {
        if (array == null || !array.isArray()) {
            return new String[0];
        }
        String[] out = new String[array.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = array.get(i).isString() ? array.get(i).asString() : "";
        }
        return out;
    }

    private static int[][] decode(String mappings) {
        String[] rows = mappings.split(";", -1);
        int[][] lines = new int[rows.length][];
        int source = 0;
        int origLine = 0;
        int origColumn = 0;
        int name = 0;
        int[] value = new int[FIELDS - 1 + 1];
        for (int r = 0; r < rows.length; r++) {
            int[] segments = new int[FIELDS * 4];
            int count = 0;
            int generated = 0;
            String row = rows[r];
            int pos = 0;
            while (pos < row.length()) {
                int fields = 0;
                while (pos < row.length() && row.charAt(pos) != ',') {
                    int shift = 0;
                    int result = 0;
                    int digit;
                    do {
                        if (pos >= row.length()) {
                            throw new IllegalArgumentException("truncated VLQ");
                        }
                        digit = base64(row.charAt(pos++));
                        result += (digit & PAYLOAD) << shift;
                        shift += 5;
                        if (shift > 30) {
                            throw new IllegalArgumentException("VLQ too long");
                        }
                    } while ((digit & CONTINUE) != 0);
                    if (fields >= value.length) {
                        throw new IllegalArgumentException("too many fields");
                    }
                    value[fields++] = (result & 1) == 1 ? -(result >>> 1) : result >>> 1;
                }
                pos++;
                if (fields == 0) {
                    continue;
                }
                generated += value[0];
                if (fields == 2 || fields == 3) {
                    throw new IllegalArgumentException("a segment has two or three fields");
                }
                if (fields == 1) {
                    continue;
                }
                source += value[1];
                origLine += value[2];
                origColumn += value[3];
                int nameIndex = -1;
                if (fields == 5) {
                    name += value[4];
                    nameIndex = name;
                }
                if (count + FIELDS > segments.length) {
                    segments = Arrays.copyOf(segments, segments.length * 2);
                }
                segments[count++] = generated;
                segments[count++] = source;
                segments[count++] = origLine;
                segments[count++] = origColumn;
                segments[count++] = nameIndex;
            }
            lines[r] = Arrays.copyOf(segments, count);
        }
        return lines;
    }

    private static int base64(char c) {
        if (c >= 'A' && c <= 'Z') {
            return c - 'A';
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 26;
        }
        if (c >= '0' && c <= '9') {
            return c - '0' + 52;
        }
        if (c == '+') {
            return 62;
        }
        if (c == '/') {
            return 63;
        }
        throw new IllegalArgumentException("not a Base64 VLQ character");
    }

    /** The last segment at or before the 1-based position of the generated file, or empty when none is. */
    public Optional<Position> lookup(int line, int column) {
        if (line < 1 || line > lines.length || column < 1) {
            return Optional.empty();
        }
        int[] segments = lines[line - 1];
        int target = column - 1;
        int low = 0;
        int high = segments.length / FIELDS - 1;
        int found = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (segments[mid * FIELDS] <= target) {
                found = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        if (found < 0) {
            return Optional.empty();
        }
        int at = found * FIELDS;
        int source = segments[at + 1];
        int name = segments[at + 4];
        if (source < 0 || source >= sources.length) {
            return Optional.empty();
        }
        return Optional.of(new Position(
                sources[source],
                segments[at + 2] + 1,
                segments[at + 3] + 1,
                name >= 0 && name < names.length ? names[name] : null));
    }
}
