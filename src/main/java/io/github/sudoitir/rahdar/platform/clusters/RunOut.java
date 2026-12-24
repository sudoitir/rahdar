package io.github.sudoitir.rahdar.platform.clusters;

import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * When something that fills up is full, from one reading a day. A date is given only for growth that is steady: most pairs
 * of days must agree on its direction, and the slower and the faster half of them on its speed. One day of heavy load or a
 * clean-up does not move a median.
 */
public final class RunOut {

    /** The days looked at: long enough for four of each weekday, short enough to notice a change. */
    static final int DAYS = 28;

    /** A week, so that a quiet weekend is not taken for the end of growth. */
    static final int FEWEST = 7;

    /** Beyond this a date is a guess. */
    static final Duration HORIZON = Duration.ofDays(90);

    /** The share of day pairs that must have grown. */
    private static final double AGREE = 0.8;

    /** How many times as fast the faster quarter may be as the slower one. */
    private static final double SPREAD = 4;

    /** How much was left to the bound at the end of a day; it is full at zero. */
    public record Left(LocalDate day, double left) {}

    public enum Verdict {
        /** On the date given, if it goes on like this. */
        RUNS_OUT,
        /** At its bound already. */
        FULL,
        /** It does not grow, or so slowly that it lasts beyond the horizon. */
        LASTS,
        /** It grows, but not steadily enough to give a date. */
        UNSTEADY,
        /** Too few days, or none lately. */
        NOT_KNOWN
    }

    /** @param on the day it is full; only for {@link Verdict#RUNS_OUT} */
    public record Outlook(Verdict verdict, @Nullable LocalDate on) {

        private static Outlook of(Verdict verdict) {
            return new Outlook(verdict, null);
        }
    }

    private RunOut() {}

    /** @param days one reading a day, oldest first */
    public static Outlook of(List<Left> days, LocalDate today) {
        List<Left> recent = days.stream()
                .filter(d -> d.day().isAfter(today.minusDays(DAYS)))
                .toList();
        if (recent.isEmpty() || recent.getLast().day().isBefore(today.minusDays(1))) {
            return Outlook.of(Verdict.NOT_KNOWN);
        }
        Left last = recent.getLast();
        if (last.left() <= 0) {
            return Outlook.of(Verdict.FULL);
        }
        if (recent.size() < FEWEST) {
            return Outlook.of(Verdict.NOT_KNOWN);
        }
        List<Double> used = perDay(recent);
        double median = at(used, 0.5);
        if (median <= 0 || last.left() / median > HORIZON.toDays()) {
            return Outlook.of(Verdict.LASTS);
        }
        double grew = used.stream().filter(u -> u > 0).count() / (double) used.size();
        if (grew < AGREE || at(used, 0.75) > SPREAD * at(used, 0.25)) {
            return Outlook.of(Verdict.UNSTEADY);
        }
        // The older days outnumber the last ones, so growth that has stopped still shows in the median of all.
        double lately = at(perDay(recent.subList(recent.size() - FEWEST, recent.size())), 0.5);
        if (lately <= 0) {
            return Outlook.of(Verdict.LASTS);
        }
        if (lately > SPREAD * median || median > SPREAD * lately) {
            return Outlook.of(Verdict.UNSTEADY);
        }
        return new Outlook(Verdict.RUNS_OUT, last.day().plusDays((long) Math.floor(last.left() / median)));
    }

    /** What was used up a day between each two of the days, least first. */
    private static List<Double> perDay(List<Left> days) {
        List<Double> used = new ArrayList<>();
        for (int i = 0; i < days.size(); i++) {
            for (int j = i + 1; j < days.size(); j++) {
                long between =
                        ChronoUnit.DAYS.between(days.get(i).day(), days.get(j).day());
                used.add((days.get(i).left() - days.get(j).left()) / between);
            }
        }
        used.sort(null);
        return used;
    }

    private static double at(List<Double> sorted, double share) {
        return sorted.get((int) Math.round(share * (sorted.size() - 1)));
    }
}
