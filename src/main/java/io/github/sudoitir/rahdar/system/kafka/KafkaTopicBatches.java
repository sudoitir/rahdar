package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.system.kafka.KafkaAdminReads.Setting;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterClientQuotasOptions;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.AlterConfigsOptions;
import org.apache.kafka.clients.admin.CreatePartitionsOptions;
import org.apache.kafka.clients.admin.CreateTopicsOptions;
import org.apache.kafka.clients.admin.DescribeConfigsOptions;
import org.apache.kafka.clients.admin.NewPartitions;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.quota.ClientQuotaAlteration;
import org.apache.kafka.common.quota.ClientQuotaEntity;
import org.springframework.stereotype.Component;

/**
 * Asks a cluster about many topics at once, and whether it would accept many changes, without making them. The cost
 * follows the names asked about, not the size of the cluster: one request for each {@link #AT_ONCE} names.
 */
@Component
@RequiredArgsConstructor
class KafkaTopicBatches {

    static final int AT_ONCE = 500;

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static final String REFUSED = "The cluster's account may not do this. Grant it the right on the cluster.";

    /** A topic as the cluster describes it. */
    record Topic(int partitions, int replicationFactor, boolean internal) {}

    /**
     * What is known of the names asked about; one that is in neither does not exist.
     *
     * @param hidden those the cluster's account may not describe, so nobody can tell whether they exist
     */
    record Answer<T>(Map<String, T> found, Set<String> hidden) {}

    private final KafkaAdminReads reads;

    Answer<Topic> describe(UUID clusterId, Collection<String> names) {
        Admin admin = reads.admin(clusterId);
        Answer<Topic> answer = new Answer<>(new HashMap<>(), new HashSet<>());
        for (List<String> some : chunks(names)) {
            collect(admin.describeTopics(some).topicNameValues(), answer, KafkaTopicBatches::topic);
        }
        return answer;
    }

    private static Topic topic(TopicDescription description) {
        int replicas = description.partitions().isEmpty()
                ? 0
                : description.partitions().getFirst().replicas().size();
        return new Topic(description.partitions().size(), replicas, description.isInternal());
    }

    /** The settings of each topic by name, each with where its value comes from. */
    Answer<Map<String, Setting>> settings(UUID clusterId, Collection<String> topics) {
        Admin admin = reads.admin(clusterId);
        Answer<Map<String, Setting>> answer = new Answer<>(new HashMap<>(), new HashSet<>());
        for (List<String> some : chunks(topics)) {
            collect(
                    byName(admin.describeConfigs(
                                    some.stream()
                                            .map(KafkaTopicBatches::resource)
                                            .toList(),
                                    new DescribeConfigsOptions().includeSynonyms(true))
                            .values()),
                    answer,
                    config -> {
                        Map<String, Setting> settings = new HashMap<>();
                        config.entries().forEach(entry -> settings.put(entry.name(), KafkaAdminReads.setting(entry)));
                        return settings;
                    });
        }
        return answer;
    }

    /** What the cluster has against creating each topic; one it would create is not in it. */
    Map<String, String> refusedCreations(UUID clusterId, Collection<NewTopic> topics) {
        Map<String, String> refused = new HashMap<>();
        for (List<NewTopic> some : chunks(topics)) {
            refusals(
                    reads.admin(clusterId)
                            .createTopics(some, new CreateTopicsOptions().validateOnly(true))
                            .values(),
                    refused::put);
        }
        return refused;
    }

    /** What the cluster has against giving each topic so many partitions. */
    Map<String, String> refusedPartitions(UUID clusterId, Map<String, Integer> partitions) {
        Map<String, String> refused = new HashMap<>();
        for (List<String> some : chunks(partitions.keySet())) {
            Map<String, NewPartitions> asked = new HashMap<>();
            some.forEach(topic -> asked.put(topic, NewPartitions.increaseTo(partitions.get(topic))));
            refusals(
                    reads.admin(clusterId)
                            .createPartitions(asked, new CreatePartitionsOptions().validateOnly(true))
                            .values(),
                    refused::put);
        }
        return refused;
    }

    /** What the cluster has against changing the settings of each topic. */
    Map<String, String> refusedSettings(UUID clusterId, Map<String, Collection<AlterConfigOp>> changes) {
        Map<String, String> refused = new HashMap<>();
        for (List<String> some : chunks(changes.keySet())) {
            Map<ConfigResource, Collection<AlterConfigOp>> asked = new HashMap<>();
            some.forEach(topic -> asked.put(resource(topic), changes.get(topic)));
            refusals(
                    byName(reads.admin(clusterId)
                            .incrementalAlterConfigs(asked, new AlterConfigsOptions().validateOnly(true))
                            .values()),
                    refused::put);
        }
        return refused;
    }

    /** What the cluster has against each quota change. */
    Map<ClientQuotaEntity, String> refusedQuotas(UUID clusterId, Collection<ClientQuotaAlteration> changes) {
        Map<ClientQuotaEntity, String> refused = new HashMap<>();
        for (List<ClientQuotaAlteration> some : chunks(changes)) {
            refusals(
                    reads.admin(clusterId)
                            .alterClientQuotas(some, new AlterClientQuotasOptions().validateOnly(true))
                            .values(),
                    refused::put);
        }
        return refused;
    }

    private static ConfigResource resource(String topic) {
        return new ConfigResource(ConfigResource.Type.TOPIC, topic);
    }

    private static <T> Map<String, KafkaFuture<T>> byName(Map<ConfigResource, KafkaFuture<T>> answers) {
        Map<String, KafkaFuture<T>> named = new HashMap<>();
        answers.forEach((resource, answer) -> named.put(resource.name(), answer));
        return named;
    }

    private static <T> List<List<T>> chunks(Collection<T> all) {
        List<T> list = List.copyOf(all);
        List<List<T>> chunks = new ArrayList<>();
        for (int from = 0; from < list.size(); from += AT_ONCE) {
            chunks.add(list.subList(from, Math.min(list.size(), from + AT_ONCE)));
        }
        return chunks;
    }

    private static <T, R> void collect(Map<String, KafkaFuture<T>> futures, Answer<R> answer, Function<T, R> read) {
        futures.forEach((name, future) -> {
            try {
                answer.found().put(name, read.apply(ask(future)));
            } catch (ExecutionException e) {
                switch (e.getCause()) {
                    case AuthorizationException _ -> answer.hidden().add(name);
                    case UnknownTopicOrPartitionException _, InvalidTopicException _ -> {
                        // It does not exist.
                    }
                    case Throwable other -> throw KafkaAdminReads.translated(other);
                }
            }
        });
    }

    private static <K> void refusals(Map<K, KafkaFuture<Void>> futures, BiConsumer<K, String> refused) {
        futures.forEach((key, future) -> {
            try {
                ask(future);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof AuthorizationException) {
                    refused.accept(key, REFUSED);
                    return;
                }
                RuntimeException failure = KafkaAdminReads.translated(e.getCause());
                if (failure instanceof BrokerConnectionException) {
                    throw failure;
                }
                refused.accept(key, "The cluster refuses it: " + SecretRedactor.redact(failure.getMessage()));
            }
        });
    }

    private static <T> T ask(KafkaFuture<T> future) throws ExecutionException {
        try {
            return future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the cluster.", e);
        } catch (TimeoutException e) {
            throw new BrokerConnectionException(
                    BrokerConnectionException.Kind.UNREACHABLE, "The cluster did not answer in time.", e);
        }
    }
}
