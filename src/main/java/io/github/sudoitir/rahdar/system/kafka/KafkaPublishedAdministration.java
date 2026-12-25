package io.github.sudoitir.rahdar.system.kafka;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.system.kafka.KafkaBrokerConfigChanges.BrokerConfigParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorControlParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaHangingAborts.HangingAbortParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaReplication.CancelParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaReplication.ElectParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaReplication.ReassignParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaSchemaBindings.BindingParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaSchemaReviews.SchemaWriteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTransactionAborts.AbortParams;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaReplicationViews.PartitionSelection;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaReplicationViews.ReplicaMoveRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaReplicationViews.SelectedPartition;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaSchemaViews;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The operations on a Kafka cluster's brokers, partitions, transactions, connectors and schemas that can be run by their
 * type (ADR-0282). Each takes its parameters from the service its own endpoint calls, which checks the permission first
 * and pins the state it read.
 */
@Configuration(proxyBeanMethods = false)
class KafkaPublishedAdministration {

    private static final String CLUSTER = "The id of the cluster.";

    record BrokerConfigInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "A broker's number, or default for every broker.")
            String broker,

            @Schema(description = "Settings to change, by name.")
            Map<String, String> set,

            @Schema(description = "Settings to put back to their default, by name.")
            List<String> remove) {}

    record PartitionRef(
            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) Integer partition) {}

    record PartitionsInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "Each partition by its topic and number.")
            List<PartitionRef> partitions) {

        PartitionSelection selection() {
            return new PartitionSelection(
                    partitions.stream()
                            .map(p -> new SelectedPartition(p.topic(), p.partition()))
                            .toList(),
                    null);
        }
    }

    record ReassignInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) Integer partition,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The numbers of the brokers that hold it afterwards, the preferred leader first.")
            List<Integer> replicas,

            @Schema(requiredMode = REQUIRED, description = "How fast the move may copy, in bytes per second.")
            Long throttleBytesPerSecond) {}

    record TransactionInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String transactionalId) {}

    record HangingTransactionInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) Integer partition,
            @Schema(requiredMode = REQUIRED) Long producerId) {}

    enum ConnectorChange {
        CREATE,
        UPDATE,
        DELETE
    }

    record ConnectorChangeInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) ConnectorChange action,

            @Schema(requiredMode = REQUIRED, description = "The connector's name.")
            String name,

            @Schema(
                    description =
                            "To create: every setting, by name. To update: the ones that change; a hidden value that"
                                    + " is left out is kept.")
            Map<String, String> set,

            @Schema(description = "To update: settings to remove, by name.")
            List<String> remove) {

        /** The values are never printed. */
        @Override
        public String toString() {
            return "ConnectorChangeInput[clusterId=" + clusterId + ", action=" + action + ", name=" + name + ", set="
                    + (set == null ? null : set.keySet()) + ", remove=" + remove + "]";
        }
    }

    enum ConnectorControl {
        PAUSE,
        RESUME,
        RESTART
    }

    record ConnectorControlInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) ConnectorControl action,

            @Schema(requiredMode = REQUIRED, description = "The connector's name.")
            String name,

            @Schema(description = "With RESTART: restart its tasks too.")
            Boolean includeTasks,

            @Schema(description = "With RESTART: only what has failed.")
            Boolean onlyFailed) {}

    enum SchemaChange {
        REGISTER,
        SET_COMPATIBILITY,
        DELETE
    }

    record SchemaInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) SchemaChange action,

            @Schema(description = "The subject. Without it, SET_COMPATIBILITY changes the registry's default.")
            String subject,

            @Schema(
                    description = "To register.",
                    allowableValues = {"AVRO", "PROTOBUF", "JSON"})
            String schemaType,

            @Schema(description = "To register: the schema's text.")
            String schema,

            @Schema(
                    description = "To set the compatibility.",
                    allowableValues = {
                        "BACKWARD",
                        "BACKWARD_TRANSITIVE",
                        "FORWARD",
                        "FORWARD_TRANSITIVE",
                        "FULL",
                        "FULL_TRANSITIVE",
                        "NONE"
                    })
            String level,

            @Schema(description = "To delete: the schemas too, which cannot be restored.")
            Boolean permanent) {}

    record BindingInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String topic,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"key", "value"})
            String side,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"avro", "protobuf", "json"})
            String serde) {}

    @Bean
    PublishedOperation<BrokerConfigInput, BrokerConfigParams> publishedBrokerConfig(
            KafkaBrokerConfigs configs, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                BrokerConfigParams.class,
                BrokerConfigInput.class,
                BrokerConfigInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_CONFIG_MANAGE),
                "Changes the settings of one Kafka broker, or of all of them, while they run.",
                i -> new BrokerConfigParams(
                        i.clusterId(),
                        i.broker(),
                        i.set(),
                        i.remove(),
                        configs.preview(i.clusterId(), i.broker(), new ConfigChangeRequest(i.set(), i.remove(), null))
                                .etag()));
    }

    @Bean
    PublishedOperation<PartitionsInput, ElectParams> publishedElection(
            KafkaReplication replication, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                ElectParams.class,
                PartitionsInput.class,
                PartitionsInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_PREFERRED_ELECTION),
                "Moves the leadership of Kafka partitions back to their preferred brokers.",
                i -> replication.planElection(i.clusterId(), i.selection()));
    }

    @Bean
    PublishedOperation<ReassignInput, ReassignParams> publishedReassignment(
            KafkaReplication replication, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                ReassignParams.class,
                ReassignInput.class,
                ReassignInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_REASSIGNMENT),
                "Moves the replicas of a Kafka partition to other brokers, no faster than the limit given.",
                i -> replication.planReassign(
                        i.clusterId(),
                        i.topic(),
                        i.partition(),
                        new ReplicaMoveRequest(i.replicas(), i.throttleBytesPerSecond(), null)));
    }

    @Bean
    PublishedOperation<PartitionsInput, CancelParams> publishedReassignmentCancel(
            KafkaReplication replication, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                CancelParams.class,
                PartitionsInput.class,
                PartitionsInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_REASSIGNMENT),
                "Cancels replica moves that are still under way, so the partitions stay where they were.",
                i -> replication.planCancel(i.clusterId(), i.selection()));
    }

    @Bean
    PublishedOperation<TransactionInput, AbortParams> publishedTransactionAbort(
            KafkaTransactionAborts aborts, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                AbortParams.class,
                TransactionInput.class,
                TransactionInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_TRANSACTIONS),
                "Aborts a Kafka transaction that is open past its timeout, and fences its producer.",
                i -> aborts.plan(i.clusterId(), i.transactionalId()));
    }

    @Bean
    PublishedOperation<HangingTransactionInput, HangingAbortParams> publishedHangingAbort(
            KafkaHangingAborts aborts, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                HangingAbortParams.class,
                HangingTransactionInput.class,
                HangingTransactionInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_TRANSACTIONS),
                "Aborts a hanging transaction on one Kafka partition, so its readers can go on, and fences its"
                        + " producer.",
                i -> aborts.plan(i.clusterId(), i.topic(), i.partition(), i.producerId()));
    }

    @Bean
    PublishedOperation<ConnectorChangeInput, ConnectorChangeParams> publishedConnectorChange(
            KafkaConnectorChanges connectors, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                ConnectorChangeParams.class,
                ConnectorChangeInput.class,
                ConnectorChangeInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_CONNECTORS_MANAGE),
                "Creates, updates or deletes a Kafka Connect connector. An update restarts its tasks.",
                i -> {
                    boolean settings = i.set() != null && !i.set().isEmpty();
                    boolean removals = i.remove() != null && !i.remove().isEmpty();
                    return switch (i.action()) {
                        case CREATE -> {
                            unused(removals, "remove", i.action());
                            yield connectors.planCreate(i.clusterId(), i.name(), i.set());
                        }
                        case UPDATE -> connectors.planUpdate(i.clusterId(), i.name(), i.set(), i.remove());
                        case DELETE -> {
                            unused(settings, "set", i.action());
                            unused(removals, "remove", i.action());
                            yield connectors.planDelete(i.clusterId(), i.name());
                        }
                    };
                });
    }

    @Bean
    PublishedOperation<ConnectorControlInput, ConnectorControlParams> publishedConnectorControl(
            KafkaConnectorChanges connectors, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                ConnectorControlParams.class,
                ConnectorControlInput.class,
                ConnectorControlInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_CONNECTORS_MANAGE),
                "Pauses, resumes or restarts a Kafka Connect connector.",
                i -> {
                    if (i.action() != ConnectorControl.RESTART) {
                        unused(i.includeTasks() != null, "includeTasks", i.action());
                        unused(i.onlyFailed() != null, "onlyFailed", i.action());
                    }
                    return connectors.planControl(
                            i.clusterId(), i.name(), i.action().name(), i.includeTasks(), i.onlyFailed());
                });
    }

    @Bean
    PublishedOperation<SchemaInput, SchemaWriteParams> publishedSchemaWrite(
            KafkaSchemaReviews schemas, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                SchemaWriteParams.class,
                SchemaInput.class,
                SchemaInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_SCHEMAS_MANAGE),
                "Registers a schema, sets which changes a subject accepts, or deletes a subject.",
                i -> {
                    boolean register = i.action() == SchemaChange.REGISTER;
                    unused(!register && i.schemaType() != null, "schemaType", i.action());
                    unused(!register && i.schema() != null, "schema", i.action());
                    unused(i.action() != SchemaChange.SET_COMPATIBILITY && i.level() != null, "level", i.action());
                    unused(i.action() != SchemaChange.DELETE && i.permanent() != null, "permanent", i.action());
                    return switch (i.action()) {
                        case REGISTER ->
                            schemas.planRegister(
                                    i.clusterId(),
                                    needed(i.subject(), "subject"),
                                    KafkaSchemaViews.type(needed(i.schemaType(), "schemaType")),
                                    needed(i.schema(), "schema"));
                        case SET_COMPATIBILITY ->
                            schemas.planCompatibility(
                                    i.clusterId(),
                                    // An empty name would otherwise change every subject.
                                    i.subject() == null ? null : needed(i.subject(), "subject"),
                                    KafkaSchemaViews.level(needed(i.level(), "level")));
                        case DELETE ->
                            schemas.planDelete(
                                    i.clusterId(), needed(i.subject(), "subject"), Boolean.TRUE.equals(i.permanent()));
                    };
                });
    }

    @Bean
    PublishedOperation<BindingInput, BindingParams> publishedSchemaBinding(
            KafkaSchemaBindings bindings, ClusterFeatureGuard guard) {
        return new KafkaPublished<>(
                BindingParams.class,
                BindingInput.class,
                BindingInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_SCHEMAS_MANAGE),
                "Chooses how the keys or the values of a Kafka topic are decoded when they are shown.",
                i -> new BindingParams(
                        i.clusterId(),
                        i.topic(),
                        i.side(),
                        i.serde(),
                        bindings.preview(i.clusterId(), i.topic(), i.side(), i.serde())
                                .etag()));
    }

    private static String needed(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("The input needs \"" + field + "\" for this action.");
        }
        return value;
    }

    /** A field that the action would ignore is refused, because whoever sent it expects it to do something. */
    private static void unused(boolean sent, String field, Enum<?> action) {
        if (sent) {
            throw new IllegalArgumentException("\"" + field + "\" has no part in " + action + ".");
        }
    }
}
