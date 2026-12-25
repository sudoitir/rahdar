package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What a policy, and a change of one, says to whoever approves it: in words, and with names for what it covers. */
@Component
@RequiredArgsConstructor
class PolicyRows {

    /** Up to this many names are said in a sentence; above it, only how many there are. */
    private static final int NAMED = 3;

    /** A policy that says nothing. */
    private static final PolicyDraft UNSET =
            new PolicyDraft("", List.of(), List.of(), List.of(), List.of(), 0, 0, 0, false);

    private final ScopeHierarchy scopes;

    /**
     * The fields that differ. {@code before} is {@code null} for a new policy and {@code after} for a deleted one; of
     * those, only what the policy sets is listed.
     */
    List<DisplayRow> changed(PolicyDraft before, PolicyDraft after) {
        return ChangedRows.of(rows(before == null ? UNSET : before, after == null ? UNSET : after)).stream()
                .map(row -> new DisplayRow(
                        row.label(), before == null ? null : row.from(), after == null ? null : row.to()))
                .toList();
    }

    private List<DisplayRow> rows(PolicyDraft before, PolicyDraft after) {
        return List.of(
                row("Name", before, after, PolicyDraft::name),
                row("Operation types", before, after, p -> listed(p.types(), "any")),
                row("Kinds of change", before, after, p -> listed(kinds(p), "any")),
                row("Environments", before, after, p -> listed(environments(p), "any")),
                row("Clusters", before, after, p -> listed(clusters(p), "any")),
                row("Messages or records, at least", before, after, p -> counted(p.minCount())),
                row("Waits at most", before, after, p -> duration(p.ttlSeconds())),
                row("May affect more than approved", before, after, p -> growth(p.tolerancePct())),
                row("Second factor", before, after, p -> p.mfaRequired() ? "required" : "not required"));
    }

    /** Everything a policy says but its name, in one line. */
    String sentence(PolicyDraft policy) {
        return rows(UNSET, policy).stream()
                .skip(1)
                .map(row -> row.label() + ": " + row.to())
                .collect(Collectors.joining("; "));
    }

    /** What it covers, to start a sentence: "Destructive changes in production, from 1,000 messages or records,". */
    String covered(PolicyDraft policy) {
        List<String> kinds = kinds(policy);
        StringBuilder said = new StringBuilder(
                kinds.isEmpty() ? "Changes" : capitalised(String.join(" and ", joined(kinds))) + " changes");
        if (!policy.types().isEmpty()) {
            said.append(" of ").append(few(policy.types(), "types"));
        }
        List<String> places = new ArrayList<>();
        if (!policy.environmentIds().isEmpty()) {
            places.add("in " + few(environments(policy), "environments"));
        }
        if (!policy.clusterIds().isEmpty()) {
            places.add("on " + few(clusters(policy), "clusters"));
        }
        said.append(places.isEmpty() ? " everywhere" : " " + String.join(" ", places));
        if (policy.minCount() > 0) {
            said.append(", from ").append(counted(policy.minCount())).append(" messages or records,");
        }
        return said.toString();
    }

    private static List<String> joined(List<String> values) {
        return values.size() <= 2
                ? values
                : List.of(String.join(", ", values.subList(0, values.size() - 1)), values.getLast());
    }

    private static String few(List<String> names, String what) {
        return names.size() > NAMED ? names.size() + " " + what : String.join(" or ", joined(names));
    }

    private static DisplayRow row(
            String label, PolicyDraft before, PolicyDraft after, Function<PolicyDraft, String> says) {
        return new DisplayRow(label, says.apply(before), says.apply(after));
    }

    private static List<String> kinds(PolicyDraft policy) {
        return policy.traits().stream().map(PolicyRows::kind).toList();
    }

    private static String kind(Trait trait) {
        return switch (trait) {
            case DESTRUCTIVE -> "destructive";
            case BULK -> "bulk";
            case SETTINGS -> "settings";
            case ACCESS_CONTROL -> "access";
            case GATE_INTEGRITY -> "approval";
        };
    }

    private List<String> environments(PolicyDraft policy) {
        return named(policy.environmentIds(), scopes::environmentName);
    }

    private List<String> clusters(PolicyDraft policy) {
        return named(policy.clusterIds(), scopes::clusterName);
    }

    /** By name; what is gone by its id, which is all that is left of it. */
    private static List<String> named(List<UUID> ids, Function<UUID, String> name) {
        return ids.stream()
                .map(id -> Objects.requireNonNullElseGet(name.apply(id), id::toString))
                .sorted()
                .toList();
    }

    private static String listed(List<String> values, String none) {
        return values.isEmpty() ? none : String.join(", ", values);
    }

    private static String growth(int tolerancePct) {
        return tolerancePct == 0 ? "no" : "up to " + tolerancePct + "%";
    }

    private static String capitalised(String text) {
        return text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }

    private static String counted(long count) {
        return String.format(Locale.ROOT, "%,d", count);
    }

    /** In the largest unit that says it exactly. */
    static String duration(int seconds) {
        Duration duration = Duration.ofSeconds(seconds);
        if (seconds % Duration.ofDays(1).toSeconds() == 0) {
            return counted(duration.toDays(), "day");
        }
        if (seconds % Duration.ofHours(1).toSeconds() == 0) {
            return counted(duration.toHours(), "hour");
        }
        if (seconds % Duration.ofMinutes(1).toSeconds() == 0) {
            return counted(duration.toMinutes(), "minute");
        }
        return counted(seconds, "second");
    }

    private static String counted(long count, String unit) {
        return count + " " + unit + (count == 1 ? "" : "s");
    }
}
