package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.AuditDestination.Facts;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.DestinationCreateParams;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.DestinationDeleteParams;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.DestinationResendParams;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.DestinationSkipParams;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.DestinationUpdateParams;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The changes to where the audit trail goes, for the gate. Pausing a destination, pointing it elsewhere, deleting it or
 * leaving an entry out can hide what happens next, approvals included, and so can sending a lot again, which comes first. So
 * these are {@code GATE_INTEGRITY}: a second person is asked as soon as there is any approval policy. Adding one takes no
 * evidence away, but lets somebody else read the whole trail, so it is a change of access.
 */
@Configuration(proxyBeanMethods = false)
class AuditDestinationOperations {

    private static final String UNIT = "audit destinations";
    private static final String SECRETS = "/secrets";

    @Bean
    GatedOperation<DestinationCreateParams> auditDestinationCreateOperation(AuditDestinations destinations) {
        return new OperationDeclaration<>(
                AuditDestinations.CREATE,
                DestinationCreateParams.class,
                Set.of(SECRETS),
                _ -> Set.of(Trait.SETTINGS, Trait.ACCESS_CONTROL),
                _ -> OperationScope.GLOBAL,
                p -> "Send the audit trail to " + p.name() + " at "
                        + p.settings().shownAddress(),
                p -> {
                    List<DisplayRow> rows = rows(null, p.name(), p.kind(), p.enabled(), p.settings(), p.secretNames());
                    if (p.turnsChainOn()) {
                        rows.add(new DisplayRow("Audit chain", "off", "on"));
                    }
                    return rows;
                },
                p -> new Effect(
                        1,
                        UNIT,
                        destinations.stateNow(p),
                        "Everybody who can read there can read every audit record from now on."),
                destinations::replay);
    }

    @Bean
    GatedOperation<DestinationUpdateParams> auditDestinationUpdateOperation(AuditDestinations destinations) {
        return new OperationDeclaration<>(
                AuditDestinations.UPDATE,
                DestinationUpdateParams.class,
                Set.of(SECRETS),
                _ -> Set.of(Trait.SETTINGS, Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY),
                _ -> OperationScope.GLOBAL,
                p -> verb(p.before().enabled(), p.enabled()) + " audit destination "
                        + p.before().name(),
                p -> rows(p.before(), p.name(), p.before().kind(), p.enabled(), p.settings(), p.secretNames()),
                p -> new Effect(
                        1,
                        UNIT,
                        destinations.stateNow(p),
                        p.enabled()
                                ? null
                                : "It gets nothing until it is turned on again. What retention removes until then it never gets."),
                destinations::replay);
    }

    @Bean
    GatedOperation<DestinationDeleteParams> auditDestinationDeleteOperation(AuditDestinations destinations) {
        return new OperationDeclaration<>(
                AuditDestinations.DELETE,
                DestinationDeleteParams.class,
                _ -> Set.of(Trait.SETTINGS, Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY),
                _ -> OperationScope.GLOBAL,
                p -> "Delete audit destination " + p.before().name(),
                p -> List.of(
                        DisplayRow.of("Destination", p.before().name()),
                        DisplayRow.of("Kind", p.before().kind().label()),
                        DisplayRow.of("Address", p.before().settings().shownAddress())),
                p -> new Effect(
                        1,
                        UNIT,
                        destinations.stateNow(p),
                        "It gets no more audit records, not even those that are waiting for it."),
                destinations::replay);
    }

    @Bean
    GatedOperation<DestinationSkipParams> auditDestinationSkipOperation(AuditDestinations destinations) {
        return new OperationDeclaration<>(
                AuditDestinations.SKIP,
                DestinationSkipParams.class,
                _ -> Set.of(Trait.GATE_INTEGRITY),
                _ -> OperationScope.GLOBAL,
                p -> "Leave entry " + p.entry() + " out for audit destination " + p.name(),
                p -> List.of(DisplayRow.of("Destination", p.name()), DisplayRow.of("Entry", Long.toString(p.entry()))),
                p -> new Effect(
                        1,
                        "audit records",
                        destinations.stateNow(p),
                        "The destination never gets this audit record. It is told that one is missing. The record stays"
                                + " in the audit trail."),
                destinations::replay);
    }

