package io.github.sudoitir.rahdar.platform.clusters.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Certificates for broker connections, uploaded or configured. A private key is never returned. */
public final class CertificateViews {

    private static final int MAX_PEM = 1_000_000;

    private CertificateViews() {}

    /** The PEM text of a certificate. */
    public record CertificateContent(
            @Size(max = MAX_PEM) @Schema(
                    description =
                            "PEM of the authorities the brokers' certificates are checked against. Without it, those Java"
                                    + " trusts.",
                    nullable = true)
            String authorities,

            @Size(max = MAX_PEM) @Schema(
                    description = "PEM of the certificate shown to the brokers, followed by its intermediates.",
                    nullable = true)
            String clientCertificate,

            @Size(max = MAX_PEM) @Schema(description = "PEM of the client certificate's private key. Never returned.", nullable = true)
            String privateKey,

            @Schema(description = "Opens an encrypted private key; it is not kept.", nullable = true)
            String privateKeyPassword) {

        @Override
        public String toString() {
            return "CertificateContent[privateKey=" + (privateKey == null ? "none" : SecretRedactor.MASK) + "]";
        }
    }

    public record CreateCertificateRequest(
            @NotBlank @Size(max = 100) @Pattern(
                    regexp = "[A-Za-z0-9][A-Za-z0-9._-]*",
                    message = "Use letters, digits, dots, dashes and underscores.")
            @Schema(requiredMode = REQUIRED, description = "What cluster connections call it, as their tlsBundle.")
            String name,

            @Size(max = MAX_PEM) @Schema(nullable = true) String authorities,
            @Size(max = MAX_PEM) @Schema(nullable = true) String clientCertificate,
            @Size(max = MAX_PEM) @Schema(nullable = true) String privateKey,
            @Schema(nullable = true) String privateKeyPassword) {

        public CertificateContent content() {
            return new CertificateContent(authorities, clientCertificate, privateKey, privateKeyPassword);
        }

        @Override
        public String toString() {
            return "CreateCertificateRequest[name=" + name + ", " + content() + "]";
        }
    }

    public record CertificateFacts(
            @Schema(requiredMode = REQUIRED) String subject,
            @Schema(requiredMode = REQUIRED) String issuer,
            @Schema(requiredMode = REQUIRED) Instant expiresAt,

            @Schema(requiredMode = REQUIRED, description = "SHA-256 of the certificate, in hex.")
            String fingerprint) {}

    public record CertificateView(
            @Schema(nullable = true, description = "Absent for a bundle from the configuration, which only it changes.")
            UUID id,

            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) List<CertificateFacts> authorities,
            @Schema(nullable = true) CertificateFacts client,

            @Schema(nullable = true, description = "When the first of its certificates ends.")
            Instant expiresAt,

            @Schema(nullable = true) Instant updatedAt,

            @Schema(requiredMode = REQUIRED, description = "The clusters whose connection uses it.")
            List<String> clusters) {}
}
