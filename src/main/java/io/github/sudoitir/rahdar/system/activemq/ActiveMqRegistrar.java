package io.github.sudoitir.rahdar.system.activemq;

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
import io.github.sudoitir.openbroker.NodeSpec;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.access.Capability;
import io.github.sudoitir.openbroker.access.Remedy;
import io.github.sudoitir.openbroker.activemq.ActiveMqOptions;
import io.github.sudoitir.openbroker.activemq.ActiveMqRemedies;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import io.github.sudoitir.rahdar.platform.broker.ConnectionOptions.TlsBundle;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.broker.NodeDirectory;
import io.github.sudoitir.rahdar.platform.broker.NodeDirectory.KnownNode;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqNode;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.ActiveMqConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.Connection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ActiveMqConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ActiveMqConnectionDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ActiveMqNodeDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ConnectionCheck;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.Failure;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeVersion;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.VersionFound;
import io.github.sudoitir.rahdar.system.activemq.internal.persistence.ActiveMqConnectionEntity;
import io.github.sudoitir.rahdar.system.activemq.internal.persistence.ActiveMqConnectionRepository;
import java.net.UnknownHostException;
import java.nio.channels.UnresolvedAddressException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers ActiveMQ Classic clusters from the nodes the operator declares: every node is asked on its own who is live
 * (a standby is a normal answer, two live is not), and each node's reach, role and release are reported. A check
 * stores nothing. The nodes a check passes are stored as declared, so a standby that is down is still scraped once it
 * is up.
 */
@Component
@RequiredArgsConstructor
class ActiveMqRegistrar implements ClusterRegistrar {

    /** What the driver says to do when the console refused the account, as opposed to one it could not reach. */
    private static final Set<Remedy> REFUSALS =
            Set.of(ActiveMqRemedies.WEB_CREDENTIALS, ActiveMqRemedies.JOLOKIA_ADMIN_ROLE);

    private static final String TIMEOUT = "TIMEOUT";
    private static final String DNS = "DNS";
    private static final String REFUSED = "REFUSED";
    private static final String TLS = "TLS";
    private static final String AUTHENTICATION = "AUTHENTICATION";
    private static final String AUTHORIZATION = "AUTHORIZATION";
    private static final String WRONG_ENDPOINT = "WRONG_ENDPOINT";
    private static final String UNSUPPORTED_VERSION = "UNSUPPORTED_VERSION";
    private static final String OK = "OK";
    private static final String UNREACHABLE = "UNREACHABLE";
    private static final String BROKER = "BROKER";
    /**
     * A store group's label only says which nodes share a store; the form and an edit label a group by the name of
     * its first node, so any node name is a valid label.
     */
    private static final Pattern STORE_GROUP = Pattern.compile("[^\\p{Cntrl}]{1,255}");

    private final BrokerGateway gateway;
    private final BrokerDrivers drivers;
    private final ActiveMqConnectionRepository connections;
    private final ConnectionSettingsSource settings;
    private final NodeDirectory directory;

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    // ---- the check ----------------------------------------------------------------------------------------------

    /** What asking one declared node found: its description and the account's findings, or why it did not answer. */
    private record Asked(ActiveMqNode declared, ConnectionReport report, BrokerException failure) {

        NodeDescription description() {
            if (report == null) {
                return null;
            }
            return report.nodes().value().stream().findFirst().orElse(null);
        }
    }

    @Override
    public Checked check(Connection connection) {
        ActiveMqConnection activeMq = validated(connection);
        CredentialSource credentials = credentials(activeMq.credentials());
        Optional<TlsBundle> bundle =
                Optional.ofNullable(blankToNull(activeMq.tlsBundle())).map(name -> new TlsBundle(name, true));
        int watch = watchSeconds(activeMq);

        List<Asked> asked = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Asked>> pending = activeMq.nodes().stream()
                    .map(node -> pool.submit(() -> ask(node, watch, credentials, bundle)))
                    .toList();
            for (Future<Asked> future : pending) {
                asked.add(future.get());
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The check was interrupted.");
        } catch (ExecutionException e) {
            // A refusal by the endpoint policy inside a node's check is an answer for the client, not a failure.
            if (e.getCause() instanceof EndpointRefusedException refused) {
                throw refused;
            }
            throw new IllegalStateException(e.getCause());
        }
        return found(activeMq, asked);
    }

