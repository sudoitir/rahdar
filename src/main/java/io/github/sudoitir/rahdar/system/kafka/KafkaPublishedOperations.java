package io.github.sudoitir.rahdar.system.kafka;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.system.kafka.KafkaAclChanges.AclChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaOffsetResets.OffsetResetParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaChanges.QuotaChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicConfigChanges.ConfigChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.CreateParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.CreateRequest;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.DeleteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.GroupDeleteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.PartitionsParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.PreviewView;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.EntityPart;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.OffsetRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The Kafka operations that can be run by their type (ADR-0282). Each resolves its input through the same preview its own
 * endpoint uses, which checks the permission first, and pins the state that preview saw.
 */
@Configuration(proxyBeanMethods = false)
class KafkaPublishedOperations {

    private static final String CLUSTER = "The id of the cluster.";

    /** These offer a way back when they run ({@link io.github.sudoitir.rahdar.kernel.gate.WayBack}). */
    private static final Set<Class<?>> REVERSIBLE =
            Set.of(OffsetResetInput.class, TopicConfigInput.class, QuotaInput.class);

    record TopicCreateInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String topic,

            @Schema(description = "The cluster's default when absent.")
            Integer partitions,

            @Schema(description = "The cluster's default when absent.")
            Integer replicationFactor,

