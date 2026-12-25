package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.BrokerSystem;
import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.ConnectionReport;
import io.github.sudoitir.openbroker.CredentialSource;
import io.github.sudoitir.openbroker.Credentials;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.NodeOutcome;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.access.Capability;
import io.github.sudoitir.openbroker.access.Remedy;
import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import io.github.sudoitir.openbroker.kafka.connect.ConnectCatalog;
import io.github.sudoitir.openbroker.kafka.schema.SchemaCatalog;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import io.github.sudoitir.rahdar.platform.broker.ConnectionOptions.TlsBundle;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaOAuth;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.Connection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.KafkaConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessRemedy;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ConnectionCheck;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.EndpointReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.Failure;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KafkaConnectionDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeVersion;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.Quorum;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.VersionFound;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers Kafka clusters (ADR-0219): reaches every broker through the driver once, names each one's outcome, and
 * classifies a failure by its cause with the next action. Nothing is stored by a check.
 */
@Component
@RequiredArgsConstructor
class KafkaRegistrar implements ClusterRegistrar {

    /** The attribute the driver puts on every node it describes: the cluster's own id. */
    /** The cause of a check that failed because the bootstrap server answered and the brokers it named did not. */
    static final String ADVERTISED_UNREACHABLE = "ADVERTISED_UNREACHABLE";

    /** How many bootstrap servers a request may carry. */
    static final int MAX_BOOTSTRAP = 32;

    /** How many of them are probed for the advertised-listener hint. */
    private static final int PROBED = 3;

    static final String CLUSTER_ID = "kafka.cluster_id";

    private static final String CLUSTER_VERSION = "kafka.cluster_version";
    private static final String CLUSTER_MODE = "kafka.cluster_mode";
    private static final String QUORUM_CAPABILITY = "kafka.quorum";

    /** The reason a record cannot be moved or deleted on a Kafka log (also the `append-only` problem). */
    public static final String APPEND_ONLY_REASON =
            "A Kafka log is append-only: a record cannot be removed from it, so it cannot be moved or deleted."
                    + " Copy it to another topic instead.";

    /** Routing is a feature of other systems, so on Kafka it is not applicable, which is not unavailable. */
    private static final AccessFinding ROUTING_NOT_APPLICABLE = new AccessFinding(
            "routing",
            "UNAVAILABLE",
            "Routing (diverts and bridges) does not exist on Kafka: a topic is a partitioned log and"
                    + " consumers choose what they read.",
            null,
            null,
            false);

    private static final String ENDPOINT = "kafka.endpoint";
    private static final String REACH_FAILURE = "kafka.reach_failure";
    private static final String QUORUM_VOTER = "kafka.quorum_voter";
    private static final String QUORUM_LEADER = "kafka.quorum_leader";
    private static final String TIMEOUT = "TIMEOUT";
    private static final String REFUSED = "REFUSED";
    private static final String AUTHORIZATION = "AUTHORIZATION";
    private static final int DEFAULT_PORT = 9092;
    private static final Pattern SEPARATORS = Pattern.compile("[,\\s]+");
    private static final Pattern RANGE_START = Pattern.compile("^[\\[(]\\s*(\\d+)(?:\\.(\\d+))?");
    private static final Pattern RANGE_END = Pattern.compile(",\\s*+(\\d++)(?:\\.(\\d++))?[^,]*[)\\]]\\s*+$");
    private static final Pattern LOWER_BOUND = Pattern.compile("^[\\[(]\\s*(\\d+(?:\\.\\d+)?)");
    private static final Duration TOKEN_VALIDITY = Duration.ofDays(1);

    private static final Set<String> PROTOCOLS =
            Set.of(KafkaOptions.PLAINTEXT, KafkaOptions.SSL, KafkaOptions.SASL_PLAINTEXT, KafkaOptions.SASL_SSL);
    private static final Set<String> MECHANISMS = Set.of(
            KafkaOptions.PLAIN, KafkaOptions.SCRAM_SHA_256, KafkaOptions.SCRAM_SHA_512, KafkaOptions.OAUTHBEARER);

    private final BrokerGateway gateway;
    private final BrokerDrivers drivers;
    private final KafkaConnectionRepository connections;
    private final ConnectionSettingsSource settings;
    private final BootstrapProbe bootstrapProbe;
    private final KafkaRegistrySecrets registrySecrets;
    private final KafkaConnectSecrets connectSecrets;
    private final KafkaOAuthSecrets oauthSecrets;
    private final KafkaOAuthTokens tokens;

    private static final Pattern EXTENSION_NAME = Pattern.compile("[A-Za-z]{1,64}");
    private static final Pattern EXTENSION_VALUE = Pattern.compile("[\\x20-\\x7E]{0,255}[\\x21-\\x7E]");

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    @Override
    public Checked check(Connection connection) {
        KafkaConnection kafka = validated(connection);
        List<String> bootstrap = bootstrapOf(kafka);
        ClusterSpec spec = new ClusterSpec(
                List.of(),
                bootstrap.stream()
                        .map(server -> new Endpoint(Plane.DATA, KafkaOptions.PROTOCOL, server))
                        .toList(),
                options(kafka));
        Optional<TlsBundle> bundle =
                Optional.ofNullable(blankToNull(kafka.tlsBundle())).map(name -> new TlsBundle(name, true));
        KafkaOAuth oauth = oauthOf(kafka);
        if (oauth != null) {
            try {
                tokens.token(client(oauth));
            } catch (BrokerException e) {
                return new Checked(signInFailed(e), List.of());
            }
        }
        try {
            ConnectionReport report = gateway.verify(KafkaModule.SYSTEM, spec, credentials(kafka), bundle);
            return found(report, kafka, services(kafka, spec, bundle));
        } catch (BrokerException e) {
            return new Checked(failed(e, bootstrap), List.of());
        }
    }