    private Asked ask(ActiveMqNode node, int watch, CredentialSource credentials, Optional<TlsBundle> bundle) {
        ClusterSpec alone = ActiveMqConnectionOptions.spec(List.of(specOf(node)), watch);
        try {
            return new Asked(node, gateway.verify(ActiveMqModule.SYSTEM, alone, credentials, bundle), null);
        } catch (BrokerException e) {
            return new Asked(node, null, e);
        }
    }

    private Checked found(ActiveMqConnection connection, List<Asked> asked) {
        List<NodeReach> rows = new ArrayList<>();
        List<DiscoveredNode> declared = new ArrayList<>();
        Map<String, String> ids = ActiveMqPairKey.nativeIds(connection.nodes());
        Map<String, List<String>> serving = new LinkedHashMap<>();
        String lowest = null;
        Asked first = null;
        Asked live = null;
        for (Asked each : asked) {
            NodeDescription description = each.description();
            rows.add(reach(each, description));
            String key = ids.get(each.declared().name());
            declared.add(discovered(each.declared(), key, description));
            if (description == null) {
                continue;
            }
            first = first == null ? each : first;
            if (servingOf(description) == Serving.ACTIVE) {
                serving.computeIfAbsent(key, k -> new ArrayList<>())
                        .add(each.declared().name());
                live = live == null ? each : live;
            }
            lowest = lower(lowest, description.version().orElse(null));
        }
        if (first == null) {
            return new Checked(failedView(asked.getFirst().failure(), rows), List.of());
        }
        Asked reporter = live != null ? live : first;
        VersionFound version =
                new VersionFound(lowest == null ? "unknown" : lowest, topologyOf(connection.nodes()), lowest != null);
        Failure failure = serving.values().stream()
                .filter(group -> group.size() > 1)
                .findFirst()
                .map(ActiveMqRegistrar::twoServing)
                .orElse(null);
        ConnectionCheck view = new ConnectionCheck(
                ActiveMqModule.SYSTEM,
                version,
                true,
                identityOf(connection),
                null,
                rows,
                null,
                access(reporter.report().access().assessments()),
                failure,
                null,
                null,
                Map.of(),
                null);
        return new Checked(view, failure == null ? declared : List.of());
    }

    /** What the declared nodes add up to: one broker, a shared-store group, or a network of brokers. */
    static String topologyOf(List<ActiveMqNode> nodes) {
        int groups = ActiveMqPairKey.declaredGroups(nodes).size();
        int shared = (int) ActiveMqPairKey.declaredGroups(nodes).values().stream()
                .mapToInt(List::size)
                .sum();
        int brokers = groups + nodes.size() - shared;
        if (nodes.size() == 1) {
            return "Single broker";
        }
        if (brokers == 1) {
            return nodes.size() == 2 ? "Shared-store pair" : "Shared-store group of " + nodes.size() + " nodes";
        }
        if (groups == 0) {
            return "Network of " + brokers + " brokers";
        }
        return "Network of " + brokers + " brokers, "
                + (groups == 1 ? "one" : String.valueOf(groups))
                + " with a shared-store standby";
    }

    private static Failure twoServing(List<String> serving) {
        return new Failure(
                TWO_SERVING,
                "Nodes " + String.join(" and ", serving)
                        + " both serve, but they share one store, in which only one node holds the lock.",
                "Stop the node that should not serve. If they are independent brokers, give each its own store,"
                        + " then check again.");
    }

    private ConnectionCheck failedView(BrokerException e, List<NodeReach> rows) {
        String cause = causeOf(e);
        return new ConnectionCheck(
                ActiveMqModule.SYSTEM,
                null,
                !UNSUPPORTED_VERSION.equals(cause),
                null,
                null,
                rows,
                null,
                List.of(),
                new Failure(cause, wordsOf(e), nextStep(cause)),
                null,
                null,
                Map.of(),
                null);
    }

