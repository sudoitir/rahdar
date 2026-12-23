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

    /** The days of {@link #QUIET} that may lack samples, such as while Rahdar was being upgraded. */
    static final int DAYS_MISSED = 2;

    /** How old the newest look at a topic may be: it is taken every hour. */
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

    /** A whole word of the name, so that {@code deadline} and {@code expirydate} are not among them. */
    private static final Pattern DEAD_LETTERS = Pattern.compile(
            "(?<![a-z0-9])(dlq|dlt|dlx|dla|dead[-_.]?letters?|expiry|expired)(?![a-z])|expiryqueue|deadletterqueue");

    private UnusedRules() {}

    /**
     * Whether a name says that dead letters or expired messages go there. An empty one is no sign that it is not needed, and
     * a broker's settings may name it for one address where Rahdar reads only the defaults.
     */
    static boolean namedForDeadLetters(String name) {
        return DEAD_LETTERS.matcher(name.toLowerCase(Locale.ROOT)).find();
    }

    /** A queue, or a consumer group's reading of a topic. For the second it says only whether anybody still reads. */
    static Judged subscription(@Nullable Use use, long consumersNow, boolean group, Instant now) {
        if (consumersNow > 0) {
            return Judged.USED;
        }
        if (use == null) {
            return Judged.NOT_KNOWN;
        }
        Instant last = latest(Stream.of(use.arrivedAt(), use.readAt()));
        Instant limit = now.minus(QUIET);
        if (last != null && last.isAfter(limit)) {
            return Judged.USED;
        }
        boolean blind = !group && !use.arrivalsCounted();
        boolean watched = use.watchedSince() != null
                && !use.watchedSince().isAfter(limit)
                && use.daysWatched()
                        >= Duration.between(use.watchedSince(), now).toDays() - DAYS_MISSED;
        if (blind || !watched) {
            return Judged.NOT_KNOWN;
        }
        return new Judged(Verdict.UNUSED, last == null ? use.watchedSince() : last, last != null);
    }

    /** A group the cluster no longer has: what counts is when it last read. */
    static Judged gone(Instant readAt, Instant now) {
        return readAt.isAfter(now.minus(QUIET)) ? Judged.USED : new Judged(Verdict.UNUSED, readAt, true);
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
