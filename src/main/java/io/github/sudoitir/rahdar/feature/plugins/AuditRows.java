package io.github.sudoitir.rahdar.feature.plugins;

import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditChainDifference;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditDestinationAfter;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditEffect;
import io.github.sudoitir.rahdar.kernel.audit.AuditSwitch.AuditOutlook;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What a request to stop a plugin says about the audit trail to whoever approves it. */
final class AuditRows {

    /** The most of anything that is listed one by one. */
    private static final int SHOWN = 20;

    private AuditRows() {}

    static List<DisplayRow> of(AuditOutlook outlook) {
        if (outlook.effect() == AuditEffect.PAUSE) {
            return List.of(DisplayRow.of(
                    "Audit trail", "the plugin's chain and destinations stand still; no audit record is deleted"));
        }
        List<DisplayRow> rows = new ArrayList<>();
        boolean moves = outlook.effect() == AuditEffect.SWITCH;
        rows.add(DisplayRow.of(
                "Audit trail",
                moves
                        ? "goes on without the plugin, from entry %,d of its chain".formatted(outlook.chainEntries())
                        : "the plugin's chain and its destinations end"));
        if (moves) {
            rows.add(DisplayRow.of(
                    "No way back", "only a database backup from before brings the plugin's audit records back to it"));
        }
        rows.add(DisplayRow.of("Holds", holds(outlook)));
        if (moves) {
            destinations(outlook, rows);
            if (outlook.replaces() != null) {
                rows.add(DisplayRow.of(
                        "Audit chain here",
                        "is replaced; its last entry was " + outlook.replaces().entry() + " with the hash "
                                + outlook.replaces().hash()));
            }
            if (outlook.differences() != null) {
                rows.add(DisplayRow.of(
                        "Chain does not verify",
                        "%,d findings, the first at entry %,d: %s Every later verification finds them too"
                                .formatted(
                                        outlook.differences().count(),
                                        outlook.differences().entry(),
                                        outlook.differences().first())));
                list(
                        rows,
                        "Also in the chain",
                        outlook.differences().kinds().stream()
                                .map(AuditChainDifference::text)
                                .filter(text ->
                                        !text.equals(outlook.differences().first())));
            }
            list(rows, "Role gains", outlook.gains().stream().map(g -> g.role() + ": " + g.permission()));
            list(
                    rows,
                    "Loses access",
                    outlook.losses().stream()
                            .map(l -> (l.token() ? "API token " : "Role ") + l.holder() + ": "
                                    + String.join(", ", l.permissions())));
            list(
                    rows,
                    "Policy also holds",
                    outlook.policies().stream()
                            .filter(p -> !p.added().isEmpty())
                            .map(p -> p.policy() + ": " + String.join(", ", p.added())));
            list(
                    rows,
                    "Policy may not hold",
                    outlook.policies().stream()
                            .filter(p -> !p.onlyWith().isEmpty())
                            .map(p -> p.policy() + ": only a change with the trait "
                                    + String.join(" or ", p.onlyWith())));
            if (outlook.policiesElsewhere() != null) {
                rows.add(DisplayRow.of(
                        "Not held any more",
                        "policies of the plugin " + outlook.policiesElsewhere()
                                + " name the old operations and have to be changed there"));
            }
        }
        list(rows, "Nobody is alerted", outlook.alertChannels().stream().map(c -> c + " hears nothing afterwards"));
        list(rows, "Not carried over", outlook.notCarried().stream());
        return rows;
    }

    private static String holds(AuditOutlook outlook) {
        if (outlook.activeHolds() == null) {
            return outlook.effect() == AuditEffect.KEEP_HOLDS
                    ? "not known, because the plugin is not running: everything written until then is held"
                    : "not known";
        }
        return outlook.activeHolds() == 0 ? "none" : outlook.activeHolds() + " stay as legal holds";
    }

    private static void destinations(AuditOutlook outlook, List<DisplayRow> rows) {
        list(rows, "Destination", outlook.destinations().stream().map(AuditRows::destination));
    }

    private static String destination(AuditDestinationAfter d) {
        String lost = d.lost() > 0 ? "; %,d entries are lost to it".formatted(d.lost()) : "";
        return d.name() + " at " + d.address()
                + (d.paused() ? ", paused: " + d.pausedBecause() : ", goes on where it is") + lost
                + (d.mayRepeat() ? "; its last batch may arrive twice, under other document ids" : "");
    }

    private static void list(List<DisplayRow> rows, String label, Stream<String> values) {
        List<String> all = values.toList();
        all.stream().limit(SHOWN).forEach(value -> rows.add(DisplayRow.of(label, value)));
        if (all.size() > SHOWN) {
            rows.add(DisplayRow.of(
                    label,
                    "and " + (all.size() - SHOWN) + " more: "
                            + all.stream().skip(SHOWN).limit(SHOWN).collect(Collectors.joining("; "))));
        }
    }
}