    /** The cluster's own id: ActiveMQ Classic reports none, so it is the declared OpenWire addresses, sorted. */
    private static String identityOf(ActiveMqConnection connection) {
        return ActiveMqPairKey.addresses(
                connection.nodes().stream().map(ActiveMqNode::openwireUrl).toList());
    }

    private NodeReach reach(Asked asked, NodeDescription description) {
        ActiveMqNode node = asked.declared();
        if (description == null) {
            BrokerException failure = asked.failure();
            return new NodeReach(
                    node.name(),
                    node.openwireUrl(),
                    List.of(BROKER),
                    UNREACHABLE,
                    failure == null ? TIMEOUT : causeOf(failure),
                    failure == null ? "The node did not answer." : wordsOf(failure),
                    null,
                    null,
                    serving(null));
        }
        return new NodeReach(
                node.name(),
                node.openwireUrl(),
                List.of(BROKER),
                OK,
                null,
                servingOf(description) == Serving.STANDBY ? "A standby: it holds no lock and serves no client." : null,
                description
                        .version()
                        .map(text -> new NodeVersion(text, support(text)))
                        .orElse(null),
                null,
                serving(description));
    }

    /** ACTIVE, STANDBY or UNKNOWN: what the node answered, UNKNOWN when it did not. */
    private static String serving(NodeDescription description) {
        return description == null
                ? Serving.UNKNOWN.name()
                : servingOf(description).name();
    }

    /** Whether the node serves, as it answered. */
    static Serving servingOf(NodeDescription description) {
        return description.membership().serving();
    }

    /**
     * A node is stored under its store's key, which every scrape keeps, so the claim made here stands. A node with a
     * store of its own is in no pair.
     */
    private static DiscoveredNode discovered(ActiveMqNode node, String key, NodeDescription description) {
        String pair = key.startsWith(ActiveMqPairKey.NODE + "@") ? null : key;
        return new DiscoveredNode(key, node.name(), endpoints(node), serving(description), pair);
    }

    private static NodeSpec specOf(ActiveMqNode node) {
        return new NodeSpec(NodeId.of(node.name()), endpoints(node));
    }

    private static List<Endpoint> endpoints(ActiveMqNode node) {
        return List.of(
                new Endpoint(
                        Plane.MANAGEMENT,
                        ActiveMqOptions.JOLOKIA,
                        node.jolokiaUrl().strip()),
                new Endpoint(
                        Plane.DATA, ActiveMqOptions.OPENWIRE, node.openwireUrl().strip()));
    }

    /** The console refused the account's password, or its role: the remedy the driver gives for each says so. */
    @Override
    public String causeOf(Capability capability, Assessment assessment) {
        boolean refused = assessment.status() == Assessment.Status.UNAVAILABLE
                && assessment.remedy().filter(REFUSALS::contains).isPresent();
        return refused ? FeatureLedger.ACCOUNT : ClusterRegistrar.super.causeOf(capability, assessment);
    }

    // ---- versions -----------------------------------------------------------------------------------------------

    /** The lower of two releases: null counts as unknown. */
    private static String lower(String current, String candidate) {
        if (candidate == null) {
            return current;
        }
        if (current == null) {
            return candidate;
        }
        Optional<BrokerVersion> a = BrokerVersion.parse(candidate);
        Optional<BrokerVersion> b = BrokerVersion.parse(current);
        return a.isPresent() && b.isPresent() && a.get().compareTo(b.get()) < 0 ? candidate : current;
    }

    /** Where a release sits against the driver's tested range, such as {@code [5.18, 7.0)}; unknown when unstated. */
    private BrokerVersion.Support support(String text) {
        Optional<BrokerVersion> found = BrokerVersion.parse(text);
        String range = drivers.systems().stream()
                .filter(s -> s.id().equals(ActiveMqModule.SYSTEM))
                .map(BrokerSystem::supportedVersions)
                .findFirst()
                .orElse("")
                .strip();
        int comma = range.indexOf(',');
        if (found.isEmpty() || range.length() < 3 || comma < 0) {
            return BrokerVersion.Support.UNKNOWN;
        }
        Optional<BrokerVersion> lower =
                BrokerVersion.parse(range.substring(1, comma).strip());
        Optional<BrokerVersion> upper = BrokerVersion.parse(
                range.substring(comma + 1, range.length() - 1).strip());
        if (lower.isEmpty()) {
            return BrokerVersion.Support.UNKNOWN;
        }
        if (found.get().compareTo(lower.get()) < 0) {
            return BrokerVersion.Support.BELOW_MINIMUM;
        }
        return upper.isPresent() && found.get().compareTo(upper.get()) >= 0
                ? BrokerVersion.Support.NEWER_THAN_TESTED
                : BrokerVersion.Support.SUPPORTED;
    }

