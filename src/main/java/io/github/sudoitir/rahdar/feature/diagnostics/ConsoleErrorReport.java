package io.github.sudoitir.rahdar.feature.diagnostics;

import java.util.List;

/**
 * One console error report after parsing and sanitising: every string is bounded and holds no control character, so
 * none of it can start a log line (ADR-0271).
 */
public record ConsoleErrorReport(
        Kind kind,
        String message,
        List<Frame> frames,
        String route,
        String clientBuild,
        String occurredAt,
        int repeats) {

    /** What the console was reporting. */
    public enum Kind {
        ROUTE,
        UNCAUGHT,
        REJECTION
    }

    /**
     * A stack frame as a browser wrote it. A frame that did not parse has no {@code url}, and its {@code function}
     * holds the whole sanitised text.
     */
    public record Frame(String function, String url, int line, int column) {

        public static Frame unparsed(String text) {
            return new Frame(text, null, 0, 0);
        }

        public boolean parsed() {
            return url != null;
        }

        /** The frame as the line shows it, without the leading {@code at}. */
        public String text() {
            if (!parsed()) {
                return function;
            }
            String where = url + ":" + line + ":" + column;
            return function.isBlank() ? where : function + " (" + where + ")";
        }
    }
}