    /**
     * What the schema registry and Kafka Connect of the connection answer, for those it names. The driver's own report
     * only says that they have not been reached. One that fails is reported and does not fail the check: the brokers
     * work without it.
     */
    private Map<Capability, Assessment> services(KafkaConnection kafka, ClusterSpec spec, Optional<TlsBundle> bundle) {
        Map<String, String> urls = new LinkedHashMap<>();
        if (spec.options().containsKey(KafkaOptions.REGISTRY_URL)) {
            urls.put("registryUrl", spec.options().get(KafkaOptions.REGISTRY_URL));
        }
        if (spec.options().containsKey(KafkaOptions.CONNECT_URL)) {
            urls.put("connectUrl", spec.options().get(KafkaOptions.CONNECT_URL));
        }
        if (urls.isEmpty()) {
            return Map.of();
        }
        return gateway.ask(KafkaModule.SYSTEM, spec, urls, credentials(kafka), bundle, connection -> {
            Map<Capability, Assessment> answers = new LinkedHashMap<>();
            if (urls.containsKey("registryUrl")) {
                connection
                        .unwrap(SchemaCatalog.class)
                        .ifPresent(registry -> answers.put(SchemaCatalog.SCHEMA_REGISTRY, registry.capability()));
            }
            if (urls.containsKey("connectUrl")) {
                connection
                        .unwrap(ConnectCatalog.class)
                        .ifPresent(connect -> answers.put(ConnectCatalog.CONNECT, connect.capability()));
            }
            return answers;
        });
    }

    private static List<EndpointReach> serviceRows(Map<Capability, Assessment> services, KafkaConnection kafka) {
        List<EndpointReach> rows = new ArrayList<>();
        services.forEach((service, answer) -> rows.add(
                SchemaCatalog.SCHEMA_REGISTRY.equals(service)
                        ? serviceRow("SCHEMA_REGISTRY", kafka.registryUrl(), answer)
                        : serviceRow("CONNECT", kafka.connectUrl(), answer)));
        return rows.isEmpty() ? null : rows;
    }

    /** The driver does not know a service that never answered properly, and refuses one that did and cannot serve. */
    private static EndpointReach serviceRow(String service, String url, Assessment answer) {
        return switch (answer.status()) {
            case AVAILABLE -> new EndpointReach(service, url, "OK", null, null);
            case UNAVAILABLE -> new EndpointReach(service, url, "UNUSABLE", null, answer.reason());
            default -> new EndpointReach(service, url, "UNREACHABLE", null, answer.reason());
        };
    }

    @Override
    public Account accountOf(Connection connection) {
        KafkaCredentials credentials = ((KafkaConnection) connection).credentials();
        // An OAuth client is stored with the connection, not as the cluster's account.
        if (credentials == null || credentials.oauth() != null) {
            return null;
        }
        return KafkaOptions.OAUTHBEARER.equals(((KafkaConnection) connection).saslMechanism())
                ? new Account(null, credentials.token())
                : new Account(credentials.username(), credentials.password());
    }

    @Override
    public String defaultName(Connection connection) {
        String first = bootstrapOf(validated(connection)).getFirst();
        return first.substring(0, first.lastIndexOf(':'));
    }

    @Override
    public Map<String, String> endpoints(Connection connection) {
        KafkaConnection kafka = (KafkaConnection) connection;
        Map<String, String> endpoints = new LinkedHashMap<>();
        List<String> servers = kafka.bootstrapServers() == null ? List.of() : kafka.bootstrapServers();
        for (int i = 0; i < servers.size(); i++) {
            endpoints.put("bootstrapServers[" + i + "]", servers.get(i));
        }
        if (kafka.registryUrl() != null && !kafka.registryUrl().isBlank()) {
            endpoints.put("registryUrl", kafka.registryUrl());
        }
        if (kafka.connectUrl() != null && !kafka.connectUrl().isBlank()) {
            endpoints.put("connectUrl", kafka.connectUrl());
        }
        KafkaOAuth oauth = oauthOf(kafka);
        if (oauth != null && blankToNull(oauth.tokenUrl()) != null) {
            endpoints.put("credentials.oauth.tokenUrl", oauth.tokenUrl().strip());
        }
        return endpoints;
    }

    @Override
    public Map<String, Object> auditParams(Connection connection) {
        KafkaConnection kafka = (KafkaConnection) connection;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("system", KafkaModule.SYSTEM);
        params.put("bootstrapServers", bootstrapOf(kafka));
        params.put("securityProtocol", kafka.securityProtocol());
        params.put("saslMechanism", kafka.saslMechanism());
        params.put("clientId", kafka.clientId());
        params.put("tlsBundle", kafka.tlsBundle());
        params.put("registryKind", kafka.registryKind());
        params.put("registryUrl", kafka.registryUrl());
        params.put("registrySecretStored", kafka.registryCredentials() != null);
        params.put("connectUrl", kafka.connectUrl());
        params.put("connectSecretStored", kafka.connectCredentials() != null);
        KafkaOAuth oauth = oauthOf(kafka);
        if (oauth != null) {
            params.put("account", oauth.clientId());
            params.put("oauthTokenUrl", oauth.tokenUrl());
            params.put("oauthScope", oauth.scope());
            params.put("oauthExtensions", oauth.extensions());
            return params;
        }
        params.put(
                "account",
                kafka.credentials() == null ? null : kafka.credentials().username());
        return params;
    }

