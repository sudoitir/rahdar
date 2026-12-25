package io.github.sudoitir.rahdar.kernel.core;

import java.util.Locale;

/** A number with what it counts, as a sentence says it. */
public final class Counts {

    private Counts() {}

    /** "1 message", "18,240 messages". */
    public static String of(long count, String one, String many) {
        return String.format(Locale.ROOT, "%,d %s", count, count == 1 ? one : many);
    }

    public static String messages(long count) {
        return of(count, "message", "messages");
    }
}
