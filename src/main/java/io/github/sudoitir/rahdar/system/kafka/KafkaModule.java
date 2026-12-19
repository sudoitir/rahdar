package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.PermissionDef;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.system.kafka.mcp.KafkaMcpToolDefs;

/** What only Apache Kafka has: its registration, health and the Kafka namespace (ADR-0216). Module descriptor (ADR-0070). */
public final class KafkaModule {

    /** The broker SDK's id of the system, which prefixes its kinds. */
    public static final String SYSTEM = "kafka";

    public static final String TRANSACTION_READ = "transaction:read";

    public static final String TRANSACTION_ABORT = "transaction:abort";

    public static final String SCHEMA_READ = "schema:read";

    public static final String SCHEMA_WRITE = "schema:write";

    public static final String QUOTA_READ = "quota:read";

    public static final String QUOTA_WRITE = "quota:write";

    public static final String CONNECTOR_READ = "connector:read";

    public static final String CONNECTOR_WRITE = "connector:write";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(SYSTEM)
            .title("Kafka")
            .kind(FeatureDescriptor.Kind.PLATFORM)
            .required(true)
            .permission(PermissionDef.cluster(
                    TRANSACTION_READ, "See a Kafka cluster's transactions", Permissions.CLUSTER_READ))
            .permission(PermissionDef.cluster(
                    TRANSACTION_ABORT, "Abort a Kafka cluster's hanging transactions", TRANSACTION_READ))
            .permission(PermissionDef.cluster(
                    SCHEMA_READ,
                    "See a cluster's schema registry, subjects and compatibility",
                    Permissions.CLUSTER_READ))
            .permission(PermissionDef.cluster(
                    SCHEMA_WRITE, "Register schemas, change compatibility and delete subjects", SCHEMA_READ))
            .permission(
                    PermissionDef.cluster(QUOTA_READ, "See a Kafka cluster's client quotas", Permissions.CLUSTER_READ))
            .permission(
                    PermissionDef.cluster(QUOTA_WRITE, "Set and remove a Kafka cluster's client quotas", QUOTA_READ))
            .permission(PermissionDef.cluster(
                    CONNECTOR_READ,
                    "See a Kafka cluster's Connect connectors, tasks and plugins",
                    Permissions.CLUSTER_READ))
            .permission(PermissionDef.cluster(
                    CONNECTOR_WRITE,
                    "Create, change, pause, restart and delete a Kafka cluster's Connect connectors",
                    CONNECTOR_READ))
            .mcpTools(KafkaMcpToolDefs.ALL)
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_GROUPS,
                    "Consumer groups",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA)))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_REPLICATION,
                    "Replication",
                    "observe",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA)))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_ACLS,
                    "ACLs",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.authorizer")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_TRANSACTIONS,
                    "Transactions",
                    "activity",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.transaction-listing")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_SCHEMAS,
                    "Schemas",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.schema-registry")))
            .clusterFeature(ClusterFeatureDef.write(
                    ClusterFeatureIds.KAFKA_SCHEMAS_MANAGE,
                    "Change schemas",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.schema-registry")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_QUOTAS,
                    "Client quotas",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.client-quotas")))
            .clusterFeature(ClusterFeatureDef.write(
                    ClusterFeatureIds.KAFKA_QUOTAS_MANAGE,
                    "Change client quotas",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.client-quotas")))
            .clusterFeature(ClusterFeatureDef.write(
                    ClusterFeatureIds.KAFKA_CONFIG_MANAGE,
                    "Change topic and broker configuration",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.broker-config-write")))
            .clusterFeature(ClusterFeatureDef.write(
                    ClusterFeatureIds.KAFKA_GROUPS_DELETE,
                    "Delete consumer groups",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.group-offset-delete")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_CONNECTORS,
                    "Kafka Connect",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.connect")))
            .clusterFeature(ClusterFeatureDef.write(
                    ClusterFeatureIds.KAFKA_CONNECTORS_MANAGE,
                    "Change Kafka Connect connectors",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.connect")))
            .clusterFeature(ClusterFeatureDef.write(
                    ClusterFeatureIds.KAFKA_REASSIGNMENT,
                    "Move replicas",
                    "observe",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.reassignment")))
            .clusterFeature(ClusterFeatureDef.write(
                    ClusterFeatureIds.KAFKA_PREFERRED_ELECTION,
                    "Elect preferred leaders",
                    "observe",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.preferred-election")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_SHARE_GROUPS,
                    "Share groups",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.share-groups")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_STREAMS_GROUPS,
                    "Streams groups",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.streams-groups")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_CONSUMER_PROTOCOL_GROUPS,
                    "Consumer-protocol groups",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.consumer-protocol-groups")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_ELIGIBLE_LEADERS,
                    "Eligible leader replicas",
                    "observe",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.eligible-leaders")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_FENCED_BROKERS,
                    "Fenced brokers",
                    "observe",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.fenced-brokers")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_TIERED_OFFSETS,
                    "Tiered-storage offsets",
                    "messaging",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.tiered-offsets")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.KAFKA_QUORUM,
                    "Controller quorum",
                    "observe",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA),
                    ClusterFeatureDef.capability("kafka.quorum")))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.SYSTEM_KAFKA,
                    "Kafka",
                    "configuration",
                    ClusterFeatureDef.onSystem(ClusterFeatureIds.KAFKA)))
            .build();

    private KafkaModule() {}
}
