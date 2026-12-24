package io.github.sudoitir.rahdar.platform.clusters.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.platform.broker.AccountResult;
import io.github.sudoitir.rahdar.platform.broker.BrokerAccount;
import io.github.sudoitir.rahdar.platform.broker.BrokerCapabilities;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlProblem;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlSource;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The read side of the cluster API. Every type here is a projection for the
 * browser — <strong>no credential material appears in any of them</strong>.
 *
 * <p>Response fields carry {@code @Schema} so the generated OpenAPI document
 * declares requiredness and nullability honestly (ADR-0019): a field is
 * {@code requiredMode = REQUIRED} unless it is marked {@code nullable = true}.
 * The frontend's {@code schema.d.ts} is generated from this.
 */
public interface ClusterViews {

    /** The broker system a cluster runs. */
    record SystemView(
            @Schema(requiredMode = REQUIRED, description = "The system's id, such as artemis.")
            String id,

            @Schema(requiredMode = REQUIRED, description = "The system's name for people.")
            String name) {}

    /** One kind of resource the cluster's system has, and what can be done to it. */
    record KindView(
            @Schema(requiredMode = REQUIRED, description = "The kind's id, such as artemis.queue.")
            String id,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The role the kind plays: SUBSCRIPTION, DESTINATION, ROUTE, CONSUMER and so on.")
            String resourceClass,

            @Schema(requiredMode = REQUIRED, description = "The kind's name for people, singular and plural.")
            KindName label,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Whether the kind reads a partitioned log: browsing is by partition and offset or time.")
            boolean partitioned,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "What the system can do to this kind (create, delete, pause, purge, ...), plus"
                            + " what Rahdar adds when the system provides it (reset-counters, expire).")
            List<String> verbs) {}

    /** One row in the cluster rail: rolled-up health, no detail. */
    record ClusterSummary(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String description,
            @Schema(requiredMode = REQUIRED) ClusterHealth.Level health,

            @Schema(nullable = true, description = "The first cause of a health that is not OK, in words.")
            String healthCause,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether the brokers answer: NEVER_CONTACTED, UNREACHABLE, PARTIAL or REACHABLE.")
            ClusterReach.ReachState reachability,

            @Schema(nullable = true, description = "When an answering node was last read; null while no node answers.")
            Instant lastSeenAt,

            @Schema(requiredMode = REQUIRED) int nodeCount,
            @Schema(requiredMode = REQUIRED) Instant updatedAt,
            @Schema(nullable = true) UUID environmentId,
            @Schema(requiredMode = REQUIRED) SystemView system,
            @Schema(requiredMode = REQUIRED) List<KindView> kinds,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Each feature's state, by id, so a list of clusters offers an action only where it can run.")
            Map<String, FeatureLedger.FeatureState> features) {}

    /**
     * What a check of a connection found, before anything is stored (ADR-0219): the version, every node with the
     * address it advertises and whether Rahdar reached it there, the quorum, what the account may do, and the
     * cause of a failure with the next action.
     */
    record ConnectionCheck(
            @Schema(requiredMode = REQUIRED, description = "The system's id, such as kafka.")
            String system,

            @Schema(nullable = true, description = "The version found; null when the check never reached a broker.")
            VersionFound version,

            @Schema(requiredMode = REQUIRED, description = "Whether the driver supports what was found.")
            boolean supported,

            @Schema(nullable = true, description = "The cluster's own id as the brokers report it.")
            String clusterId,

            @Schema(
                    nullable = true,
                    description = "The registered cluster that already holds this one, when the caller may read it.")
            RegisteredRef alreadyRegistered,

            @Schema(requiredMode = REQUIRED) List<NodeReach> nodes,
            @Schema(nullable = true) Quorum quorum,
            @Schema(requiredMode = REQUIRED) List<AccessFinding> access,

            @Schema(nullable = true, description = "Why the check failed, or null when it passed.")
            Failure failure,

            @Schema(
                    nullable = true,
                    description = "Artemis only: what adopting the running configuration would declare. Absent when the"
                            + " caller may not declare configuration, or the configuration feature is off.")
            AdoptionPreviewView adoption,

            @Schema(nullable = true, description = "Artemis only: the pattern the check derived management URLs from.")
            String managementUrlPattern,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "What each enabled feature adds to the check, keyed by feature id and read from a"
                            + " reachable node. Empty where a system has none.")
            Map<String, Object> contributions,

            @Schema(
                    nullable = true,
                    description = "Every endpoint the check tried, one row each, so one that is down is named even when"
                            + " another answered. Null where a system reports only its nodes.")
            List<EndpointReach> endpoints,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "What the cluster would be able to do once registered: each feature's verdict, as"
                            + " the cluster's feature ledger would hold it. Nothing is stored by a check. Empty when the"
                            + " check failed.")
            List<FeatureEntryView> features) {

        /** A check that carries no feature preview yet. */
        public ConnectionCheck(
                String system,
                VersionFound version,
                boolean supported,
                String clusterId,
                RegisteredRef alreadyRegistered,
                List<NodeReach> nodes,
                Quorum quorum,
                List<AccessFinding> access,
                Failure failure,
                AdoptionPreviewView adoption,
                String managementUrlPattern,
                Map<String, Object> contributions,
                List<EndpointReach> endpoints) {
            this(
                    system,
                    version,
                    supported,
                    clusterId,
                    alreadyRegistered,
                    nodes,
                    quorum,
                    access,
                    failure,
                    adoption,
                    managementUrlPattern,
                    contributions,
                    endpoints,
                    List.of());
        }

        public ConnectionCheck withAlreadyRegistered(RegisteredRef ref) {
            return new ConnectionCheck(
                    system,
                    version,
                    supported,
                    clusterId,
                    ref,
                    nodes,
                    quorum,
                    access,
                    failure,
                    adoption,
                    managementUrlPattern,
                    contributions,
                    endpoints,
                    features);
        }

        public ConnectionCheck withFailure(Failure cause) {
            return new ConnectionCheck(
                    system,
                    version,
                    supported,
                    clusterId,
                    alreadyRegistered,
                    nodes,
                    quorum,
                    access,
                    cause,
                    adoption,
                    managementUrlPattern,
                    contributions,
                    endpoints,
                    features);
        }

        public ConnectionCheck withFeatures(List<FeatureEntryView> preview) {
            return new ConnectionCheck(
                    system,
                    version,
                    supported,
                    clusterId,
                    alreadyRegistered,
                    nodes,
                    quorum,
                    access,
                    failure,
                    adoption,
                    managementUrlPattern,
                    contributions,
                    endpoints,
                    preview);
        }
    }

    /** One endpoint of a checked connection and whether Rahdar reached it. */
    record EndpointReach(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "MANAGEMENT or DATA, or for Kafka the service: SCHEMA_REGISTRY or CONNECT.")
            String plane,

            @Schema(requiredMode = REQUIRED, description = "The address as given, without an account.")
            String address,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "OK, UNREACHABLE, or UNUSABLE when it answered but cannot serve this cluster.")
            String outcome,

            @Schema(nullable = true, description = "The Failure causes, when unreachable.")
            String cause,

            @Schema(nullable = true) String message) {}

    /** A version as far as it is known: {@code exact} is false when only a lower bound could be read. */
    record VersionFound(
            @Schema(requiredMode = REQUIRED, description = "Such as \"at least 3.5\" or \"4.0.2\".")
            String text,

            @Schema(nullable = true, description = "The cluster's metadata mode, such as KRaft or ZooKeeper.")
            String mode,

            @Schema(requiredMode = REQUIRED) boolean exact) {}

    /** A registered cluster, named for a link. */
    record RegisteredRef(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name) {}

    /** One node of a checked cluster. */
    record NodeReach(
            @Schema(requiredMode = REQUIRED) String id,

            @Schema(nullable = true, description = "The address the node advertises; null when it was never learned.")
            String address,

            @Schema(requiredMode = REQUIRED, description = "BROKER, CONTROLLER or STORAGE.")
            List<String> functions,

            @Schema(requiredMode = REQUIRED, description = "OK or UNREACHABLE.")
            String outcome,

            @Schema(nullable = true, description = "DNS, REFUSED, TIMEOUT, TLS or AUTHENTICATION when unreachable.")
            String cause,

            @Schema(nullable = true) String message,

            @Schema(nullable = true, description = "The node's release and whether it is supported; null when unknown.")
            NodeVersion version,

            @Schema(nullable = true, description = "Artemis only: the node's pair role and how each account fared.")
            ArtemisNodeDetail artemis,

            @Schema(
                    nullable = true,
                    description = "ACTIVE, STANDBY or UNKNOWN: whether the node serves clients, as the node reports it."
                            + " Null where the check did not read it.")
            String serving) {

        /** A node whose serving state the check did not read. */
        public NodeReach(
                String id,
                String address,
                List<String> functions,
                String outcome,
                String cause,
                String message,
                NodeVersion version,
                ArtemisNodeDetail artemis) {
            this(id, address, functions, outcome, cause, message, version, artemis, null);
        }
    }

    /** What only an Artemis node reports: its HA role, where its management URL came from, and each account's result. */
    record ArtemisNodeDetail(
            @Schema(nullable = true, description = "The broker's own node id.")
            String nativeNodeId,

            @Schema(requiredMode = REQUIRED) String haRole,
            @Schema(nullable = true) ManagementUrlSource urlSource,
            @Schema(nullable = true) ManagementUrlProblem urlProblem,
            @Schema(requiredMode = REQUIRED) AccountResult management,
            @Schema(requiredMode = REQUIRED) AccountResult core) {}

    /** The controller quorum, or why it cannot be read. */
    record Quorum(
            @Schema(requiredMode = REQUIRED) boolean available,
            @Schema(nullable = true) String reason,
            @Schema(nullable = true) String leader,
            @Schema(nullable = true) Integer voters) {}

    /** What the account may do, one capability at a time. */
    record AccessFinding(
            @Schema(requiredMode = REQUIRED) String capability,

            @Schema(requiredMode = REQUIRED, description = "AVAILABLE, UNAVAILABLE or UNKNOWN.")
            String status,

            @Schema(requiredMode = REQUIRED) String reason,

            @Schema(
                    nullable = true,
                    description = "What to change on the broker so the capability is available: the broker.xml"
                            + " snippet for Artemis, the command for Kafka.")
            String snippet,

            @Schema(nullable = true, description = "The driver's remedy, with its media type, where it gives one.")
            AccessRemedy remedy,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "False when the feature cannot exist on this system, so it is shown as not"
                            + " applicable with its reason and never as unavailable.")
            boolean applicable,

            @Schema(
                    nullable = true,
                    description = "Why it is unavailable, when it is known: version, mode, configuration or account.")
            String cause) {

        /** A finding for a feature the system could offer: applicable, with no cause given. */
        public AccessFinding(String capability, String status, String reason, String snippet, AccessRemedy remedy) {
            this(capability, status, reason, snippet, remedy, true, null);
        }

        /** A finding whose applicability is stated and which gives no cause. */
        public AccessFinding(
                String capability,
                String status,
                String reason,
                String snippet,
                AccessRemedy remedy,
                boolean applicable) {
            this(capability, status, reason, snippet, remedy, applicable, null);
        }
    }

    /** A driver's remedy for an unavailable capability. */
    record AccessRemedy(
            @Schema(requiredMode = REQUIRED) String text,
            @Schema(requiredMode = REQUIRED) String snippet,

            @Schema(requiredMode = REQUIRED, description = "Such as application/xml or text/x-shellscript.")
            String mediaType) {}

    /** A node's release and where it sits against the range the system's driver is tested on. */
    record NodeVersion(
            @Schema(requiredMode = REQUIRED) String text,

            @Schema(requiredMode = REQUIRED, description = "Where the release sits against the supported range.")
            BrokerVersion.Support support) {}

    /** Why a check failed and what to do next. */
    record Failure(
            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "DNS, REFUSED, TIMEOUT, TLS, AUTHENTICATION, AUTHORIZATION, UNSUPPORTED_VERSION, two-serving for a group of nodes with a"
                                    + " shared store in which more than one node serves, or, for a Kafka"
                                    + " cluster whose bootstrap server answered but whose brokers advertise addresses Rahdar cannot reach,"
                                    + " ADVERTISED_UNREACHABLE. For a RabbitMQ cluster, WRONG_ENDPOINT when a management address answers"
                                    + " but is not a RabbitMQ management API, and DATA_UNREACHABLE when AMQP endpoints were given and none"
                                    + " accepts a connection.")
            String cause,

            @Schema(requiredMode = REQUIRED) String message,
            @Schema(requiredMode = REQUIRED) String next) {}

    /** The full cluster screen payload. */
    record ClusterDetail(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String description,
            @Schema(requiredMode = REQUIRED) TopologyView topology,
            @Schema(requiredMode = REQUIRED) ClusterFeaturesView features,
            @Schema(requiredMode = REQUIRED) HealthView health,
            @Schema(nullable = true) UUID environmentId,

            @Schema(
                    nullable = true,
                    description = "How Rahdar reaches the cluster. Absent for a caller who sees the cluster only"
                            + " through a team's subscriptions")
            ClusterConnectionDetail connection,

            @Schema(requiredMode = REQUIRED) SystemView system,
            @Schema(requiredMode = REQUIRED) List<KindView> kinds) {}

    /** {@code PATCH /clusters/{id}}: the cluster as the edit left it. */
    record ClusterConnectionView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String description,
            @Schema(requiredMode = REQUIRED) ClusterConnectionDetail connection) {}

    /**
     * What an operator may edit about a cluster's connection ({@code PATCH /clusters/{id}}), minus both
     * passwords, which are never returned.
     */
    record ClusterConnectionDetail(
            @Schema(nullable = true) String managementUrlPattern,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The management URLs the operator gave as seeds, from the nodes that hold one")
            List<String> seedUrls,

            @Schema(nullable = true) String tlsBundle,
            @Schema(nullable = true) String managementUsername,

            @Schema(
                    nullable = true,
                    description = "The Core account's user name, or null while Core uses the management account")
            String coreUsername,

            @Schema(nullable = true, description = "A Kafka cluster's connection; null for other systems.")
            KafkaConnectionDetail kafka,

            @Schema(nullable = true, description = "A RabbitMQ cluster's connection; null for other systems.")
            RabbitMqConnectionDetail rabbitmq,

            @Schema(nullable = true, description = "An ActiveMQ Classic cluster's connection; null for other systems.")
            ActiveMqConnectionDetail activemq,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Whether the server's clusters file declares the cluster, so that it is changed there.")
            boolean declared) {}

    /** How a cluster of a driver-reached system is connected, as stored: never a secret. */
    sealed interface SystemConnectionDetail
            permits KafkaConnectionDetail, RabbitMqConnectionDetail, ActiveMqConnectionDetail {}

    /** How an ActiveMQ Classic cluster is reached, as stored: never a secret. */
    record ActiveMqConnectionDetail(
            @Schema(requiredMode = REQUIRED) List<ActiveMqNodeDetail> nodes,

            @Schema(nullable = true, description = "The account's user name; null when none is stored.")
            String username,

            @Schema(requiredMode = REQUIRED, description = "Whether a password is stored.")
            boolean secretStored,

            @Schema(nullable = true) String tlsBundle,
            @Schema(requiredMode = REQUIRED) int watchIntervalSeconds)
            implements SystemConnectionDetail {}

    /** One stored ActiveMQ Classic node and where it is reached. */
    record ActiveMqNodeDetail(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String openwireUrl,
            @Schema(requiredMode = REQUIRED) String jolokiaUrl,

            @Schema(
                    nullable = true,
                    description = "For a node that shares its message store with others, the name of the first"
                            + " node of that group; null for a node with its own store.")
            String storeGroup) {}

    /** How a RabbitMQ cluster is reached, as stored: never a secret. */
    record RabbitMqConnectionDetail(
            @Schema(requiredMode = REQUIRED) List<String> managementUrls,

            @Schema(requiredMode = REQUIRED, description = "Empty when the cluster is managed without a data plane.")
            List<String> amqpEndpoints,

            @Schema(nullable = true, description = "The account's user name; null for a token or no account.")
            String username,

            @Schema(requiredMode = REQUIRED, description = "Whether the account signs in with a bearer token.")
            boolean tokenAuth,

            @Schema(requiredMode = REQUIRED, description = "Whether a password or token is stored.")
            boolean secretStored,

            @Schema(nullable = true) String tlsBundle,
            @Schema(requiredMode = REQUIRED) String eventVhost,
            @Schema(requiredMode = REQUIRED) int watchIntervalSeconds)
            implements SystemConnectionDetail {}

    /** How a Kafka cluster is reached, as stored: never a secret. */
    record KafkaConnectionDetail(
            @Schema(requiredMode = REQUIRED) List<String> bootstrapServers,
            @Schema(requiredMode = REQUIRED) String securityProtocol,
            @Schema(nullable = true) String saslMechanism,

            @Schema(
                    nullable = true,
                    description = "The account's user name, or the OAuth client's id; null for a token or no account.")
            String username,

            @Schema(requiredMode = REQUIRED, description = "Whether a password or token is stored.")
            boolean secretStored,

            @Schema(nullable = true) String tlsBundle,
            @Schema(nullable = true) String clientId,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"none", "confluent"})
            String registryKind,

            @Schema(nullable = true) String registryUrl,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether a registry credential is stored. The credential itself is never returned.")
            boolean registrySecretStored,

            @Schema(nullable = true, description = "The Kafka Connect REST API's base URL, when one is registered.")
            String connectUrl,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether a Connect credential is stored. The credential itself is never returned.")
            boolean connectSecretStored,

            @Schema(nullable = true, description = "Where the account signs in, when it is an OAuth client.")
            String oauthTokenUrl,

            @Schema(nullable = true) String oauthScope,

            @Schema(nullable = true, description = "What the brokers are sent beside an OAuth client's token, by name.")
            Map<String, String> oauthExtensions)
            implements SystemConnectionDetail {}

    /** One broker endpoint — a {@code broker_node} row, minus anything secret. */
    record NodeEndpointView(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String artemisNodeId,
            @Schema(nullable = true) String jolokiaUrl,
            @Schema(nullable = true) String coreUrl,
            @Schema(requiredMode = REQUIRED) String haRole,
            @Schema(requiredMode = REQUIRED) String state,
            @Schema(requiredMode = REQUIRED) boolean active,
            @Schema(nullable = true) Boolean replicaSync,
            @Schema(nullable = true) String version,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Where version sits against the range Rahdar supports for the node's system")
            BrokerVersion.Support versionSupport,

            @Schema(nullable = true) String lastError,

            @Schema(
                    nullable = true,
                    description = "Why the last call to the node failed. NOT_AUTHORIZED means the broker knows"
                            + " the account but an ACL or permission refused the call.")
            BrokerConnectionException.Kind lastErrorKind,

            @Schema(nullable = true) Instant lastSeenAt,

            @Schema(nullable = true, description = "Where the management URL came from; null while there is none")
            ManagementUrlSource urlSource,

            @Schema(nullable = true, description = "Why the node has no management URL")
            ManagementUrlProblem urlProblem,

            @Schema(requiredMode = REQUIRED, description = "Whether an operator set the Core URL")
            boolean coreUrlManual,

            @Schema(requiredMode = REQUIRED) boolean manageable) {

        /** The endpoint without where it is reached or what went wrong reaching it. */
        public NodeEndpointView withoutConnectionDetails() {
            return new NodeEndpointView(
                    id,
                    name,
                    artemisNodeId,
                    null,
                    null,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    version,
                    versionSupport,
                    null,
                    null,
                    lastSeenAt,
                    urlSource,
                    urlProblem,
                    coreUrlManual,
                    manageable);
        }
    }

    /** An HA pair (or standalone) keyed by NodeID. */
    record LogicalNodeView(
            @Schema(nullable = true) String artemisNodeId,
            @Schema(requiredMode = REQUIRED) String splitBrain,
            @Schema(requiredMode = REQUIRED) boolean replicationBehind,
            @Schema(requiredMode = REQUIRED) List<NodeEndpointView> endpoints) {

        public LogicalNodeView withoutConnectionDetails() {
            return new LogicalNodeView(
                    artemisNodeId,
                    splitBrain,
                    replicationBehind,
                    endpoints.stream()
                            .map(NodeEndpointView::withoutConnectionDetails)
                            .toList());
        }
    }

    /** {@code GET /clusters/{id}/topology}. */
    record TopologyView(
            @Schema(requiredMode = REQUIRED) UUID clusterId,
            @Schema(requiredMode = REQUIRED) List<LogicalNodeView> nodes) {

        /** The topology without the management and Core URLs of its nodes, or their last errors. */
        public TopologyView withoutConnectionDetails() {
            return new TopologyView(
                    clusterId,
                    nodes.stream()
                            .map(LogicalNodeView::withoutConnectionDetails)
                            .toList());
        }
    }

    /** {@code GET /clusters/{id}/features}: what the cluster can do, assessed by the replica that owns it (ADR-0258). */
    record ClusterFeaturesView(
            @Schema(requiredMode = REQUIRED, description = "Changes only when an entry does.")
            long revision,

            @Schema(nullable = true, description = "When the owner last reached the cluster; null while pending.")
            Instant assessedAt,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "The last attempt could not reach the cluster, so the entries are older than they look.")
            boolean stale,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Not assessed yet: the entries are what is known without asking a broker.")
            boolean pending,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Hosts, releases and configuration snippets are withheld from this caller.")
            boolean redacted,

            @Schema(
                    nullable = true,
                    description = "The cluster's metadata mode, KRaft or ZooKeeper, when it can be read; null when"
                            + " it is not known.")
            String mode,

            @Schema(requiredMode = REQUIRED) List<FeatureEntryView> entries) {}

    /** {@code POST /clusters/{id}/features/check}: what came of the check, and what the cluster can do since. */
    record ClusterFeatureCheckView(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "The brokers answered this check, or one made in the ten seconds before it. When"
                            + " false, nothing was checked and the features are as they were.")
            boolean answered,

            @Schema(requiredMode = REQUIRED) ClusterFeaturesView features) {}

    /** One feature's verdict for one cluster. */
    record FeatureEntryView(
            @Schema(requiredMode = REQUIRED, description = "Dotted id, such as kafka.schemas.")
            String id,

            @Schema(requiredMode = REQUIRED) String label,

            @Schema(requiredMode = REQUIRED, description = "The navigation group the feature belongs to.")
            String group,

            @Schema(requiredMode = REQUIRED) ClusterFeatureDef.Access access,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "REFUSED means the cluster can do it and the broker refuses it to the connection's"
                            + " account; a request through it is still sent to the broker, which has the last word.")
            FeatureLedger.FeatureState state,

            @Schema(requiredMode = REQUIRED, description = "Why; empty when the feature is available and has no note.")
            String reason,

            @Schema(nullable = true, description = "What to do to turn it on, when something can be done.")
            FeatureRemedyView remedy,

            @Schema(requiredMode = REQUIRED, description = "Each node's release, where the feature needs one.")
            List<FeatureNodeView> nodes) {}

    /** What to do to turn a feature on. */
    record FeatureRemedyView(
            @Schema(requiredMode = REQUIRED) FeatureLedger.RemedyKind kind,
            @Schema(requiredMode = REQUIRED) String text,

            @Schema(nullable = true, description = "A configuration fragment or command to copy.")
            String snippet,

            @Schema(nullable = true, description = "Such as application/xml or text/plain.")
            String mediaType,

            @Schema(nullable = true) String targetVersion,

            @Schema(
                    nullable = true,
                    description =
                            "Why the feature is missing, when it is known: version, mode, configuration or account.")
            String cause) {}

    /** One node's release against a feature that needs a release. */
    record FeatureNodeView(
            @Schema(requiredMode = REQUIRED) UUID nodeId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String version,
            @Schema(requiredMode = REQUIRED) boolean supported,

            @Schema(requiredMode = REQUIRED, description = "The node has not reported a release Rahdar can read.")
            boolean unknown) {}

    /** {@code GET /clusters/{id}/health}. */
    record HealthView(
            @Schema(requiredMode = REQUIRED) UUID clusterId,
            @Schema(requiredMode = REQUIRED) String level,
            @Schema(requiredMode = REQUIRED) List<String> liveEndpointNames,
            @Schema(requiredMode = REQUIRED) String splitBrain,
            @Schema(requiredMode = REQUIRED) boolean replicationBehind,
            @Schema(requiredMode = REQUIRED) List<String> notes,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The accounts a broker rejected, and on which nodes, so the view can link to"
                            + " where the account is edited")
            List<CredentialRejectionView> credentialRejections) {}

    /** One account the brokers refused, with the nodes that refused it. */
    record CredentialRejectionView(
            @Schema(requiredMode = REQUIRED) BrokerAccount account,
            @Schema(requiredMode = REQUIRED) List<String> nodeNames) {}

    /** One node as a connection check found it: its address, and what each account did there. */
    record NodeProbeView(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String haRole,
            @Schema(nullable = true) String artemisNodeId,
            @Schema(nullable = true) String version,
            @Schema(nullable = true) String managementUrl,
            @Schema(nullable = true) ManagementUrlSource urlSource,
            @Schema(nullable = true) ManagementUrlProblem urlProblem,
            @Schema(requiredMode = REQUIRED) AccountResult management,
            @Schema(requiredMode = REQUIRED) AccountResult core) {}

    /** How many entries of each section adopting the running configuration would declare. */
    record AdoptionCountsView(
            @Schema(requiredMode = REQUIRED) int addresses,
            @Schema(requiredMode = REQUIRED) int addressSettings,
            @Schema(requiredMode = REQUIRED) int securitySettings,
            @Schema(requiredMode = REQUIRED) int diverts) {}

    /** What adopting the running configuration at registration would declare, for review. */
    record AdoptionPreviewView(
            @Schema(requiredMode = REQUIRED) AdoptionCountsView counts,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Items the live nodes report differently, each naming the nodes and their values")
            List<String> disagreements,

            @Schema(requiredMode = REQUIRED) List<String> notes) {}

    /** What the Jolokia check found, before it is laid out as a {@link ConnectionCheck}. Never sent as it is. */
    record RegisterPreview(
            @Schema(requiredMode = REQUIRED) BrokerCapabilities capabilities,
            @Schema(requiredMode = REQUIRED) int reachableSeeds,
            @Schema(requiredMode = REQUIRED) int discoveredNodes,
            @Schema(requiredMode = REQUIRED) TopologyView topology,

            @Schema(requiredMode = REQUIRED, description = "The pattern the check derived management URLs from")
            String managementUrlPattern,

            @Schema(requiredMode = REQUIRED, description = "One row per node the check found")
            List<NodeProbeView> nodes,

            @Schema(
                    nullable = true,
                    description = "What adopting the running configuration would declare. Absent when the caller"
                            + " may not declare configuration, or the configuration feature is off")
            AdoptionPreviewView adoption,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "What each enabled feature adds to the check, keyed by feature id and"
                            + " read from the reachable node. brokerconfig contributes a"
                            + " ConfigRecommendationsView: what to declare once the cluster is registered")
            Map<String, Object> contributions) {}
}
