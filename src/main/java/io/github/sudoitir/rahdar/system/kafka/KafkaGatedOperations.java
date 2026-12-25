package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.system.kafka.KafkaAclChanges.AclChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaBrokerConfigChanges.BrokerConfigParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorControlParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaHangingAborts.HangingAbortParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaOffsetResets.OffsetResetParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaChanges.QuotaChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicConfigChanges.ConfigChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.CreateParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.DeleteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.GroupDeleteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.PartitionsParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTransactionAborts.AbortParams;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated Kafka operations (ADR-0179, ADR-0216): {@code subscription.seek}, {@code access-rule.change} and
 * {@code transaction.abort}. Each is destructive, runs as the requester once approved, and pins the state the operator
 * previewed, so one approved after the cluster changed is refused as stale.
 */
@Configuration(proxyBeanMethods = false)
class KafkaGatedOperations {

    private static final String CLUSTER = "Cluster";

    private static final String TOPIC = "Topic";

    @Bean
    GatedOperation<OffsetResetParams> offsetReset(KafkaOffsetResets resets, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "subscription.seek",
                OffsetResetParams.class,
                OffsetResetParams::clusterId,
                p -> "Reset offsets of group " + p.group() + " to " + target(p) + " on "
                        + clusters.labelOf(p.clusterId()),
                p -> resetRows(p, clusters),
                resets::estimate,
                resets::replay,
                clusters,
                Set.of());
    }

    /** Up to this many partitions are listed with the offset each moves to; above it, only counted. */
    private static final int LISTED_PARTITIONS = 24;

    private static String target(OffsetResetParams p) {
        return p.offsets() == null ? p.to() : "given offsets";
    }

    private static List<DisplayRow> resetRows(OffsetResetParams p, ClusterEnvironmentIndex clusters) {
        List<DisplayRow> rows = new ArrayList<>(List.of(
                DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())),
                DisplayRow.of("Group", p.group()),
                DisplayRow.of("Topics", topicsOf(p))));
        if (p.offsets() == null) {
            rows.add(DisplayRow.of("Reset to", p.value() == null ? p.to() : p.to() + " " + p.value()));
            return rows;
        }
        int partitions = p.offsets().values().stream().mapToInt(Map::size).sum();
        if (partitions > LISTED_PARTITIONS) {
            rows.add(DisplayRow.of("Reset to", "an offset of its own for each of " + partitions + " partitions"));
            return rows;
        }
        p.offsets()
                .forEach((topic, offsets) -> offsets.forEach((partition, offset) ->
                        rows.add(DisplayRow.of(topic + ", partition " + partition, "offset " + offset))));
        return rows;
    }

    private static String topicsOf(OffsetResetParams p) {
        if (p.offsets() != null) {
            return String.join(", ", p.offsets().keySet());
        }
        return p.topics() == null || p.topics().isEmpty() ? "all" : String.join(", ", p.topics());
    }

    @Bean
    GatedOperation<ConfigChangeParams> topicConfigChange(
            KafkaTopicConfigChanges changes, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "destination.update-config",
                ConfigChangeParams.class,
                ConfigChangeParams::clusterId,
                p -> "Change settings of topic " + p.topic() + " on " + clusters.labelOf(p.clusterId()),
                p -> settingRows(clusters.labelOf(p.clusterId()), DisplayRow.of(TOPIC, p.topic()), changes.rows(p)),
                changes::estimate,
                changes::replay,
                clusters,
                Set.of("/set"));
    }

    @Bean
    GatedOperation<BrokerConfigParams> brokerConfigChange(
            KafkaBrokerConfigChanges changes, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "broker.update-config",
                BrokerConfigParams.class,
                BrokerConfigParams::clusterId,
                p -> "Change settings of " + broker(p) + " on " + clusters.labelOf(p.clusterId()),
                p -> settingRows(clusters.labelOf(p.clusterId()), DisplayRow.of("Broker", broker(p)), changes.rows(p)),
                changes::estimate,
                changes::replay,
                clusters,
                Set.of("/set"),
                _ -> Set.of(Trait.DESTRUCTIVE, Trait.SETTINGS));
    }

    private static List<DisplayRow> settingRows(String cluster, DisplayRow target, List<DisplayRow> settings) {
        List<DisplayRow> rows = new ArrayList<>(List.of(DisplayRow.of(CLUSTER, cluster), target));
        rows.addAll(settings);
        return rows;
    }

    private static String broker(BrokerConfigParams p) {
        return KafkaBrokerConfigs.DEFAULT.equals(p.broker()) ? "the cluster default" : "broker " + p.broker();
    }

    @Bean
    GatedOperation<QuotaChangeParams> quotaChange(KafkaQuotaChanges changes, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "kafka.client-quota.change",
                QuotaChangeParams.class,
                QuotaChangeParams::clusterId,
                p -> "Change client quota of " + KafkaQuotas.entity(p.entity()).label() + " on "
                        + clusters.labelOf(p.clusterId()),
                p -> quotaRows(p, clusters),
                changes::estimate,
                changes::replay,
                clusters,
                Set.of(),
                p -> p.destructive() ? Set.of(Trait.DESTRUCTIVE) : Set.of());
    }

    private static List<DisplayRow> quotaRows(QuotaChangeParams p, ClusterEnvironmentIndex clusters) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())));
        rows.add(DisplayRow.of("Entity", KafkaQuotas.entity(p.entity()).label()));
        // By the number and not by its words, which round it.
        p.set()
                .forEach((key, value) -> ChangedRows.add(
                        rows,
                        KafkaQuotaWords.name(key),
                        p.before().get(key),
                        value,
                        limit -> KafkaQuotaWords.value(key, limit)));
        p.remove()
                .forEach(key -> rows.add(new DisplayRow(
                        KafkaQuotaWords.name(key),
                        p.before().containsKey(key)
                                ? KafkaQuotaWords.value(key, p.before().get(key))
                                : null,
                        null)));
        return rows;
    }

    @Bean
    GatedOperation<ConnectorChangeParams> connectorChange(
            KafkaConnectorChanges changes, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "kafka.connector.change",
                ConnectorChangeParams.class,
                ConnectorChangeParams::clusterId,
                p -> capitalised(p.action()) + " connector " + p.name() + " on " + clusters.labelOf(p.clusterId()),
                p -> connectorRows(p, clusters),
                changes::estimate,
                changes::replay,
                clusters,
                Set.of("/set", "/secretSet", "/before", "/etag"),
                p -> KafkaConnectorChanges.CREATE.equals(p.action()) ? Set.of() : Set.of(Trait.DESTRUCTIVE));
    }

    /**
     * What an approver reads: every setting that is not a secret, and which secrets change, never their values. A
     * connector declares only some of its secrets as such, so an account or a password in any other setting is masked.
     */
    private static List<DisplayRow> connectorRows(ConnectorChangeParams p, ClusterEnvironmentIndex clusters) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())));
        rows.add(DisplayRow.of("Connector", p.name()));
        rows.add(DisplayRow.of("Action", p.action()));
        p.set().forEach((key, value) -> {
            // One with a hidden part gets its row whatever is stored, or a missing row would say that a guess is right.
            if (!Objects.equals(value, p.before().get(key))
                    || !value.equals(KafkaConnectorChanges.settingText(key, value))) {
                rows.add(ChangedRows.sent(
                        new DisplayRow(key, p.before().get(key), value),
                        text -> KafkaConnectorChanges.settingText(key, text)));
            }
        });
        p.secretSet()
                .keySet()
                .forEach(key -> rows.add(ChangedRows.differing(key, p.before().get(key), ChangedRows.SECRET)));
        p.remove()
                .forEach(key ->
                        rows.add(new DisplayRow(key, removed(key, p.before().get(key)), null)));
        return rows;
    }

    private static String removed(String key, String before) {
        return ChangedRows.SECRET.equals(before) ? before : KafkaConnectorChanges.settingText(key, before);
    }

    @Bean
    GatedOperation<ConnectorControlParams> connectorControl(
            KafkaConnectorChanges changes, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "kafka.connector.control",
                ConnectorControlParams.class,
                ConnectorControlParams::clusterId,
                p -> capitalised(p.action()) + " connector " + p.name() + " on " + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Connector", p.name()),
                        DisplayRow.of("Action", p.action()),
                        DisplayRow.of("Tasks", p.includeTasks() ? (p.onlyFailed() ? "failed only" : "all") : "none")),
                changes::estimate,
                changes::replay,
                clusters,
                // The etag is taken of the settings as well, the passwords in them included.
                Set.of("/etag"),
                p -> KafkaConnectorChanges.RESTART.equals(p.action()) ? Set.of(Trait.DESTRUCTIVE) : Set.of());
    }

    private static String capitalised(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    @Bean
    GatedOperation<AclChangeParams> aclChange(KafkaAclChanges changes, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "access-rule.change",
                AclChangeParams.class,
                AclChangeParams::clusterId,
                p -> "Add " + p.add().size() + " and remove " + p.remove().size() + " ACLs on "
                        + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of(
                                "Add",
                                p.add().isEmpty()
                                        ? "none"
                                        : p.add().stream()
                                                .map(KafkaGatedOperations::text)
                                                .toList()
                                                .toString()),
                        DisplayRow.of(
                                "Remove",
                                p.remove().isEmpty()
                                        ? "none"
                                        : p.remove().stream()
                                                .map(KafkaGatedOperations::text)
                                                .toList()
                                                .toString())),
                changes::estimate,
                changes::replay,
                clusters,
                Set.of(),
                _ -> Set.of(Trait.DESTRUCTIVE, Trait.ACCESS_CONTROL));
    }

    @Bean
    GatedOperation<AbortParams> transactionAbort(KafkaTransactionAborts aborts, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "transaction.abort",
                AbortParams.class,
                AbortParams::clusterId,
                p -> "Abort transaction " + p.transactionalId() + " on " + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Transactional id", p.transactionalId())),
                aborts::estimate,
                aborts::replay,
                clusters,
                Set.of());
    }

    @Bean
    GatedOperation<HangingAbortParams> hangingTransactionAbort(
            KafkaHangingAborts aborts, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "transaction.abort-hanging",
                HangingAbortParams.class,
                HangingAbortParams::clusterId,
                p -> "Abort the hanging transaction of producer " + p.producerId() + " on " + p.topic() + "-"
                        + p.partition() + " on " + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Partition", p.topic() + "-" + p.partition()),
                        DisplayRow.of("Producer id", String.valueOf(p.producerId()))),
                aborts::estimate,
                aborts::replay,
                clusters,
                Set.of());
    }

    @Bean
    GatedOperation<CreateParams> topicCreate(KafkaTopicLifecycle lifecycle, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "destination.create",
                CreateParams.class,
                CreateParams::clusterId,
                p -> "Create topic " + p.name() + " on " + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of(TOPIC, p.name()),
                        DisplayRow.of("Partitions", String.valueOf(p.partitions())),
                        DisplayRow.of("Replication factor", String.valueOf(p.replicationFactor()))),
                lifecycle::estimateCreate,
                lifecycle::replayCreate,
                clusters,
                Set.of());
    }

    @Bean
    GatedOperation<DeleteParams> topicDelete(KafkaTopicLifecycle lifecycle, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "kafka.topic.delete",
                DeleteParams.class,
                DeleteParams::clusterId,
                p -> "Delete topic " + p.topic() + " on " + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of(TOPIC, p.topic()),
                        DisplayRow.of("Override the safety cap", p.override() ? "yes" : "no")),
                lifecycle::estimateDelete,
                lifecycle::replayDelete,
                clusters,
                Set.of());
    }

    @Bean
    GatedOperation<PartitionsParams> increasePartitions(
            KafkaTopicLifecycle lifecycle, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "destination.increase-partitions",
                PartitionsParams.class,
                PartitionsParams::clusterId,
                p -> "Raise partitions of " + p.topic() + " to " + p.partitions() + " on "
                        + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of(TOPIC, p.topic()),
                        DisplayRow.of("Partitions", String.valueOf(p.partitions()))),
                lifecycle::estimatePartitions,
                lifecycle::replayPartitions,
                clusters,
                Set.of());
    }

    @Bean
    GatedOperation<GroupDeleteParams> deleteGroup(KafkaTopicLifecycle lifecycle, ClusterEnvironmentIndex clusters) {
        return new KafkaGatedOperation<>(
                "kafka.group.delete",
                GroupDeleteParams.class,
                GroupDeleteParams::clusterId,
                p -> "Delete group " + p.group() + " on " + clusters.labelOf(p.clusterId()),
                p -> List.of(
                        DisplayRow.of(CLUSTER, clusters.labelOf(p.clusterId())), DisplayRow.of("Group", p.group())),
                lifecycle::estimateGroup,
                lifecycle::replayGroup,
                clusters,
                Set.of());
    }

    private static String text(Acl a) {
        return a.permission() + " " + a.principal() + " " + a.operation() + " on " + a.resourceType() + " "
                + ("prefixed".equals(a.pattern()) ? "names starting with " : "") + a.name()
                + ("*".equals(a.host()) ? "" : " from host " + a.host());
    }
}
