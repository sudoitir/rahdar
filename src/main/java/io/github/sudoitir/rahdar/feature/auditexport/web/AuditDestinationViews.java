package io.github.sudoitir.rahdar.feature.auditexport.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.feature.auditexport.AuditDestination;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinationKind;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinationSettings;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.Resend;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.Status;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.TestResult;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.Delivery;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The wire shapes of the audit destinations API. */
public final class AuditDestinationViews {

    private AuditDestinationViews() {}

    public record AuditDestinationRequest(
            @NotNull @Schema(requiredMode = REQUIRED) String name,

            @NotNull @Schema(requiredMode = REQUIRED, description = "It cannot be changed later.")
            AuditDestinationKind kind,

            @NotNull @Schema(requiredMode = REQUIRED, description = "False pauses it: it stays where it is.")
            Boolean enabled,

            @NotNull @Schema(requiredMode = REQUIRED) AuditDestinationSettings settings,

            @Schema(
                    nullable = true,
                    description = "By name: signingKey for a webhook, token for Splunk, apiKey or password for"
                            + " Elasticsearch, none for syslog. One that is left out stays as it is, unless the host, the port"
                            + " or the trusted certificates change or the address is given with a path: then it is needed"
                            + " again.")
            Map<String, String> secrets) {

        AuditDestinations.Request toRequest() {
            return new AuditDestinations.Request(name, kind, enabled, settings, secrets);
        }

        /** The secrets are never printed. */
        @Override
        public String toString() {
            return "AuditDestinationRequest[name=" + name + ", kind=" + kind + "]";
        }
    }

    public record AuditDestinationSkipRequest(
            @NotNull @Schema(requiredMode = REQUIRED, description = "The entry the destination refuses now: refusedEntry.")
            Long entry) {}

    public record AuditDestinationResendRequest(
            @NotNull @Schema(requiredMode = REQUIRED, description = "Everything written at this time or later is sent again.")
            Instant from) {}

    public record AuditDestinationResendView(
            @Schema(requiredMode = REQUIRED, description = "The number of the first entry that is sent again.")
            long firstEntry,

            @Schema(requiredMode = REQUIRED, description = "When that audit record was written.")
            Instant firstAt,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "How many entries those are, up to the newest that the destination has: ones it gets a second"
                                    + " time, and any from before it was added.")
            long entries,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "False when the audit chain may not have all that was recorded since then: retention removed"
                                    + " it, or the chain began later.")
            boolean complete) {

        static AuditDestinationResendView of(Resend resend) {
            return new AuditDestinationResendView(
                    resend.firstEntry(), resend.firstAt(), resend.entries(), resend.complete());
        }
    }

    public record AuditDestinationView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) AuditDestinationKind kind,
            @Schema(requiredMode = REQUIRED) boolean enabled,

            @Schema(requiredMode = REQUIRED, description = "The address has its scheme, host and port only.")
            AuditDestinationSettings settings,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether the address has a path or a query, which is kept as a secret.")
            boolean hasPath,

            @Schema(requiredMode = REQUIRED, description = "The names of the secrets that are stored.")
            List<String> secretsSet,

            @Schema(requiredMode = REQUIRED) Instant createdAt,
            @Schema(requiredMode = REQUIRED) Instant updatedAt,
            @Schema(requiredMode = REQUIRED) AuditDestinationDeliveryView delivery) {

        static AuditDestinationView of(Status status) {
            AuditDestination d = status.destination();
            return new AuditDestinationView(
                    d.id(),
                    d.name(),
                    d.kind(),
                    d.enabled(),
                    d.settings(),
                    d.hasPath(),
                    d.credentialNames(),
                    d.createdAt(),
                    d.updatedAt(),
                    AuditDestinationDeliveryView.of(status));
        }
    }

    public record AuditDestinationDeliveryView(
            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Whether the receiver confirms what it gets. Syslog has no confirmation: delivered means"
                                    + " written to the connection.")
            boolean confirmed,

            @Schema(requiredMode = REQUIRED, description = "The number of the last entry that was delivered.")
            long deliveredEntry,

            @Schema(requiredMode = REQUIRED, description = "How many entries of the chain are waiting.")
            long waitingEntries,

            @Schema(
                    nullable = true,
                    description = "When the oldest entry it does not have was written; null when there is none.")
            Instant waitingSince,

            @Schema(
                    nullable = true,
                    description =
                            "When retention may remove the oldest entry it does not have, which is then lost for it;"
                                    + " null when none waits or entries are kept for ever.")
            Instant keptUntil,

            @Schema(nullable = true, description = "When something was last delivered.")
            Instant deliveredAt,

            @Schema(requiredMode = REQUIRED, description = "How often in a row it failed. It is tried again by itself.")
            int failures,

            @Schema(nullable = true) String lastError,

            @Schema(nullable = true, description = "When it is tried again; null when nothing failed.")
            Instant nextAttemptAt,

            @Schema(
                    nullable = true,
                    description =
                            "The entry the receiver refused when it was sent alone, with an answer that blames its"
                                    + " content. Everything after it waits until the receiver takes it or it is left out."
                                    + " Null when the receiver is not well or refuses the credentials.")
            Long refusedEntry) {

        static AuditDestinationDeliveryView of(Status status) {
            AuditDestination d = status.destination();
            Optional<Delivery> delivery = status.delivery();
            return new AuditDestinationDeliveryView(
                    d.kind() != AuditDestinationKind.SYSLOG,
                    d.cursor(),
                    Math.max(0, status.head() - d.cursor()),
                    status.waitingSince(),
                    status.keptUntil(),
                    delivery.map(Delivery::deliveredAt).orElse(null),
                    delivery.map(Delivery::failures).orElse(0),
                    delivery.map(Delivery::lastError).orElse(null),
                    delivery.filter(x -> x.failures() > 0)
                            .map(Delivery::nextAttemptAt)
                            .orElse(null),
                    status.refusedEntry());
        }
    }

    public record AuditDestinationTestView(
            @Schema(requiredMode = REQUIRED, description = "For syslog, that it was written to the connection.")
            boolean sent,

            @Schema(
                    nullable = true,
                    description = "ADDRESS, CERTIFICATE, CONNECTION, REFUSED or TIMEOUT; null when it was sent.")
            String reason,

            @Schema(nullable = true) String message) {

        static AuditDestinationTestView of(TestResult result) {
            return new AuditDestinationTestView(result.sent(), result.reason(), result.message());
        }
    }
}
