package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Seals and opens the secret of a cluster's OAuth client. The plaintext is handed only to the token endpoint the client
 * was stored with; nothing that renders, audits or logs opens it.
 */
@Component
@RequiredArgsConstructor
class KafkaOAuthSecrets {

    /** Additional authenticated data kind, so a blob copied onto another cluster or another field does not open. */
    static final String AAD_KIND = "kafka.oauth";

    private final SecretVault vault;

    byte[] seal(UUID clusterId, String secret) {
        return vault.seal(SecretVault.aad(clusterId, AAD_KIND), secret);
    }

    /**
     * Whether the stored account is the stored OAuth client. A replica of a release without these columns may change the
     * mechanism or store a token and leave them behind: what it stored is then the account.
     */
    static boolean inUse(KafkaConnectionEntity connection, CoreConnectionSettings account) {
        return KafkaOptions.OAUTHBEARER.equals(connection.getSaslMechanism())
                && connection.getOauthTokenUrl() != null
                && connection.getOauthSecret() != null
                && account.password() == null;
    }

    /** The stored OAuth client, when the account is one. */
    Optional<KafkaOAuthTokens.Client> client(
            UUID clusterId, KafkaConnectionEntity connection, CoreConnectionSettings account) {
        return inUse(connection, account)
                ? Optional.of(new KafkaOAuthTokens.Client(
                        connection.getOauthTokenUrl(),
                        connection.getOauthClientId(),
                        vault.open(SecretVault.aad(clusterId, AAD_KIND), connection.getOauthSecret()),
                        connection.getOauthScope(),
                        connection.getOauthExtensions()))
                : Optional.empty();
    }
}
