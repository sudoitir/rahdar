package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** What a change of a policy says to whoever approves it, field by field. */
final class PolicyRows {

    private PolicyRows() {}

    /** The fields that differ. {@code before} is {@code null} for a new policy and {@code after} for a deleted one. */
    static List<DisplayRow> changed(PolicyDraft before, PolicyDraft after) {
        return List.of(
                        row("Name", before, after, PolicyDraft::name),
                        row("Operation types", before, after, p -> listed(p.types(), "any")),
                        row("Operation traits", before, after, p -> traits(p.traits())),
                        row("Environments", before, after, p -> ids(p.environmentIds())),
                        row("Clusters", before, after, p -> ids(p.clusterIds())),
                        row("Messages or records, at least", before, after, p -> Long.toString(p.minCount())),
                        row("Expires after", before, after, p -> duration(p.ttlSeconds())),
                        row("Tolerance", before, after, p -> p.tolerancePct() + " %"),
                        row("Second factor", before, after, p -> p.mfaRequired() ? "required" : "not required"))
                .stream()
                .filter(row -> !Objects.equals(row.from(), row.to()))
                .toList();
    }

    /** Everything a policy says but its name, in one line. */
    static String sentence(PolicyDraft policy) {
        return changed(null, policy).stream()
                .skip(1)
                .map(row -> row.label() + ": " + row.to())
                .collect(Collectors.joining("; "));
    }

    private static DisplayRow row(
            String label, PolicyDraft before, PolicyDraft after, Function<PolicyDraft, String> says) {
        return new DisplayRow(
                label, before == null ? null : says.apply(before), after == null ? null : says.apply(after));
    }

    private static String traits(List<Trait> traits) {
        return listed(traits.stream().map(Trait::name).toList(), "any");
    }

    private static String ids(List<UUID> ids) {
        return listed(ids.stream().map(UUID::toString).toList(), "any");
    }

    private static String listed(List<String> values, String none) {
        return values.isEmpty() ? none : String.join(", ", values);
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