    // ---- failures -----------------------------------------------------------------------------------------------

    private static String wordsOf(BrokerException e) {
        return DNS.equals(causeOf(e)) ? "The host name of the address does not resolve." : e.getMessage();
    }

    /** What went wrong reaching a node, from the driver's reason and, for an unreachable one, the cause chain. */
    static String causeOf(BrokerException e) {
        switch (e.reason()) {
            case ErrorReasons.TLS_HANDSHAKE_FAILED:
                return TLS;
            case ErrorReasons.CREDENTIALS_REJECTED:
                return AUTHENTICATION;
            case ErrorReasons.NOT_AUTHORIZED:
                return AUTHORIZATION;
            case ErrorReasons.ENDPOINT_NOT_FOUND, ErrorReasons.UNEXPECTED_SYSTEM:
                return WRONG_ENDPOINT;
            case ErrorReasons.UNSUPPORTED_VERSION:
                return UNSUPPORTED_VERSION;
            default:
                break;
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof UnknownHostException || t instanceof UnresolvedAddressException) {
                return DNS;
            }
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            String text = (t.getClass().getName() + " " + t.getMessage()).toLowerCase(Locale.ROOT);
            if (text.contains("refused")) {
                return REFUSED;
            }
            if (text.contains("ssl") || text.contains("certificate")) {
                return TLS;
            }
        }
        return TIMEOUT;
    }

    private static String nextStep(String cause) {
        return switch (cause) {
            case DNS -> "Check the node's host name resolves from Rahdar.";
            case REFUSED ->
                "Check the host and port, that the web console with its Jolokia agent listens there and that no"
                        + " firewall blocks it.";
            case TIMEOUT ->
                "Check the host and port are reachable from Rahdar and that a firewall is not dropping the traffic.";
            case TLS -> "Check the chosen certificate trusts the broker's and that the host name matches it.";
            case AUTHENTICATION -> "Check the user name and password of the broker's web console.";
            case AUTHORIZATION ->
                "Give the account the right to read the broker's MBeans through Jolokia (jolokia-access.xml and the"
                        + " web console's roles).";
            case WRONG_ENDPOINT ->
                "Use the broker's Jolokia address, such as http://host:8161/api/jolokia, on every node.";
            default -> "Register a cluster that runs a supported version.";
        };
    }

    // ---- the connection -----------------------------------------------------------------------------------------

    private static int watchSeconds(ActiveMqConnection connection) {
        return connection.watchIntervalSeconds() == null
                ? ActiveMqConnectionOptions.DEFAULT_WATCH_SECONDS
                : connection.watchIntervalSeconds();
    }

    private static CredentialSource credentials(ActiveMqCredentials given) {
        Credentials credentials = given == null || blankToNull(given.username()) == null
                ? new Credentials.None()
                : Credentials.usernamePassword(given.username(), given.password());
        return plane -> credentials;
    }

    /** The connection, checked as a whole: every node has a Jolokia URL and the account is complete. */
    static ActiveMqConnection validated(Connection connection) {
        if (!(connection instanceof ActiveMqConnection activeMq)) {
            throw new IllegalArgumentException(
                    "An ActiveMQ Classic cluster is registered with an ActiveMQ connection.");
        }
        validateNodes(activeMq.nodes());
        validateStoreGroups(activeMq.nodes());
        ActiveMqCredentials credentials = activeMq.credentials();
        if (credentials != null) {
            if (blankToNull(credentials.username()) == null) {
                throw new IllegalArgumentException("credentials.username is required with a password.");
            }
            if (blankToNull(credentials.password()) == null) {
                throw new IllegalArgumentException("credentials.password is required with a user name.");
            }
        }
        if (activeMq.watchIntervalSeconds() != null && activeMq.watchIntervalSeconds() < 1) {
            throw new IllegalArgumentException("watchIntervalSeconds is at least 1.");
        }
        return activeMq;
    }

    private static void validateNodes(List<ActiveMqNode> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            throw new IllegalArgumentException("Declare at least one node.");
        }
        for (ActiveMqNode node : nodes) {
            if (blankToNull(node.name()) == null) {
                throw new IllegalArgumentException("Every node needs a name.");
            }
            if (blankToNull(node.openwireUrl()) == null) {
                throw new IllegalArgumentException(
                        "Node " + node.name() + " needs an OpenWire URL: messages move over it.");
            }
            if (blankToNull(node.jolokiaUrl()) == null) {
                throw new IllegalArgumentException("Node " + node.name()
                        + " needs a Jolokia URL: every node is asked who is live, so every node needs one.");
            }
        }
    }

    private static void validateStoreGroups(List<ActiveMqNode> nodes) {
        Map<String, Integer> held = new LinkedHashMap<>();
        for (int i = 0; i < nodes.size(); i++) {
            String group = blankToNull(nodes.get(i).storeGroup());
            if (group == null) {
                continue;
            }
            if (!STORE_GROUP.matcher(group.strip()).matches()) {
                throw new IllegalArgumentException(
                        "nodes[" + i + "].storeGroup: Use at most 255 characters, with no control characters.");
            }
            held.merge(group.strip(), 1, Integer::sum);
        }
        for (int i = 0; i < nodes.size(); i++) {
            String group = blankToNull(nodes.get(i).storeGroup());
            if (group != null && held.get(group.strip()) == 1) {
                throw new IllegalArgumentException("nodes[" + i + "].storeGroup: No other node shares this store."
                        + " Choose a node to share with, or give this node its own store.");
            }
        }
    }

    // ---- what is stored -----------------------------------------------------------------------------------------

    @Override
    public Account accountOf(Connection connection) {
        ActiveMqCredentials credentials = ((ActiveMqConnection) connection).credentials();
        return credentials == null ? null : new Account(credentials.username(), credentials.password());
    }

    @Override
    public String defaultName(Connection connection) {
        return validated(connection).nodes().getFirst().name();
    }

    @Override
    public Map<String, String> endpoints(Connection connection) {
        Map<String, String> endpoints = new LinkedHashMap<>();
        if (connection instanceof ActiveMqConnection activeMq && activeMq.nodes() != null) {
            for (int i = 0; i < activeMq.nodes().size(); i++) {
                ActiveMqNode node = activeMq.nodes().get(i);
                if (node == null) {
                    continue;
                }
                putIfPresent(endpoints, "nodes[" + i + "].jolokiaUrl", node.jolokiaUrl());
                putIfPresent(endpoints, "nodes[" + i + "].openwireUrl", node.openwireUrl());
            }
        }
        return endpoints;
    }

    private static void putIfPresent(Map<String, String> endpoints, String field, String url) {
        if (url != null && !url.isBlank()) {
            endpoints.put(field, url.strip());
        }
    }

    @Override
    public Map<String, Object> auditParams(Connection connection) {
        ActiveMqConnection activeMq = (ActiveMqConnection) connection;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("system", ActiveMqModule.SYSTEM);
        params.put(
                "nodes",
                activeMq.nodes().stream()
                        .map(n -> {
                            Map<String, Object> node = new LinkedHashMap<>();
                            node.put("name", n.name());
                            node.put("openwireUrl", n.openwireUrl());
                            node.put("jolokiaUrl", n.jolokiaUrl());
                            node.put("storeGroup", blankToNull(n.storeGroup()));
                            return node;
                        })
                        .toList());
        params.put("tlsBundle", activeMq.tlsBundle());
        params.put("watchIntervalSeconds", watchSeconds(activeMq));
        params.put(
                "account",
                activeMq.credentials() == null ? null : activeMq.credentials().username());
        return params;
    }

    @Override
    @Transactional
    public void store(UUID clusterId, Connection connection) {
        int seconds = watchSeconds((ActiveMqConnection) connection);
        connections
                .findById(clusterId)
                .ifPresentOrElse(
                        existing -> existing.change(seconds),
                        () -> connections.save(new ActiveMqConnectionEntity(clusterId, seconds)));
    }

    @Override
    @Transactional(readOnly = true)
    public ActiveMqConnectionDetail detail(UUID clusterId) {
        ActiveMqConnectionEntity stored = stored(clusterId);
        CoreConnectionSettings account = settings.coreSettings(clusterId);
        return new ActiveMqConnectionDetail(
                detailsOf(storedNodes(clusterId)),
                account.username(),
                account.password() != null,
                account.tlsBundle(),
                stored.getWatchIntervalSeconds());
    }

    @Override
    @Transactional(readOnly = true)
    public Resolved edited(UUID clusterId, ConnectionUpdate requested) {
        ActiveMqConnectionEntity stored = stored(clusterId);
        CoreConnectionSettings account = settings.coreSettings(clusterId);
        ActiveMqConnectionUpdate edit = requested instanceof ActiveMqConnectionUpdate activeMq
                ? activeMq
                : new ActiveMqConnectionUpdate(ActiveMqModule.SYSTEM, null, null, null, null);

        List<ActiveMqNode> storedNodes = declaredNodes(storedNodes(clusterId));
        List<ActiveMqNode> nodes = edit.nodes() != null ? edit.nodes() : storedNodes;
        ActiveMqCredentials given = edit.credentials();
        String user = given != null && given.username() != null ? given.username() : account.username();
        String supplied = given == null ? null : blankToNull(given.password());
        boolean destinationChanged = !nodes.equals(storedNodes) || !Objects.equals(user, account.username());
        if (supplied == null && (destinationChanged || account.password() == null && user != null)) {
            throw new IllegalArgumentException("Enter the password again: the stored one is never sent to a node or"
                    + " account the cluster did not already use.");
        }
        String secret = supplied != null ? supplied : account.password();
        String bundle = edit.tlsBundle() == null ? account.tlsBundle() : blankToNull(edit.tlsBundle());
        ActiveMqConnection connection = new ActiveMqConnection(
                ActiveMqModule.SYSTEM,
                nodes,
                user == null ? null : new ActiveMqCredentials(user, secret),
                bundle,
                edit.watchIntervalSeconds() == null ? stored.getWatchIntervalSeconds() : edit.watchIntervalSeconds());
        return new Resolved(validated(connection), supplied == null ? null : new Account(user, supplied));
    }

    private ActiveMqConnectionEntity stored(UUID clusterId) {
        return connections.findById(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
    }

    private List<KnownNode> storedNodes(UUID clusterId) {
        return directory.nodes().stream()
                .filter(n -> n.clusterId().equals(clusterId))
                .sorted(Comparator.comparing(KnownNode::name))
                .toList();
    }

    /** The name of the first node of the store a node shares, or null for a node with a store of its own. */
    private static Map<String, String> storeGroups(List<KnownNode> nodes) {
        Map<String, String> byNode = new LinkedHashMap<>();
        ActiveMqPairKey.storedGroups(nodes).values().forEach(group -> {
            String first = group.getFirst().name();
            group.forEach(node -> byNode.put(node.name(), first));
        });
        return byNode;
    }

    private static List<ActiveMqNodeDetail> detailsOf(List<KnownNode> nodes) {
        Map<String, String> groups = storeGroups(nodes);
        return nodes.stream()
                .map(node -> new ActiveMqNodeDetail(
                        node.name(),
                        addressOn(node, Plane.DATA),
                        addressOn(node, Plane.MANAGEMENT),
                        groups.get(node.name())))
                .toList();
    }

    private static List<ActiveMqNode> declaredNodes(List<KnownNode> nodes) {
        Map<String, String> groups = storeGroups(nodes);
        return nodes.stream()
                .map(node -> new ActiveMqNode(
                        node.name(),
                        addressOn(node, Plane.DATA),
                        addressOn(node, Plane.MANAGEMENT),
                        groups.get(node.name())))
                .toList();
    }

    private static String addressOn(KnownNode node, Plane plane) {
        return node.endpoints().stream()
                .filter(e -> e.plane() == plane)
                .map(Endpoint::address)
                .findFirst()
                .orElse("");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
