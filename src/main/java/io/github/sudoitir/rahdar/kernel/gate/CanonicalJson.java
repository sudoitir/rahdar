package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one written form of an operation's parameters, which a held request is bound to (ADR-0180):
 * object keys sorted by UTF-16 code unit, null members left out, strings NFC-normalized, instants as
 * ISO-8601 UTC, UUIDs in lowercase, enums by name, no whitespace, at most {@value #MAX_BYTES} bytes
 * of UTF-8. Floating-point numbers are refused, because two writers need not agree on them, and so
 * are nulls inside arrays. String escaping follows RFC 8785. The mapper is Rahdar's own and fixed, so
 * the form never changes with the application's JSON settings.
 */
@PluginApi
public final class CanonicalJson {

    public static final int MAX_BYTES = 64 * 1024;

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(EnumFeature.WRITE_ENUMS_USING_TO_STRING)
            .build();

    private CanonicalJson() {}

    /** Forgets how each class is written, so that a plugin's classes are not kept after it is gone. */
    static void clear() {
        MAPPER.clearCaches();
    }

    /**
     * The canonical form of {@code value}, usually an operation's parameter record.
     *
     * @throws IllegalArgumentException naming the JSON Pointer of a float or an array null, or when
     *     the result is larger than {@value #MAX_BYTES} bytes
     */
    public static String write(Object value) {
        String canonical = writeAnySize(value);
        int bytes = canonical.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_BYTES) {
            throw new IllegalArgumentException(
                    "Parameters are " + bytes + " bytes, more than the " + MAX_BYTES + " an operation may carry");
        }
        return canonical;
    }

    /**
     * The same form at any size, for a request that nobody has to store: only one that is held is kept, and only what
     * an approver reads of it is bounded.
     *
     * @throws IllegalArgumentException naming the JSON Pointer of a float or an array null
     */
    public static String writeAnySize(Object value) {
        JsonNode tree = MAPPER.valueToTree(value);
        if (tree == null || tree.isNull()) {
            throw new IllegalArgumentException("Parameters must not be null");
        }
        StringBuilder out = new StringBuilder();
        append(tree, "", out);
        return out.toString();
    }

    /** {@code SHA-256(type ‖ LF ‖ version ‖ LF ‖ canonical)}, over UTF-8. */
    public static byte[] hash(String type, int version, String canonical) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            return sha.digest((type + '\n' + version + '\n' + canonical).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing from this JVM", e);
        }
    }

    private static void append(JsonNode node, String path, StringBuilder out) {
        if (node.isObject()) {
            appendObject(node, path, out);
        } else if (node.isArray()) {
            appendArray(node, path, out);
        } else if (node.isString()) {
            string(nfc(node.stringValue(), path), out);
        } else if (node.isIntegralNumber()) {
            out.append(node.bigIntegerValue());
        } else if (node.isNumber()) {
            throw new IllegalArgumentException(
                    shown(path) + ": floating-point numbers are not allowed; use an integer or a string");
        } else if (node.isBoolean()) {
            out.append(node.booleanValue());
        } else {
            throw new IllegalArgumentException(shown(path) + ": " + node.getNodeType() + " has no canonical form");
        }
    }

    private static void appendObject(JsonNode node, String path, StringBuilder out) {
        List<Map.Entry<String, JsonNode>> members = new ArrayList<>();
        for (Map.Entry<String, JsonNode> member : node.properties()) {
            if (!member.getValue().isNull()) {
                members.add(Map.entry(nfc(member.getKey(), path), member.getValue()));
            }
        }
        members.sort(Map.Entry.comparingByKey());
        out.append('{');
        for (int i = 0; i < members.size(); i++) {
            Map.Entry<String, JsonNode> member = members.get(i);
            if (i > 0) {
                if (member.getKey().equals(members.get(i - 1).getKey())) {
                    throw new IllegalArgumentException(path + "/" + member.getKey() + ": duplicate key after NFC");
                }
                out.append(',');
            }
            string(member.getKey(), out);
            out.append(':');
            append(member.getValue(), path + "/" + member.getKey(), out);
        }
        out.append('}');
    }

    private static void appendArray(JsonNode node, String path, StringBuilder out) {
        out.append('[');
        int i = 0;
        for (JsonNode item : node.values()) {
            if (item.isNull()) {
                throw new IllegalArgumentException(path + "/" + i + ": null is not allowed in an array");
            }
            if (i > 0) {
                out.append(',');
            }
            append(item, path + "/" + i, out);
            i++;
        }
        out.append(']');
    }

    /** The JSON Pointer to show for an error; the document root is {@code /}. */
    private static String shown(String path) {
        return path.isEmpty() ? "/" : path;
    }

    private static String nfc(String value, String path) {
        // code points: a surrogate pair is one supplementary code point, so only an unpaired surrogate is left
        if (value.codePoints().anyMatch(cp -> cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE)) {
            throw new IllegalArgumentException(shown(path) + ": unpaired surrogate");
        }
        return Normalizer.normalize(value, Normalizer.Form.NFC);
    }

    private static void string(String value, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
