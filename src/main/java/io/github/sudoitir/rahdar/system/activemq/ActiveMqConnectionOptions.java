package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.CredentialSource;
import io.github.sudoitir.openbroker.Credentials;
import io.github.sudoitir.openbroker.NodeSpec;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.ConnectionOptions;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.system.activemq.internal.persistence.ActiveMqConnectionRepository;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * An ActiveMQ Classic cluster is its declared nodes: each one's OpenWire and Jolokia endpoints are the stored node's.
 * One account serves both planes.
 */
@Component
@RequiredArgsConstructor
class ActiveMqConnectionOptions implements ConnectionOptions {

    /** How often the cluster is read when the operator did not say. */
    static final int DEFAULT_WATCH_SECONDS = 10;

    private final ActiveMqConnectionRepository connections;
    private final ConnectionSettingsSource settings;

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public Entry entry() {
        return Entry.DECLARED_NODES;
    }

    @Override
    @Transactional(readOnly = true)
    public ClusterSpec spec(UUID clusterId, List<NodeSpec> nodes) {
        int seconds = connections
                .findById(clusterId)
                .orElseThrow(() -> new NotFoundException("cluster", clusterId))
                .getWatchIntervalSeconds();
        return spec(nodes, seconds);
    }

    /** The spec of declared nodes, shared with the check that registers a cluster. */
    static ClusterSpec spec(List<NodeSpec> nodes, int watchSeconds) {
        Map<String, String> options = new LinkedHashMap<>();
        options.put(
                ActiveMqOptions.WATCH_INTERVAL, Duration.ofSeconds(watchSeconds).toString());
        return new ClusterSpec(nodes, List.of(), options);
    }

    @Override
    public CredentialSource credentials(UUID clusterId) {
        return plane -> {
            CoreConnectionSettings account = settings.coreSettings(clusterId);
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
}
