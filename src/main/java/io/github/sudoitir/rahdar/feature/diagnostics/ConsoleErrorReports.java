package io.github.sudoitir.rahdar.feature.diagnostics;

import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorReport.Frame;
import io.github.sudoitir.rahdar.feature.diagnostics.ConsoleErrorReport.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Parses and sanitises a console error report, and reads the browser from a {@code User-Agent} (ADR-0271). */
public final class ConsoleErrorReports {

    public static final int MAX_BODY_BYTES = 32_768;
    static final int MAX_MESSAGE = 1_000;
    static final int MAX_FRAMES = 50;
    static final int MAX_FRAME = 500;
    static final int MAX_ROUTE = 512;
    static final int MAX_BUILD = 64;
    static final int MAX_USER_AGENT = 256;
    static final int MAX_REPEATS = 10_000;

    private static final Pattern V8_NAMED = Pattern.compile("^\\s*at\\s+(.+?)\\s+\\((.+):(\\d{1,9}):(\\d{1,9})\\)$");
    private static final Pattern V8_BARE = Pattern.compile("^\\s*at\\s+([^\\s()]+):(\\d{1,9}):(\\d{1,9})$");
    private static final Pattern GECKO = Pattern.compile("^(.*?)@(.+):(\\d{1,9}):(\\d{1,9})$");
    private static final Pattern EDGE = Pattern.compile("Edg(?:e|A|iOS)?/(\\d+)");
    private static final Pattern FIREFOX = Pattern.compile("(?:Firefox|FxiOS)/(\\d+)");
    private static final Pattern CHROME = Pattern.compile("Chrome/(\\d+)");
    private static final Pattern SAFARI = Pattern.compile("Version/(\\d+)[.\\d]* (?:Mobile/\\S+ )?Safari/");

    private ConsoleErrorReports() {}

    /** A body that is not a valid report; {@code field} names the member at fault. */
    public static final class InvalidReportException extends RuntimeException {

        private final transient String field;

        public InvalidReportException(String field, String message) {
            super(message);
            this.field = field;
        }

        public String field() {
            return field;
        }
    }

    /** Builds the report from a parsed body; unknown members are ignored. */
    public static ConsoleErrorReport parse(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidReportException("body", "The body must be a JSON object.");
        }
        String kindText = text(body, "kind");
        if (kindText == null) {
            throw new InvalidReportException("kind", "kind is required.");
        }
        Kind kind;
        try {
            kind = Kind.valueOf(kindText);
        } catch (IllegalArgumentException e) {
            throw new InvalidReportException("kind", "kind must be ROUTE, UNCAUGHT or REJECTION.");
        }
        String message = text(body, "message");
        if (message == null || message.isBlank()) {
            throw new InvalidReportException("message", "message is required.");
        }
        String route = text(body, "route");
        if (route != null) {
            int cut = firstOf(route, '?', '#');
            route = sanitise(cut < 0 ? route : route.substring(0, cut), MAX_ROUTE, false);
        }
        return new ConsoleErrorReport(
                kind,
                sanitise(message, MAX_MESSAGE, true),
                frames(text(body, "stack")),
                route == null || route.isBlank() ? null : route,
                blankToNull(sanitise(text(body, "clientBuild"), MAX_BUILD, false)),
                blankToNull(sanitise(text(body, "occurredAt"), 40, false)),
                repeats(body.get("repeats")));
    }

    /**
     * Removes control, line and paragraph separator characters (a space instead, in a message so words stay apart)
     * and cuts to {@code max} code points, appending an ellipsis when cut.
     */
    public static String sanitise(String text, int max, boolean spaceForControl) {
        if (text == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(Math.min(text.length(), max + 1));
        int kept = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isLineBreaking(cp)) {
                if (!spaceForControl) {
                    continue;
                }
                cp = ' ';
            }
            if (kept == max) {
                return out.append('\u2026').toString();
            }
            out.appendCodePoint(cp);
            kept++;
        }
        return out.toString();
    }

    private static boolean isLineBreaking(int cp) {
        int type = Character.getType(cp);
        return type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR;
    }

    /** The family and major version of the four browsers the console supports, else {@code unknown browser}. */
    public static String browser(String userAgent) {
        if (userAgent == null) {
            return "unknown browser";
        }
        if (userAgent.contains("OPR/") || userAgent.contains("Opera")) {
            return "unknown browser";
        }
        String edge = major(EDGE, userAgent);
        if (edge != null) {
            return "Edge " + edge;
        }
        String firefox = major(FIREFOX, userAgent);
        if (firefox != null) {
            return "Firefox " + firefox;
        }
        String chrome = major(CHROME, userAgent);
        if (chrome != null) {
            return "Chrome " + chrome;
        }
        String safari = major(SAFARI, userAgent);
        return safari != null ? "Safari " + safari : "unknown browser";
    }

    private static String major(Pattern pattern, String userAgent) {
        Matcher m = pattern.matcher(userAgent);
        return m.find() ? m.group(1) : null;
    }

    private static List<Frame> frames(String stack) {
        List<Frame> frames = new ArrayList<>();
        if (stack == null) {
            return frames;
        }
        for (String raw : stack.split("\n", -1)) {
            if (frames.size() == MAX_FRAMES) {
                break;
            }
            String line = sanitise(raw, MAX_FRAME, false).strip();
            if (line.startsWith("at ") || line.contains("@")) {
                frames.add(frame(line));
            }
        }
        return frames;
    }

    static Frame frame(String line) {
        Matcher m = V8_NAMED.matcher(line);
        if (m.matches()) {
            return new Frame(m.group(1), m.group(2), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)));
        }
        m = V8_BARE.matcher(line);
        if (m.matches()) {
            return new Frame("", m.group(1), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        }
        m = GECKO.matcher(line);
        if (m.matches()) {
            return new Frame(m.group(1), m.group(2), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)));
        }
        return Frame.unparsed(line.startsWith("at ") ? line.substring(3) : line);
    }

    private static int repeats(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return 0;
        }
        return (int) Math.max(0, Math.min(MAX_REPEATS, node.asLong()));
    }

    private static String text(JsonNode body, String member) {
        JsonNode node = body.get(member);
        return node != null && node.isString() ? node.asString() : null;
    }

    private static int firstOf(String text, char a, char b) {
        int x = text.indexOf(a);
        int y = text.indexOf(b);
        return x < 0 ? y : y < 0 ? x : Math.min(x, y);
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
