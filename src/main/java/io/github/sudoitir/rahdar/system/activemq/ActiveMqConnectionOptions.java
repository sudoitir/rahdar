package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.CredentialSource;
import io.github.sudoitir.openbroker.Credentials;
import io.github.sudoitir.openbroker.NodeSpec;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ConnectionOptions;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.platform.broker.NodeDirectory;
import io.github.sudoitir.rahdar.platform.broker.NodeDirectory.KnownNode;
import io.github.sudoitir.rahdar.system.activemq.internal.persistence.ActiveMqConnectionRepository;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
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
    private final NodeDirectory directory;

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
        return spec(nodes, seconds, storeGroups(clusterId, nodes));
    }

    /**
     * The nodes that share one message store, as the driver reads them: groups split by ';', node ids by ','. A
     * group is the stored nodes that hold one native id in common; a node alone names none.
     */
    private String storeGroups(UUID clusterId, List<NodeSpec> nodes) {
        Set<String> given = nodes.stream().map(n -> n.id().value()).collect(Collectors.toSet());
        List<KnownNode> stored = directory.nodes().stream()
                .filter(n -> n.clusterId().equals(clusterId))
                .sorted(Comparator.comparing(KnownNode::name))
                .toList();
        return ActiveMqPairKey.storedGroups(stored).values().stream()
                .map(group -> group.stream()
                        .map(n -> BrokerGateway.idOf(n.id()).value())
                        .filter(given::contains)
                        .toList())
                .filter(ids -> ids.size() > 1)
                .map(ids -> String.join(",", ids))
                .collect(Collectors.joining(";"));
    }

    /** The spec of declared nodes, shared with the check that registers a cluster. */
    static ClusterSpec spec(List<NodeSpec> nodes, int watchSeconds) {
        return spec(nodes, watchSeconds, "");
    }

    private static ClusterSpec spec(List<NodeSpec> nodes, int watchSeconds, String storeGroups) {
        Map<String, String> options = new LinkedHashMap<>();
        options.put(
                ActiveMqOptions.WATCH_INTERVAL, Duration.ofSeconds(watchSeconds).toString());
        if (!storeGroups.isEmpty()) {
            options.put(ActiveMqOptions.STORE_GROUPS, storeGroups);
        }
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
