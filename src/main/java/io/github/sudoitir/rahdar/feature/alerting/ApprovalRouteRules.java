package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRoute.Facts;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What a route has to meet, and what it says to whoever approves it. */
@Component
@RequiredArgsConstructor
class ApprovalRouteRules {

    static final int MAX_LIMITS = 200;

    private final ClusterEnvironmentIndex clusters;

    /**
     * Why the route cannot be stored, naming the field.
     *
     * @param before what it says now, or {@code null}. A cluster or environment it names already may stay although it is
     *     gone: dropping it could widen the route
     */
    Optional<String> problem(Facts after, Facts before) {
        if (after.events().isEmpty()) {
            return Optional.of("events: choose at least one.");
        }
        if (after.content() == null) {
            return Optional.of("content: choose SUMMARY or MINIMAL.");
        }
        if (after.environmentIds().size() > MAX_LIMITS || after.clusterIds().size() > MAX_LIMITS) {
            return Optional.of("environmentIds, clusterIds: at most " + MAX_LIMITS + " each.");
        }
        return unknown(
                        "environmentIds",
                        after.environmentIds(),
                        before == null ? List.of() : before.environmentIds(),
                        clusters::environmentName)
                .or(() -> unknown(
                        "clusterIds",
                        after.clusterIds(),
                        before == null ? List.of() : before.clusterIds(),
                        clusters::clusterName));
    }

    private static Optional<String> unknown(
            String field, List<UUID> chosen, List<UUID> before, Function<UUID, String> nameOf) {
        return chosen.stream()
                .filter(id -> !before.contains(id) && nameOf.apply(id) == null)
                .findFirst()
                .map(id -> field + ": " + id + " is not known here.");
    }

    /** What differs, below the channel. {@code before} is {@code null} for a new route and {@code after} for a deleted one. */
    List<DisplayRow> rows(String channel, Facts before, Facts after) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of("Channel", channel));
        add(rows, "Told when a request is", before, after, ApprovalRouteRules::events);
        add(rows, "Told", before, after, ApprovalRouteRules::content);
        add(rows, "Environments", before, after, this::environments);
        add(rows, "Clusters", before, after, this::clusters);
        add(
                rows,
                "Silent while this plugin decides",
                before,
                after,
                route -> Objects.requireNonNullElse(route.standsAsideFor(), "none"));
        return rows;
    }

    private static void add(
            List<DisplayRow> rows, String label, Facts before, Facts after, Function<Facts, String> says) {
        String was = before == null ? null : says.apply(before);
        String is = after == null ? null : says.apply(after);
        ChangedRows.add(rows, label, was, is);
    }

    /** Everything a route tells, in one line. */
    String says(Facts route) {
        return "when a request is " + events(route) + "; " + content(route)
                + (route.environmentIds().isEmpty() ? "" : "; environments: " + environments(route))
                + (route.clusterIds().isEmpty() ? "" : "; clusters: " + clusters(route));
    }

    private static String events(Facts route) {
        return route.events().stream()
                .map(event -> event.name().toLowerCase(Locale.ROOT).replace('_', ' '))
                .collect(Collectors.joining(", "));
    }

    private static String content(Facts route) {
        return route.content() == ApprovalNoticeContent.SUMMARY
                ? "what is asked, by whom and where"
                : "only that there is a request";
    }

    private String environments(Facts route) {
        return names(route.environmentIds(), clusters::environmentName);
    }

    private String clusters(Facts route) {
        return names(route.clusterIds(), clusters::clusterName);
    }

    private static String names(List<UUID> ids, Function<UUID, String> nameOf) {
        return ids.isEmpty()
                ? "any"
                : ids.stream()
                        .map(id -> Objects.requireNonNullElseGet(nameOf.apply(id), id::toString))
                        .sorted()
                        .collect(Collectors.joining(", "));
    }

    /** Whether somebody who is told something today would no longer be, or would be told less. */
    static boolean silences(Facts before, Facts after) {
        return before != null
                && (after == null
                        || !after.events().containsAll(before.events())
                        || narrower(before.environmentIds(), after.environmentIds())
                        || narrower(before.clusterIds(), after.clusterIds())
                        || (before.content() == ApprovalNoticeContent.SUMMARY
                                && after.content() == ApprovalNoticeContent.MINIMAL)
                        || (after.standsAsideFor() != null
                                && !after.standsAsideFor().equals(before.standsAsideFor())));
    }

    private static boolean narrower(List<UUID> before, List<UUID> after) {
        return !after.isEmpty() && (before.isEmpty() || !after.containsAll(before));
    }
}