            @Schema(
                    description = "cleanup.policy, retention.ms, retention.bytes, max.message.bytes or"
                            + " min.insync.replicas, by name.")
            Map<String, String> settings) {}

    record TopicDeleteInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String topic,

            @Schema(description = "Delete it even when it holds more records than the bulk limit.")
            Boolean override) {}

    record PartitionsInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String topic,

            @Schema(requiredMode = REQUIRED, description = "How many it has afterwards.")
            Integer partitions) {}

    record GroupDeleteInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String group) {}

    record TopicConfigInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String topic,

            @Schema(description = "Settings to override, by name.")
            Map<String, String> set,

            @Schema(description = "Overrides to remove, by name.")
            List<String> remove) {}

    record OffsetResetInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED) String group,

            @Schema(description = "Every topic of the group when absent.")
            List<String> topics,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"earliest", "latest", "time", "offset", "offsets"})
            String to,

            @Schema(description = "An ISO-8601 instant for time, an offset for offset.")
            String value,

            @Schema(description = "For offsets: the offset of each partition to move, by topic and partition.")
            Map<String, Map<String, Long>> offsets) {}

    record QuotaInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(requiredMode = REQUIRED, description = "Whose quota it is.")
            List<EntityPart> entity,

            @Schema(description = "Limits to set, by Kafka's limit name.")
            Map<String, Double> set,

            @Schema(description = "Limits to remove.") List<String> remove) {}

    record AclChangeInput(
            @Schema(requiredMode = REQUIRED, description = CLUSTER)
            UUID clusterId,

            @Schema(description = "ACLs to create. One that exists already stays as it is.")
            List<Acl> add,

            @Schema(description = "ACLs to delete, each named in full. One that does not exist is left out.")
            List<Acl> remove) {}

    private record Published<I extends Record, P extends Record>(
            Class<P> paramsType,
            Class<I> inputType,
            Function<I, UUID> cluster,
            ClusterFeatureGuard guard,
            Optional<String> feature,
            String description,
            Function<I, P> resolver)
            implements PublishedOperation<I, P> {

        @Override
        public boolean reversible() {
            return REVERSIBLE.contains(inputType);
        }

        @Override
        public P resolve(I input) {
            UUID id = cluster.apply(input);
            guard.requireSystem(id, KafkaModule.SYSTEM);
            feature.ifPresent(needed -> guard.require(id, needed));
            return resolver.apply(input);
        }
    }

    @Bean
    PublishedOperation<TopicCreateInput, CreateParams> publishedTopicCreate(
            KafkaTopicLifecycle topics, ClusterFeatureGuard guard) {
        return new Published<>(
                CreateParams.class,
                TopicCreateInput.class,
                TopicCreateInput::clusterId,
                guard,
                Optional.empty(),
                "Creates a Kafka topic.",
                i -> {
                    PreviewView preview = topics.previewCreate(
                            i.clusterId(),
                            new CreateRequest(i.topic(), i.partitions(), i.replicationFactor(), i.settings(), null));
                    return new CreateParams(
                            i.clusterId(),
                            i.topic(),
                            i.partitions(),
                            i.replicationFactor(),
                            i.settings(),
                            preview.etag());
                });
    }

    @Bean
    PublishedOperation<TopicDeleteInput, DeleteParams> publishedTopicDelete(
            KafkaTopicLifecycle topics, ClusterFeatureGuard guard) {
        return new Published<>(
                DeleteParams.class,
                TopicDeleteInput.class,
                TopicDeleteInput::clusterId,
                guard,
                Optional.empty(),
                "Deletes a Kafka topic with every record in it. This cannot be undone.",
                i -> {
                    PreviewView preview = topics.previewDelete(i.clusterId(), i.topic());
                    return new DeleteParams(
                            i.clusterId(),
                            i.topic(),
                            preview.etag(),
                            preview.fingerprint(),
                            Boolean.TRUE.equals(i.override()));
                });
    }

    @Bean
    PublishedOperation<PartitionsInput, PartitionsParams> publishedPartitions(
            KafkaTopicLifecycle topics, ClusterFeatureGuard guard) {
        return new Published<>(
                PartitionsParams.class,
                PartitionsInput.class,
                PartitionsInput::clusterId,
                guard,
                Optional.empty(),
                "Adds partitions to a Kafka topic. Records with the same key may then go to another partition, and the"
                        + " number cannot be lowered again.",
                i -> new PartitionsParams(
                        i.clusterId(),
                        i.topic(),
                        i.partitions(),
                        topics.previewPartitions(i.clusterId(), i.topic(), i.partitions())
                                .etag()));
    }

    @Bean
    PublishedOperation<GroupDeleteInput, GroupDeleteParams> publishedGroupDelete(
            KafkaTopicLifecycle topics, ClusterFeatureGuard guard) {
        return new Published<>(
                GroupDeleteParams.class,
                GroupDeleteInput.class,
                GroupDeleteInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_GROUPS_DELETE),
                "Deletes an empty Kafka consumer group with its committed offsets.",
                i -> new GroupDeleteParams(
                        i.clusterId(),
                        i.group(),
                        topics.previewDeleteGroup(i.clusterId(), i.group()).etag()));
    }

    @Bean
    PublishedOperation<TopicConfigInput, ConfigChangeParams> publishedTopicConfig(
            KafkaTopicConfigs configs, ClusterFeatureGuard guard) {
        return new Published<>(
                ConfigChangeParams.class,
                TopicConfigInput.class,
                TopicConfigInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_CONFIG_MANAGE),
                "Changes or removes the settings a Kafka topic overrides.",
                i -> {
                    var preview = configs.preview(
                            i.clusterId(), i.topic(), new ConfigChangeRequest(i.set(), i.remove(), null));
                    KafkaTopicConfigChanges.refuseIfInvalid(preview);
                    return new ConfigChangeParams(i.clusterId(), i.topic(), i.set(), i.remove(), preview.etag());
                });
    }

    @Bean
    PublishedOperation<OffsetResetInput, OffsetResetParams> publishedOffsetReset(
            KafkaOffsets offsets, ClusterFeatureGuard guard) {
        return new Published<>(
                OffsetResetParams.class,
                OffsetResetInput.class,
                OffsetResetInput::clusterId,
                guard,
                Optional.empty(),
                "Moves the committed offsets of an empty Kafka consumer group, so it reads records again or skips"
                        + " them.",
                i -> {
                    var plan = offsets.plan(
                            i.clusterId(),
                            i.group(),
                            new OffsetRequest(i.topics(), i.to(), i.value(), null, i.offsets()));
                    KafkaOffsetResets.refuseIfBlocked(plan);
                    return new OffsetResetParams(
                            i.clusterId(),
                            i.group(),
                            i.topics(),
                            i.to(),
                            i.value(),
                            plan.view().etag(),
                            i.offsets());
                });
    }

    @Bean
    PublishedOperation<QuotaInput, QuotaChangeParams> publishedQuota(
            KafkaQuotaChanges quotas, ClusterFeatureGuard guard) {
        return new Published<>(
                QuotaChangeParams.class,
                QuotaInput.class,
                QuotaInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_QUOTAS_MANAGE),
                "Sets or removes a Kafka client quota.",
                i -> quotas.resolve(i.clusterId(), new QuotaChangeRequest(i.entity(), i.set(), i.remove(), null)));
    }

    @Bean
    PublishedOperation<AclChangeInput, AclChangeParams> publishedAclChange(
            KafkaAclChanges acls, ClusterFeatureGuard guard) {
        return new Published<>(
                AclChangeParams.class,
                AclChangeInput.class,
                AclChangeInput::clusterId,
                guard,
                Optional.of(ClusterFeatureIds.KAFKA_ACLS),
                "Creates and deletes Kafka ACLs, the rules for who may do what. Clients can lose access at once.",
                i -> acls.resolve(i.clusterId(), new AclChangeRequest(i.add(), i.remove(), null)));
    }
}
