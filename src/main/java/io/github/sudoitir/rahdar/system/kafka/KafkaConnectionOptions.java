package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.CredentialSource;
import io.github.sudoitir.openbroker.Credentials;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.NodeSpec;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.ConnectionOptions;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A Kafka cluster is reached at its bootstrap servers, with the security protocol and SASL mechanism it was
 * registered with. The one account is the cluster's DATA credential (a user name and password, or for OAUTHBEARER a
 * token held as the password) or an OAuth client that signs in for its tokens.
 */
@Component
@RequiredArgsConstructor
class KafkaConnectionOptions implements ConnectionOptions {

    /** A static token is offered as valid for this long from each connect. */
    private static final Duration TOKEN_VALIDITY = Duration.ofDays(1);

    private final KafkaConnectionRepository connections;
    private final ConnectionSettingsSource settings;
    private final KafkaRegistrySecrets registrySecrets;
    private final KafkaConnectSecrets connectSecrets;
    private final KafkaOAuthSecrets oauthSecrets;
    private final KafkaOAuthTokens tokens;

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    @Override
    public Entry entry() {
        return Entry.BOOTSTRAP;
    }

    @Override
    @Transactional(readOnly = true)
    public ClusterSpec spec(UUID clusterId, List<NodeSpec> nodes) {
        KafkaConnectionEntity connection = connection(clusterId);
        List<Endpoint> bootstrap = Arrays.stream(
                        connection.getBootstrapServers().split(","))
                .map(server -> new Endpoint(Plane.DATA, KafkaOptions.PROTOCOL, server))
                .toList();
        Map<String, String> options = new HashMap<>();
        options.put(KafkaOptions.SECURITY_PROTOCOL, connection.getSecurityProtocol());
        Optional.ofNullable(connection.getSaslMechanism()).ifPresent(m -> options.put(KafkaOptions.SASL_MECHANISM, m));
        Optional.ofNullable(connection.getClientId()).ifPresent(c -> options.put(KafkaOptions.CLIENT_ID, c));
        KafkaRegistryConfig.put(
                options,
                connection.getRegistryKind(),
                connection.getRegistryUrl(),
                registrySecrets.open(clusterId, connection.getRegistrySecret()));
        KafkaConnectEndpoint.put(
                options, connection.getConnectUrl(), connectSecrets.open(clusterId, connection.getConnectSecret()));
        return new ClusterSpec(nodes, bootstrap, options);
    }

    /** The schema registry and Kafka Connect are dialled by the driver, so their URLs are checked on every connect. */
    @Override
    public Map<String, String> dialedUrls(ClusterSpec spec) {
        Map<String, String> urls = new LinkedHashMap<>();
        String registryUrl = spec.options().get(KafkaOptions.REGISTRY_URL);
        if (KafkaRegistryConfig.blank(registryUrl) != null) {
            urls.put("registryUrl", registryUrl);
        }
        String connectUrl = spec.options().get(KafkaOptions.CONNECT_URL);
        if (KafkaRegistryConfig.blank(connectUrl) != null) {
            urls.put("connectUrl", connectUrl);
        }
        return urls;
    }

    @Override
    public CredentialSource credentials(UUID clusterId) {
        return plane -> {
            CoreConnectionSettings account = settings.coreSettings(clusterId);
            KafkaConnectionEntity connection = connection(clusterId);
            Optional<KafkaOAuthTokens.Client> client = oauthSecrets.client(clusterId, connection, account);
            if (client.isPresent()) {
                return tokens.token(client.get());
            }
            if (KafkaOptions.OAUTHBEARER.equals(connection.getSaslMechanism())) {
                return Credentials.bearerToken(account.password(), Instant.now().plus(TOKEN_VALIDITY));
            }
            return account.hasCredentials()
                    ? Credentials.usernamePassword(account.username(), account.password())
                    : new Credentials.None();
        };
    }

    @Override
    public Optional<TlsBundle> tls(UUID clusterId) {
        CoreConnectionSettings account = settings.coreSettings(clusterId);
        return account.hasTls()
                ? Optional.of(new TlsBundle(account.tlsBundle(), account.verifyHostname()))
                : Optional.empty();
    }

    private KafkaConnectionEntity connection(UUID clusterId) {
        return connections.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
    }
}