    @Override
    @Transactional
    public void store(UUID clusterId, Connection connection) {
        KafkaConnection kafka = (KafkaConnection) connection;
        String servers = String.join(",", bootstrapOf(kafka));
        String clientId = blankToNull(kafka.clientId());
        byte[] sealedOrEmpty = sealRegistry(clusterId, kafka);
        // The column stays null. An empty blob would be rewrapped as a credential.
        byte[] sealed = sealedOrEmpty.length == 0 ? null : sealedOrEmpty;
        String connectUrl = blankToNull(kafka.connectUrl());
        byte[] connectSealed = sealConnect(clusterId, kafka);
        KafkaOAuth oauth = oauthOf(kafka);
        KafkaOAuthTokens.Client client = oauth == null ? null : client(oauth);
        UnaryOperator<KafkaConnectionEntity> withClient = row -> client == null
                ? row.withOAuth(null, null, null, null, null)
                : row.withOAuth(
                        client.tokenUrl(),
                        client.clientId(),
                        oauthSecrets.seal(clusterId, client.clientSecret()),
                        client.scope(),
                        client.extensions());
        connections
                .findById(clusterId)
                .ifPresentOrElse(
                        existing -> {
                            existing.change(
                                    servers,
                                    kafka.securityProtocol(),
                                    kafka.saslMechanism(),
                                    clientId,
                                    kafka.registryKind(),
                                    kafka.registryUrl(),
                                    sealed);
                            withClient.apply(existing).changeConnect(connectUrl, connectSealed);
                        },
                        () -> connections.save(withClient.apply(new KafkaConnectionEntity(
                                        clusterId, servers, kafka.securityProtocol(), kafka.saslMechanism(), clientId)
                                .withRegistry(kafka.registryKind(), kafka.registryUrl(), sealed)
                                .withConnect(connectUrl, connectSealed))));
    }

    /** A blob only when there is both a URL and a credential; an empty blob would be rewrapped as a credential. */
    private byte[] sealConnect(UUID clusterId, KafkaConnection kafka) {
        if (blankToNull(kafka.connectUrl()) == null || blankToNull(kafka.connectCredentials()) == null) {
            return null;
        }
        return connectSecrets.seal(clusterId, kafka.connectCredentials());
    }