    @Bean
    GatedOperation<DestinationResendParams> auditDestinationResendOperation(AuditDestinations destinations) {
        return new OperationDeclaration<>(
                AuditDestinations.RESEND,
                DestinationResendParams.class,
                _ -> Set.of(Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY),
                _ -> OperationScope.GLOBAL,
                p -> "Send audit records since " + p.from() + " again to "
                        + p.before().name(),
                p -> List.of(
                        DisplayRow.of("Destination", p.before().name()),
                        DisplayRow.of("Address", p.before().settings().shownAddress()),
                        DisplayRow.of("Since", p.from().toString()),
                        DisplayRow.of("First entry", p.entry() + ", written at " + p.entryAt()),
                        DisplayRow.of(
                                "Older entries",
                                p.complete() ? "none are missing" : "There may have been more; none are kept to send")),
                p -> new Effect(
                        p.entries(),
                        "audit records",
                        destinations.stateNow(p),
                        "New audit records wait until these have arrived. A receiver that does not look at their numbers"
                                + " has them twice. It also gets those from before it was added, and those that arrive there"
                                + " until this is approved."),
                destinations::replay);
    }

    private static String verb(boolean before, boolean after) {
        if (before == after) {
            return "Change";
        }
        return after ? "Resume" : "Pause";
    }

    private static List<DisplayRow> rows(
            Facts before,
            String name,
            AuditDestinationKind kind,
            boolean enabled,
            AuditDestinationSettings settings,
            List<String> newSecrets) {
        AuditDestinationSettings was = before == null ? null : before.settings();
        List<DisplayRow> rows = new ArrayList<>();
        changed(rows, "Destination", before == null ? null : before.name(), name);
        changed(rows, "Kind", before == null ? null : before.kind().label(), kind.label());
        changed(rows, "Sends", before == null ? null : onOff(before.enabled()), onOff(enabled));
        String from = was == null ? null : was.shownAddress();
        changed(rows, "Address", from, settings.shownAddress());
        changed(rows, "Facility", was == null ? null : text(was.facility()), text(settings.facility()));
        changed(rows, "Structured data id", was == null ? null : was.structuredDataId(), settings.structuredDataId());
        changed(rows, "Own host name", was == null ? null : was.hostname(), settings.hostname());
        changed(rows, "Index", was == null ? null : was.index(), settings.index());
        changed(rows, "User name", was == null ? null : was.username(), settings.username());
        changed(rows, "Source type", was == null ? null : was.sourceType(), settings.sourceType());
        changed(rows, "Also trusts", was == null ? null : certificates(was), certificates(settings));
        newSecrets.forEach(secret -> rows.add(
                AuditDestination.URL_PATH.equals(secret)
                        ? DisplayRow.of("Path of the address", "set anew, not shown")
                        : DisplayRow.of("Secret " + secret, "a new one, not shown")));
        if (rows.isEmpty()) {
            rows.add(DisplayRow.of("Settings", "saved again, unchanged"));
        }
        return rows;
    }

    private static void changed(List<DisplayRow> rows, String label, String from, String to) {
        if (!Objects.equals(from, to)) {
            rows.add(new DisplayRow(label, from, to));
        }
    }

    private static String certificates(AuditDestinationSettings settings) {
        List<String> prints = settings.certificates();
        return prints.isEmpty() ? null : "SHA-256 " + String.join(", ", prints);
    }

    private static String text(Integer number) {
        return number == null ? null : number.toString();
    }

    private static String onOff(boolean on) {
        return on ? "yes" : "no";
    }
}
