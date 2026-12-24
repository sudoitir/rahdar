package io.github.sudoitir.rahdar.feature.unused;

import io.github.sudoitir.rahdar.platform.scrape.LastUse.Use;
import io.github.sudoitir.rahdar.platform.scrape.LogEnds.LogEnd;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Whether a topic or a queue is unused. Somebody may delete what this names, so each doubt speaks for the queue: a time that
 * was not watched is {@link Verdict#NOT_KNOWN}, never unused.
 */
final class UnusedRules {

    /** How long nothing may have happened before something counts as unused. A monthly job must fit in. */
    static final Duration QUIET = Duration.ofDays(35);

    /** How old the newest look may be: one is taken every hour. */
    static final Duration FRESH = Duration.ofDays(1);

    enum Verdict {
        USED,
        UNUSED,
        /** It was not watched for long enough, or what would show its use is not counted. */
        NOT_KNOWN
    }

    /**
     * @param since when it was last used, or since when it was watched without any use; null when used now or not known
     * @param everUsed whether {@code since} is a use, rather than the start of the watch
     */
    record Judged(Verdict verdict, @Nullable Instant since, boolean everUsed) {

        private static final Judged USED = new Judged(Verdict.USED, null, false);
        private static final Judged NOT_KNOWN = new Judged(Verdict.NOT_KNOWN, null, false);
    }

    /** Whole words of the name, whether it separates them by signs or by capitals. */
    private static final Pattern DEAD_LETTERS = Pattern.compile(
            "dlq|dead-?letter|expiry-?queue"
                    + "|(?<![a-z0-9])(dlt|dlx|dla|expiry|expired|errors?|failed|failures?|skipped|parked|parking|poison)(?![a-z])");

    private static final Pattern CAPITALS = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])");

    private UnusedRules() {}

    /**
     * Whether a name says that dead letters or expired messages go there. An empty one is no sign that it is not needed, and
     * a broker's settings may name it for one address where Rahdar reads only the defaults.
     */
    static boolean namedForDeadLetters(String name) {
        String words = CAPITALS.matcher(name).replaceAll("-").replaceAll("[^A-Za-z0-9]+", "-");
        return DEAD_LETTERS.matcher(words.toLowerCase(Locale.ROOT)).find()
                || DEAD_LETTERS.matcher(name.toLowerCase(Locale.ROOT)).find();
    }

    /**
     * A queue, or a consumer group's reading of a topic. For the second it says only whether anybody still reads.
     *
     * @param arrivalsSeen whether a message that came would have been seen
     */
    static Judged subscription(@Nullable Use use, long consumersNow, boolean arrivalsSeen, Instant now) {
        if (consumersNow > 0) {
            return Judged.USED;
        }
        if (use == null) {
            return Judged.NOT_KNOWN;
        }
        Instant used = use.usedAt();
        if (used != null && used.isAfter(now.minus(QUIET))) {
            return Judged.USED;
        }
        boolean blind = !use.consumersCounted() || !arrivalsSeen;
        Instant quietFrom = latest(Stream.of(use.watchedSince(), used));
        if (blind
                || use.readAt().isBefore(now.minus(FRESH))
                || Duration.between(quietFrom, use.readAt()).compareTo(QUIET) < 0) {
            return Judged.NOT_KNOWN;
        }
        return new Judged(Verdict.UNUSED, quietFrom, quietFrom.equals(used));
    }

    /** A group the cluster no longer has: what counts is when it was last used. */
    static Judged gone(Instant usedAt, Instant now) {
        return usedAt.isAfter(now.minus(QUIET)) ? Judged.USED : new Judged(Verdict.UNUSED, usedAt, true);
    }

    /**
     * A topic whose readers are known apart from it.
     *
     * @param readers the judgement of every group that reads it; one that still does keeps the topic in use
     */
    static Judged topic(@Nullable LogEnd end, Collection<Judged> readers, Instant now) {
        if (readers.stream().anyMatch(r -> r.verdict() == Verdict.USED)) {
            return Judged.USED;
        }
        if (end == null
                || end.readAt().isBefore(end.watchedSince())
                || end.readAt().isBefore(now.minus(FRESH))) {
            return Judged.NOT_KNOWN;
        }
        Instant quietFrom = latest(Stream.of(end.watchedSince(), end.movedAt()));
        if (Duration.between(quietFrom, end.readAt()).compareTo(QUIET) < 0) {
            return end.movedAt() != null && end.movedAt().equals(quietFrom) ? Judged.USED : Judged.NOT_KNOWN;
        }
        if (readers.stream().anyMatch(r -> r.verdict() == Verdict.NOT_KNOWN)) {
            return Judged.NOT_KNOWN;
        }
        Instant lastRead = latest(readers.stream().filter(Judged::everUsed).map(Judged::since));
        boolean read = lastRead != null && lastRead.isAfter(quietFrom);
        return new Judged(Verdict.UNUSED, read ? lastRead : quietFrom, read || quietFrom.equals(end.movedAt()));
    }

    private static @Nullable Instant latest(Stream<@Nullable Instant> times) {
        return times.filter(Objects::nonNull).max(Instant::compareTo).orElse(null);
    }
}