    private byte[] sealRegistry(UUID clusterId, KafkaConnection kafka) {
        if (KafkaOptions.REGISTRY_NONE.equals(kafka.registryKind()) || kafka.registryCredentials() == null) {
            return new byte[0];
        }
        return registrySecrets.seal(clusterId, kafka.registryCredentials());
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> secretFingerprints(UUID clusterId) {
        KafkaConnectionEntity stored =
                connections.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        List<String> names = new ArrayList<>();
        if (stored.getRegistrySecret() != null) {
            names.add("registry " + SecretVault.fingerprint(stored.getRegistrySecret()));
        }
        if (stored.getConnectSecret() != null) {
            names.add("connect " + SecretVault.fingerprint(stored.getConnectSecret()));
        }
        if (stored.getOauthSecret() != null) {
            names.add("oauth " + SecretVault.fingerprint(stored.getOauthSecret()));
        }
        return names;
    }

    @Override
    @Transactional(readOnly = true)
    public KafkaConnectionDetail detail(UUID clusterId) {
        KafkaConnectionEntity stored =
                connections.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        CoreConnectionSettings account = settings.coreSettings(clusterId);
        boolean client = KafkaOAuthSecrets.inUse(stored, account);
        return new KafkaConnectionDetail(
                Arrays.asList(stored.getBootstrapServers().split(",")),
                stored.getSecurityProtocol(),
                stored.getSaslMechanism(),
                client ? stored.getOauthClientId() : account.username(),
                client || account.password() != null,
                account.tlsBundle(),
                stored.getClientId(),
                stored.getRegistryKind(),
                stored.getRegistryUrl(),
                stored.getRegistrySecret() != null,
                stored.getConnectUrl(),
                stored.getConnectSecret() != null,
                client ? stored.getOauthTokenUrl() : null,
                client ? stored.getOauthScope() : null,
                client ? stored.getOauthExtensions() : null);
    }

    @Override
    @Transactional(readOnly = true)
    public Resolved edited(UUID clusterId, ConnectionUpdate requested) {
        KafkaConnectionEntity stored =
                connections.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        CoreConnectionSettings account = settings.coreSettings(clusterId);
        KafkaConnectionUpdate edit = requested instanceof KafkaConnectionUpdate kafka
                ? kafka
                : new KafkaConnectionUpdate(KafkaModule.SYSTEM, null, null, null, null, null, null);

        List<String> servers = edit.bootstrapServers() != null
                ? parse(edit.bootstrapServers())
                : Arrays.asList(stored.getBootstrapServers().split(","));
        String protocol = edit.securityProtocol() != null ? edit.securityProtocol() : stored.getSecurityProtocol();
        String mechanism = mechanismOf(edit, stored);
        String bundle = edit.tlsBundle() == null ? account.tlsBundle() : blankToNull(edit.tlsBundle());
        String clientId = edit.clientId() == null ? stored.getClientId() : blankToNull(edit.clientId());
        Registry resolvedRegistry = resolveRegistry(clusterId, edit, stored);
        Connect resolvedConnect = resolveConnect(clusterId, edit, stored);
        ResolvedAccount resolved = resolveAccount(
                edit,
                stored,
                account,
                oauthSecrets.client(clusterId, stored, account).orElse(null),
                servers,
                protocol,
                mechanism);
        KafkaConnection connection = new KafkaConnection(
                KafkaModule.SYSTEM,
                servers,
                protocol,
                mechanism,
                resolved.credentials(),
                bundle,
                clientId,
                resolvedRegistry.kind(),
                resolvedRegistry.url(),
                resolvedRegistry.credentials(),
                resolvedConnect.url(),
                resolvedConnect.credentials());
        return new Resolved(validated(connection), resolved.toStore());
    }

    private record Registry(String kind, String url, String credentials) {}

    private record Connect(String url, String credentials) {}

    /**
     * An omitted URL keeps the stored one and an empty one clears it. A blank credential keeps the stored one;
     * changing the URL requires it again, so a stored credential is never sent to a Connect cluster the cluster did
     * not already use.
     */
    private Connect resolveConnect(UUID clusterId, KafkaConnectionUpdate edit, KafkaConnectionEntity stored) {
        String url = edit.connectUrl() == null ? stored.getConnectUrl() : blankToNull(edit.connectUrl());
        if (url == null) {
            return new Connect(null, null);
        }
        String supplied = blankToNull(edit.connectCredentials());
        if (supplied != null) {
            return new Connect(url, supplied);
        }
        if (!Objects.equals(url, stored.getConnectUrl()) && stored.getConnectSecret() != null) {
            throw new IllegalArgumentException(
                    "Enter the Connect credential again: the stored one is never sent to a Connect cluster the cluster did not already use.");
        }
        return new Connect(url, connectSecrets.open(clusterId, stored.getConnectSecret()));
    }

    /**
     * A blank credential keeps the stored one. Changing the registry itself requires it again, so a stored credential
     * is never sent to a registry the cluster did not already use.
     */
    private Registry resolveRegistry(UUID clusterId, KafkaConnectionUpdate edit, KafkaConnectionEntity stored) {
        String kind =
                edit.registryKind() == null ? stored.getRegistryKind() : KafkaRegistryConfig.kind(edit.registryKind());
        String url = edit.registryUrl() == null ? stored.getRegistryUrl() : blankToNull(edit.registryUrl());
        if (KafkaOptions.REGISTRY_NONE.equals(kind)) {
            return new Registry(kind, null, null);
        }
        boolean destinationChanged =
                !kind.equals(stored.getRegistryKind()) || !Objects.equals(url, stored.getRegistryUrl());
        String supplied = blankToNull(edit.registryCredentials());
        if (supplied != null) {
            return new Registry(kind, url, supplied);
        }
        if (destinationChanged && stored.getRegistrySecret() != null) {
            throw new IllegalArgumentException(
                    "Enter the registry credential again: the stored one is never sent to a registry the cluster did not already use.");
        }
        return new Registry(kind, url, registrySecrets.open(clusterId, stored.getRegistrySecret()));
    }

    private static String mechanismOf(KafkaConnectionUpdate edit, KafkaConnectionEntity stored) {
        if (edit.securityProtocol() != null || edit.saslMechanism() != null) {
            return edit.saslMechanism();
        }
        return stored.getSaslMechanism();
    }

    private record ResolvedAccount(KafkaCredentials credentials, Account toStore) {}

    private static ResolvedAccount resolveAccount(
            KafkaConnectionUpdate edit,
            KafkaConnectionEntity stored,
            CoreConnectionSettings account,
            KafkaOAuthTokens.Client storedClient,
            List<String> servers,
            String protocol,
            String mechanism) {
        boolean sasl = isSasl(protocol);
        boolean token = KafkaOptions.OAUTHBEARER.equals(mechanism);
        KafkaCredentials given = edit.credentials();
        String storedUser = account.username();
        String user = username(token, given, storedUser);
        String suppliedSecret = suppliedSecret(given, token);
        boolean destinationChanged =
                !servers.equals(Arrays.asList(stored.getBootstrapServers().split(",")))
                        || !protocol.equals(stored.getSecurityProtocol())
                        || !Objects.equals(user, storedUser);
        if (!sasl) {
            return new ResolvedAccount(null, new Account(null, null));
        }
        if (given != null && given.oauth() != null || given == null && token && storedClient != null) {
            boolean moved =
                    !servers.equals(Arrays.asList(stored.getBootstrapServers().split(",")))
                            || !protocol.equals(stored.getSecurityProtocol())
                            || !Objects.equals(mechanism, stored.getSaslMechanism());
            return resolveClient(given == null ? null : client(given.oauth()), moved ? null : storedClient);
        }
        if (blankToNull(suppliedSecret) != null) {
            KafkaCredentials credentials = token
                    ? new KafkaCredentials(null, null, suppliedSecret)
                    : new KafkaCredentials(user, suppliedSecret, null);
            return new ResolvedAccount(credentials, new Account(token ? null : user, suppliedSecret));
        }
        if (destinationChanged || storedClient != null || !Objects.equals(mechanism, stored.getSaslMechanism())) {
            throw new IllegalArgumentException("Enter the " + (token ? "token" : "password")
                    + " again: the stored one is never sent to a server, protocol, mechanism or account the"
                    + " cluster did not already use.");
        }
        KafkaCredentials credentials = token
                ? new KafkaCredentials(null, null, account.password())
                : new KafkaCredentials(user, account.password(), null);
        return new ResolvedAccount(credentials, null);
    }

    /**
     * The OAuth client of an edit, or the stored one when the edit names none. An empty secret keeps the stored one,
     * which is only ever sent where it already went, and whose tokens only go to the brokers they already went to.
     */
    private static ResolvedAccount resolveClient(KafkaOAuthTokens.Client given, KafkaOAuthTokens.Client stored) {
        KafkaOAuthTokens.Client client = given;
        if (given == null || given.clientSecret() == null) {
            boolean same = stored != null
                    && (given == null
                            || Objects.equals(given.tokenUrl(), stored.tokenUrl())
                                    && Objects.equals(given.clientId(), stored.clientId()));
            if (!same) {
                throw new IllegalArgumentException("Enter the client secret again: the stored one is never used with a"
                        + " token endpoint, client, server or protocol the cluster did not already use.");
            }
            client = new KafkaOAuthTokens.Client(
                    stored.tokenUrl(),
                    stored.clientId(),
                    stored.clientSecret(),
                    given == null ? stored.scope() : given.scope(),
                    given == null ? stored.extensions() : given.extensions());
        }
        // The client replaces whatever account was stored.
        return new ResolvedAccount(
                new KafkaCredentials(
                        null,
                        null,
                        null,
                        new KafkaOAuth(
                                client.tokenUrl(),
                                client.clientId(),
                                client.clientSecret(),
                                client.scope(),
                                client.extensions())),
                new Account(null, null));
    }

    private static String username(boolean token, KafkaCredentials given, String storedUser) {
        if (token) {
            return null;
        }
        if (given != null && given.username() != null) {
            return given.username();
        }
        return storedUser;
    }

    private static String suppliedSecret(KafkaCredentials given, boolean token) {
        if (given == null) {
            return null;
        }
        if (token) {
            return given.token();
        }
        return given.password();
    }

    // ---- reading the driver's report ----------------------------------------------------------------------------

    private Checked found(ConnectionReport report, KafkaConnection kafka, Map<Capability, Assessment> services) {
        Partial<List<NodeDescription>> nodes = report.nodes();
        Scan scan = new Scan();
        for (NodeDescription node : nodes.value()) {
            absorb(scan, nodes, node);
        }
        undescribed(nodes, scan);
        boolean kraft = kraft(scan.mode, scan.voters);
        String versionText = scan.version.orElseGet(() -> "at least " + lowerBound());
        VersionFound versionFound = new VersionFound(
                versionText,
                kraft ? "KRaft" : "ZooKeeper",
                scan.version.isPresent() && !versionText.startsWith("at least"));
        Map<Capability, Assessment> assessed =
                new LinkedHashMap<>(report.access().assessments());
        assessed.putAll(services);
        List<AccessFinding> access = access(assessed);
        ConnectionCheck view = new ConnectionCheck(
                KafkaModule.SYSTEM,
                versionFound,
                true,
                scan.clusterId,
                null,
                scan.rows,
                quorum(report, kraft, scan.leader, scan.voters),
                access,
                null,
                null,
                null,
                Map.of(),
                serviceRows(services, kafka));
        return new Checked(view, scan.reached);
    }

    private static final class Scan {
        private final List<NodeReach> rows = new ArrayList<>();
        private final List<DiscoveredNode> reached = new ArrayList<>();
        private final Set<NodeId> described = new LinkedHashSet<>();
        private String clusterId;
        private String leader;
        private int voters;
        private Optional<String> version = Optional.empty();
        private String mode;
    }

    private void absorb(Scan scan, Partial<List<NodeDescription>> nodes, NodeDescription node) {
        scan.described.add(node.node());
        NodeOutcome outcome = nodes.outcomes().getOrDefault(node.node(), NodeOutcome.APPLIED);
        BrokerException failure = nodes.failures().get(node.node());
        boolean ok = outcome == NodeOutcome.APPLIED && failure == null;
        scan.rows.add(reach(node, ok, failure));
        if (ok) {
            scan.reached.add(new DiscoveredNode(node.nativeId(), nameOf(node), dataEndpoints(node)));
        }
        if (scan.clusterId == null) {
            scan.clusterId =
                    node.attributes().raw(CLUSTER_ID).map(String::valueOf).orElse(null);
        }
        if (scan.version.isEmpty()) {
            scan.version =
                    node.attributes().raw(CLUSTER_VERSION).map(String::valueOf).or(node::version);
        }
        if (scan.mode == null) {
            scan.mode = node.attributes().raw(CLUSTER_MODE).map(String::valueOf).orElse(null);
        }
        if (isTrue(node, QUORUM_VOTER)) {
            scan.voters++;
            if (isTrue(node, QUORUM_LEADER)) {
                scan.leader = node.nativeId();
            }
        }
    }

    private NodeReach reach(NodeDescription node, boolean ok, BrokerException failure) {
        List<String> functions =
                node.functions().stream().map(Enum::name).sorted().toList();
        return new NodeReach(
                node.nativeId(),
                addressOf(node),
                functions,
                ok ? "OK" : "UNREACHABLE",
                ok ? null : causeOf(failure),
                detail(ok, failure),
                nodeVersion(node.attributes()
                        .raw(CLUSTER_VERSION)
                        .map(String::valueOf)
                        .or(node::version)),
                null,
                ok ? node.membership().serving().name() : null);
    }

    private static String detail(boolean ok, BrokerException failure) {
        if (ok) {
            return null;
        }
        if (failure == null) {
            return "The node did not answer.";
        }
        return failure.getMessage();
    }

    private static void undescribed(Partial<List<NodeDescription>> nodes, Scan scan) {
        for (Map.Entry<NodeId, BrokerException> failure : nodes.failures().entrySet()) {
            if (!scan.described.contains(failure.getKey())) {
                scan.rows.add(new NodeReach(
                        failure.getKey().value(),
                        failure.getValue().info().metadata().get(ENDPOINT),
                        List.of(),
                        "UNREACHABLE",
                        causeOf(failure.getValue()),
                        failure.getValue().getMessage(),
                        null,
                        null));
            }
        }
    }

    private static boolean kraft(String mode, int voters) {
        if (mode != null) {
            return "kraft".equalsIgnoreCase(mode);
        }
        return voters > 0;
    }

    private static Quorum quorum(ConnectionReport report, boolean kraft, String leader, int voters) {
        // Read even when a KRaft quorum is present: the reason is dropped, and a failure here still fails the check.
        String reason = quorumReason(report);
        if (kraft && voters > 0) {
            return new Quorum(true, null, leader, voters);
        }
        return new Quorum(false, reason, null, null);
    }

    private static String quorumReason(ConnectionReport report) {
        return report.access().assessments().entrySet().stream()
                .filter(e -> missingQuorum(e.getKey().id(), e.getValue()))
                .map(e -> e.getValue().reason())
                .findFirst()
                .orElse("The cluster reports no controller quorum, as a ZooKeeper-mode cluster does;"
                        + " its controllers cannot be read.");
    }

    private static boolean missingQuorum(String capability, Assessment assessment) {
        return capability.equals(QUORUM_CAPABILITY) && assessment.status() != Assessment.Status.AVAILABLE;
    }

    /** The driver's assessments, with Move and Delete worded as append-only and Routing as not applicable. */
    @Override
    public List<AccessFinding> access(Map<Capability, Assessment> assessed) {
        return Stream.concat(
                        assessed.entrySet().stream().map(e -> finding(e.getKey().id(), e.getValue())),
                        Stream.of(ROUTING_NOT_APPLICABLE))
                .sorted(Comparator.comparing(AccessFinding::capability))
                .toList();
    }

    private static AccessFinding finding(String capability, Assessment assessment) {
        boolean appendOnly =
                capability.equals(Capability.MOVE_MESSAGES.id()) || capability.equals(Capability.DELETE_MESSAGES.id());
        return new AccessFinding(
                capability,
                assessment.status().name(),
                appendOnly ? APPEND_ONLY_REASON : assessment.reason(),
                assessment.remedy().map(Remedy::snippet).orElse(null),
                assessment
                        .remedy()
                        .map(r -> new AccessRemedy(r.text(), r.snippet(), r.mediaType()))
                        .orElse(null),
                // A feature the cluster's mode lacks (a KRaft-only one on a ZooKeeper cluster) is not part of this
                // kind of cluster: Supported features lists it apart, with the reason, rather than as unavailable.
                !modeLacksIt(assessment),
                assessment
                        .cause()
                        .map(c -> c.name().toLowerCase(Locale.ROOT))
                        .orElse(refusesAccount(assessment) ? FeatureLedger.ACCOUNT : null));
    }

    /** The driver has no cause for a missing right; it says so in the reason it gives (its quota probe). */
    private static boolean refusesAccount(Assessment assessment) {
        return assessment.status() == Assessment.Status.UNAVAILABLE
                && assessment.reason().startsWith("The account may not ");
    }

    private static boolean modeLacksIt(Assessment assessment) {
        return assessment.status() == Assessment.Status.UNAVAILABLE
                && assessment.cause().filter(c -> c == Assessment.Cause.MODE).isPresent();
    }

    private static boolean isTrue(NodeDescription node, String attribute) {
        return node.attributes()
                .raw(attribute)
                .map(v -> Boolean.parseBoolean(String.valueOf(v)))
                .orElse(false);
    }

    private static String addressOf(NodeDescription node) {
        return node.endpoints().stream()
                .filter(e -> e.plane() == Plane.DATA)
                .findFirst()
                .or(() -> node.endpoints().stream().findFirst())
                .map(Endpoint::address)
                .orElse(null);
    }

    static List<Endpoint> dataEndpoints(NodeDescription node) {
        return node.endpoints().stream().filter(e -> e.plane() == Plane.DATA).toList();
    }

    static String nameOf(NodeDescription node) {
        return (node.functions().contains(NodeFunction.BROKER) ? "broker-" : "controller-") + node.nativeId();
    }

    /** A release, as the cluster says it ("3.9" or "at least 3.0"), against the range the driver is tested on. */
    private NodeVersion nodeVersion(Optional<String> text) {
        return text.map(t -> new NodeVersion(t, support(t))).orElse(null);
    }

    private BrokerVersion.Support support(String text) {
        int[] found = releaseNumbers(text);
        if (found.length == 0) {
            return BrokerVersion.Support.UNKNOWN;
        }
        String range = rangeOfDriver();
        Matcher lower = RANGE_START.matcher(range);
        if (lower.find() && compare(found, lower) < 0) {
            return BrokerVersion.Support.BELOW_MINIMUM;
        }
        Matcher upper = RANGE_END.matcher(range);
        return upper.find() && compare(found, upper) >= 0
                ? BrokerVersion.Support.NEWER_THAN_TESTED
                : BrokerVersion.Support.SUPPORTED;
    }

    /**
     * The first major.minor in {@code text}, the same span digits, a dot, then digits would find. Empty when the text
     * names no release.
     */
    private static int[] releaseNumbers(String text) {
        int[] found = new int[0];
        int i = 0;
        while (i < text.length() && found.length == 0) {
            int start = i;
            while (i < text.length() && Character.isDigit(text.charAt(i))) {
                i++;
            }
            int majorEnd = i;
            int minorStart = i;
            if (majorEnd > start && i < text.length() && text.charAt(i) == '.') {
                i++;
                minorStart = i;
                while (i < text.length() && Character.isDigit(text.charAt(i))) {
                    i++;
                }
            }
            if (minorStart < i) {
                found = new int[] {
                    Integer.parseInt(text.substring(start, majorEnd)), Integer.parseInt(text.substring(minorStart, i))
                };
            } else if (i == start) {
                i++;
            }
        }
        return found;
    }

    private static int compare(int[] version, Matcher bound) {
        int major = Integer.parseInt(bound.group(1));
        int minor = bound.group(2) == null ? 0 : Integer.parseInt(bound.group(2));
        return version[0] != major ? Integer.compare(version[0], major) : Integer.compare(version[1], minor);
    }

    private String rangeOfDriver() {
        return drivers.systems().stream()
                .filter(s -> s.id().equals(KafkaModule.SYSTEM))
                .map(BrokerSystem::supportedVersions)
                .findFirst()
                .orElse("");
    }

    private String lowerBound() {
        String range = drivers.systems().stream()
                .filter(s -> s.id().equals(KafkaModule.SYSTEM))
                .map(BrokerSystem::supportedVersions)
                .findFirst()
                .orElse("");
        Matcher m = LOWER_BOUND.matcher(range);
        return m.find() ? m.group(1) : "the supported minimum";
    }

    /**
     * Whether any of the first few bootstrap servers accepts a connection, probed together under one deadline, so a
     * long list of dead entries cannot hold the check for the sum of their waits.
     */
    private boolean anyAccepts(List<String> bootstrap) {
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
        try {
            List<Future<Boolean>> probes = bootstrap.stream()
                    .limit(PROBED)
                    .map(server -> pool.submit(() -> bootstrapProbe.accepts(server)))
                    .toList();
            long deadline = System.nanoTime()
                    + BootstrapProbe.CONNECT_WAIT.plusSeconds(1).toNanos();
            for (Future<Boolean> probe : probes) {
                if (accepted(probe, deadline)) {
                    return true;
                }
            }
            return false;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean accepted(Future<Boolean> probe, long deadline) throws InterruptedException {
        try {
            return probe.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException _) {
            // This server did not answer in time; the others may.
            return false;
        }
    }

    // ---- failures -----------------------------------------------------------------------------------------------

    /** The token endpoint gave no token, so no broker was asked. */
    private static ConnectionCheck signInFailed(BrokerException e) {
        String next = ErrorReasons.CREDENTIALS_REJECTED.equals(e.reason())
                ? "Check the client id, its secret and the scope."
                : "Check the token endpoint's address, and that Rahdar can reach it.";
        return failed(new Failure(causeOf(e), Objects.toString(e.getMessage(), ""), next));
    }

    private ConnectionCheck failed(BrokerException e, List<String> bootstrap) {
        String detail = Objects.toString(e.getMessage(), "");
        String reached = causeOf(e);
        // The hint is for a failure on an address the cluster only named, never on one it was handed: when the
        // brokers advertise the bootstrap addresses themselves, nothing was advertised that Rahdar could not reach.
        boolean advertised = (reached.equals(TIMEOUT) || reached.equals(REFUSED))
                && anyAccepts(bootstrap)
                && namedByTheCluster(e, bootstrap);
        // The bootstrap server answered and the brokers it named did not: a cause of its own, not a timeout.
        String cause = advertised ? ADVERTISED_UNREACHABLE : reached;
        String next = advertised
                ? "The bootstrap server answered, but the brokers advertise addresses Rahdar cannot reach. Set"
                        + " advertised.listeners to an address reachable from Rahdar (not localhost inside a container)."
                : nextStep(cause);
        return failed(new Failure(cause, failureMessage(advertised, cause, detail), next));
    }

    private static ConnectionCheck failed(Failure failure) {
        return new ConnectionCheck(
                KafkaModule.SYSTEM,
                null,
                !"UNSUPPORTED_VERSION".equals(failure.cause()),
                null,
                null,
                List.of(),
                null,
                List.of(),
                failure,
                null,
                null,
                Map.of(),
                null);
    }

    private static String nextStep(String cause) {
        return switch (cause) {
            case "DNS" -> "Check the bootstrap server's host name resolves from Rahdar.";
            case REFUSED -> "Check the host and port, that the broker listens there and that no firewall blocks it.";
            case TIMEOUT ->
                "Check the host and port are reachable from Rahdar and that a firewall is not dropping the traffic."
                        + " When the address answers a TCP connection but the check still times out, the broker's name"
                        + " lookup or SASL login is outlasting the connection setup: a reverse DNS with no zone behind it"
                        + " and a stopped policy server both do this.";
            case "TLS" ->
                "Check the chosen certificate trusts the broker's certificate and that the host name matches it.";
            case "AUTHENTICATION" -> "Check the user name, password or token and the SASL mechanism.";
            case AUTHORIZATION -> "Grant the account permission to describe the cluster.";
            default -> "Register a cluster that runs a supported version.";
        };
    }

    /**
     * Whether the address the failure names was one the cluster reported rather than one the check was given. A
     * failure on a bootstrap server is about that server, whatever it might have advertised.
     */
    private static boolean namedByTheCluster(BrokerException e, List<String> bootstrap) {
        String endpoint = e.info().metadata().get(ENDPOINT);
        return endpoint == null || !bootstrap.contains(endpoint);
    }

    private static String failureMessage(boolean advertised, String cause, String detail) {
        if (advertised) {
            return "Brokers advertise addresses Rahdar cannot reach. " + detail;
        }
        if (AUTHORIZATION.equals(cause)) {
            return "The account was accepted but may not describe the cluster. " + detail;
        }
        return detail;
    }

    /** What went wrong reaching a node, from the driver's reason and, for an unreachable one, the cause chain. */
    static String causeOf(BrokerException e) {
        if (e == null) {
            return TIMEOUT;
        }
        String reach = e.info().metadata().get(REACH_FAILURE);
        if (reach != null) {
            return reach.toUpperCase(Locale.ROOT);
        }
        switch (e.reason()) {
            case ErrorReasons.TLS_HANDSHAKE_FAILED:
                return "TLS";
            case ErrorReasons.CREDENTIALS_REJECTED:
                return "AUTHENTICATION";
            case ErrorReasons.NOT_AUTHORIZED:
                return AUTHORIZATION;
            case ErrorReasons.UNSUPPORTED_VERSION:
                return "UNSUPPORTED_VERSION";
            default:
                break;
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            String text = (t.getClass().getName() + " " + t.getMessage()).toLowerCase(Locale.ROOT);
            if (text.contains("unknownhost") || text.contains("unresolved") || text.contains("resolve")) {
                return "DNS";
            }
            if (text.contains("refused")) {
                return REFUSED;
            }
            if (text.contains("ssl") || text.contains("certificate")) {
                return "TLS";
            }
        }
        return TIMEOUT;
    }

    // ---- the connection -----------------------------------------------------------------------------------------

    private static Map<String, String> options(KafkaConnection kafka) {
        Map<String, String> options = new LinkedHashMap<>();
        options.put(KafkaOptions.SECURITY_PROTOCOL, kafka.securityProtocol());
        if (kafka.saslMechanism() != null) {
            options.put(KafkaOptions.SASL_MECHANISM, kafka.saslMechanism());
        }
        if (blankToNull(kafka.clientId()) != null) {
            options.put(KafkaOptions.CLIENT_ID, kafka.clientId());
        }
        KafkaRegistryConfig.put(options, kafka.registryKind(), kafka.registryUrl(), kafka.registryCredentials());
        KafkaConnectEndpoint.put(options, blankToNull(kafka.connectUrl()), blankToNull(kafka.connectCredentials()));
        return options;
    }

    private static KafkaOAuth oauthOf(KafkaConnection kafka) {
        return kafka.credentials() == null ? null : kafka.credentials().oauth();
    }

    private static KafkaOAuthTokens.Client client(KafkaOAuth oauth) {
        requireExtensions(oauth);
        return new KafkaOAuthTokens.Client(
                oauth.tokenUrl() == null ? null : oauth.tokenUrl().strip(),
                oauth.clientId() == null ? null : oauth.clientId().strip(),
                blankToNull(oauth.clientSecret()),
                blankToNull(oauth.scope()),
                oauth.extensions());
    }

    private CredentialSource credentials(KafkaConnection kafka) {
        KafkaCredentials given = kafka.credentials();
        if (given != null && given.oauth() != null) {
            KafkaOAuthTokens.Client client = client(given.oauth());
            return plane -> tokens.token(client);
        }
        Credentials credentials;
        if (given == null) {
            credentials = new Credentials.None();
        } else if (KafkaOptions.OAUTHBEARER.equals(kafka.saslMechanism())) {
            credentials = Credentials.bearerToken(given.token(), Instant.now().plus(TOKEN_VALIDITY));
        } else {
            credentials = Credentials.usernamePassword(given.username(), given.password());
        }
        return plane -> credentials;
    }

    private static boolean isSasl(String protocol) {
        return KafkaOptions.SASL_PLAINTEXT.equals(protocol) || KafkaOptions.SASL_SSL.equals(protocol);
    }

    /** The connection, checked as a whole (ADR-0219): protocol, mechanism, credentials and servers agree. */
    static KafkaConnection validated(Connection connection) {
        if (!(connection instanceof KafkaConnection kafka)) {
            throw new IllegalArgumentException("A Kafka cluster is registered with a Kafka connection.");
        }
        if (!PROTOCOLS.contains(kafka.securityProtocol())) {
            throw new IllegalArgumentException("securityProtocol must be one of " + new TreeSet<>(PROTOCOLS) + ".");
        }
        boolean sasl = isSasl(kafka.securityProtocol());
        if (sasl != (kafka.saslMechanism() != null)) {
            throw new IllegalArgumentException(
                    sasl
                            ? "saslMechanism is required when the security protocol is " + kafka.securityProtocol()
                                    + "."
                            : "saslMechanism is only for SASL_PLAINTEXT and SASL_SSL.");
        }
        if (sasl && !MECHANISMS.contains(kafka.saslMechanism())) {
            throw new IllegalArgumentException("saslMechanism must be one of " + new TreeSet<>(MECHANISMS) + ".");
        }
        KafkaCredentials credentials = kafka.credentials();
        if (!sasl && credentials != null) {
            throw new IllegalArgumentException("An account is only for SASL_PLAINTEXT and SASL_SSL.");
        }
        if (sasl) {
            requireCredentials(kafka.saslMechanism(), credentials);
        }
        parse(kafka.bootstrapServers());
        KafkaRegistryConfig.require(kafka.registryKind(), kafka.registryUrl());
        KafkaConnectEndpoint.require(kafka.connectUrl());
        return kafka;
    }

    private static void requireCredentials(String mechanism, KafkaCredentials credentials) {
        KafkaOAuth oauth = credentials == null ? null : credentials.oauth();
        if (KafkaOptions.OAUTHBEARER.equals(mechanism)) {
            boolean token = credentials != null && blankToNull(credentials.token()) != null;
            if (token == (oauth != null)) {
                throw new IllegalArgumentException(
                        "OAUTHBEARER takes credentials.oauth or credentials.token, one of the two.");
            }
            if (oauth != null) {
                requireClient(oauth);
            }
            return;
        }
        if (oauth != null) {
            throw new IllegalArgumentException("credentials.oauth is only for OAUTHBEARER.");
        }
        boolean named = credentials != null && blankToNull(credentials.username()) != null;
        boolean secret = credentials != null && blankToNull(credentials.password()) != null;
        if (!named) {
            throw new IllegalArgumentException("credentials.username is required with a password.");
        }
        if (!secret) {
            throw new IllegalArgumentException("credentials.password is required with a user name.");
        }
    }

    private static void requireClient(KafkaOAuth oauth) {
        KafkaOAuthTokens.requireUrl(oauth.tokenUrl());
        requireExtensions(oauth);
        if (blankToNull(oauth.clientId()) == null) {
            throw new IllegalArgumentException("credentials.oauth.clientId is required.");
        }
        if (blankToNull(oauth.clientSecret()) == null) {
            throw new IllegalArgumentException("credentials.oauth.clientSecret is required.");
        }
    }

    private static void requireExtensions(KafkaOAuth oauth) {
        if (oauth.extensions() != null) {
            oauth.extensions().forEach(KafkaRegistrar::requireExtension);
        }
    }

    /** What RFC 7628 lets a client send beside its token. */
    private static void requireExtension(String name, String value) {
        if (!EXTENSION_NAME.matcher(name).matches() || "auth".equals(name)) {
            throw new IllegalArgumentException(
                    "credentials.oauth.extensions: a name has letters only and is not \"auth\".");
        }
        if (value == null || !EXTENSION_VALUE.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "credentials.oauth.extensions." + name + " needs a value of printable ASCII characters.");
        }
    }

    private static List<String> bootstrapOf(KafkaConnection kafka) {
        return parse(kafka.bootstrapServers());
    }

    /**
     * Every token of every entry, comma, space or new line separated, as {@code host:port} with the port defaulting
     * to 9092, without duplicates. A scheme or an account is refused.
     */
    static List<String> parse(List<String> entries) {
        Set<String> servers = new LinkedHashSet<>();
        for (String entry : entries) {
            for (String token : SEPARATORS.split(entry.trim())) {
                if (token.isEmpty()) {
                    continue;
                }
                if (token.contains("://") || token.contains("@")) {
                    throw new IllegalArgumentException("'" + AddressSecrets.withoutSecrets(token)
                            + "' must be host or host:port, without a scheme or an account.");
                }
                servers.add(withPort(token));
            }
        }
        if (servers.isEmpty()) {
            throw new IllegalArgumentException("At least one bootstrap server is required.");
        }
        if (servers.size() > MAX_BOOTSTRAP) {
            throw new IllegalArgumentException(
                    "At most " + MAX_BOOTSTRAP + " bootstrap servers, not " + servers.size() + ".");
        }
        return List.copyOf(servers);
    }

    private static String withPort(String token) {
        int colon = token.lastIndexOf(':');
        if (colon < 0 || token.startsWith("[") && token.indexOf(']') > colon) {
            return token + ":" + DEFAULT_PORT;
        }
        String host = token.substring(0, colon);
        try {
            int port = Integer.parseInt(token.substring(colon + 1));
            if (host.isEmpty() || port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
            return host + ":" + port;
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(
                    "'" + token + "' must be host or host:port with a port from 1 to 65535.");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
