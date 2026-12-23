package io.github.sudoitir.rahdar.kernel.auditfeed;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds.HoldReleaseParams;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Releasing a legal hold, for the gate. It is {@code DESTRUCTIVE}, because the records it kept can be deleted from then
 * on, and {@code GATE_INTEGRITY}, because the audit trail is what shows how approvals were used: so a second person is
 * asked as soon as there is any approval policy, and nobody has to think of naming this operation in one.
 */
@Configuration(proxyBeanMethods = false)
class HoldOperations {

    static final Set<Trait> TRAITS = Set.of(Trait.DESTRUCTIVE, Trait.GATE_INTEGRITY);

    @Bean
    GatedOperation<HoldReleaseParams> legalHoldReleaseOperation(LegalHolds holds, LegalHoldStore store) {
        return new OperationDeclaration<>(
                LegalHolds.RELEASE,
                HoldReleaseParams.class,
                _ -> TRAITS,
                _ -> OperationScope.GLOBAL,
                p -> summary(store.get(p.holdId()).orElse(null)),
                p -> rows(store.get(p.holdId()).orElse(null), p.reason()),
                p -> new Effect(
                        1,
                        "legal holds",
                        holds.stateNow(p),
                        "The next purge of the audit trail may delete the records that only this hold keeps."),
                holds::replay);
    }

    record ReleaseInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the hold.")
            UUID holdId,

            @Schema(requiredMode = REQUIRED, description = "Why it is released, up to 1000 characters.")
            String reason) {}

    @Bean
    PublishedOperation<ReleaseInput, HoldReleaseParams> publishedLegalHoldRelease(LegalHolds holds) {
        return new PublishedDeclaration<>(
                HoldReleaseParams.class,
                ReleaseInput.class,
                "Releases a legal hold. Retention may then delete the audit records it kept.",
                i -> holds.planRelease(i.holdId(), i.reason()));
    }

    /** Without the reason: a summary goes into notices and lists. */
    private static String summary(LegalHold hold) {
        return hold == null
                ? "Release a legal hold"
                : "Release the legal hold " + hold.placedByUsername() + " placed on "
                        + hold.placedAt().atOffset(ZoneOffset.UTC).toLocalDate();
    }

    private static List<DisplayRow> rows(LegalHold hold, String reason) {
        List<DisplayRow> rows = new ArrayList<>();
        if (hold != null) {
            rows.add(DisplayRow.of("Placed by", hold.placedByUsername() + ", " + hold.placedAt()));
            rows.add(DisplayRow.of("Placed because", hold.reason()));
            AuditHold covers = hold.records();
            kept(rows, "Keeps records from", covers.from());
            kept(rows, "Keeps records to", covers.to());
            kept(
                    rows,
                    "Keeps records of cluster",
                    hold.clusterName() == null ? covers.clusterId() : hold.clusterName());
            kept(rows, "Keeps records of user", covers.username());
            kept(rows, "Keeps records of action", covers.action());
            kept(rows, "Keeps records about type", covers.targetType());
            kept(rows, "Keeps records about", covers.targetName());
        }
        rows.add(DisplayRow.of("Released because", reason));
        return rows;
    }

    private static void kept(List<DisplayRow> rows, String label, Object value) {
        if (value != null) {
            rows.add(new DisplayRow(label, value.toString(), null));
        }
    }
}
