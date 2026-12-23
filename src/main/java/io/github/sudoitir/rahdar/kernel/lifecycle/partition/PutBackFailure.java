package io.github.sudoitir.rahdar.kernel.lifecycle.partition;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * That a partition whose drop was interrupted could not be put back. It is kept in the comment of its table, so every
 * instance knows it, also after a restart. Without the comment it is tried again at once.
 *
 * @param times how often in a row
 * @param at when it was tried last
 * @param reason what the database said, without the values of a row
 */
record PutBackFailure(int times, Instant at, String reason) {

    private static final String MARK = "not put back";
    private static final int LONGEST_REASON = 300;

    /** What {@code comment} says; null when it says something else. */
    static PutBackFailure of(String comment) {
        String[] parts = comment == null ? new String[0] : comment.split("\\|", 4);
        if (parts.length != 4 || !parts[0].equals(MARK)) {
            return null;
        }
        try {
            return new PutBackFailure(Integer.parseInt(parts[1]), Instant.parse(parts[2]), parts[3]);
        } catch (NumberFormatException | DateTimeParseException _) {
            return null;
        }
    }

    /** One more failure after {@code before}, which may be null. The first line of a database error has no values. */
    static PutBackFailure after(PutBackFailure before, Instant at, Throwable cause) {
        String reason = String.valueOf(cause.getMessage())
                .lines()
                .findFirst()
                .orElse("")
                .strip();
        return new PutBackFailure(
                before == null ? 1 : before.times() + 1,
                at,
                reason.substring(0, Math.min(reason.length(), LONGEST_REASON)));
    }

    String comment() {
        return String.join("|", MARK, Integer.toString(times), at.toString(), reason);
    }

    /** When it is tried again: two hours after the first failure, and twice as long after each further one, up to a day. */
    Instant again() {
        return at.plus(Duration.ofHours(Math.min(24, 1L << Math.clamp(times, 1, 5))));
    }
}
