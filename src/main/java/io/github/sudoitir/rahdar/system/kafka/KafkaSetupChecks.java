package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.system.kafka.KafkaSetupRules.Partition;
import io.github.sudoitir.rahdar.system.kafka.KafkaSetupRules.Read;
import io.github.sudoitir.rahdar.system.kafka.KafkaSetupRules.Topic;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Kafka: the brokers' settings in one request, and the topics with their settings and the partitions' replicas a page at
 * a time, judged by {@link KafkaSetupRules}. The parts fail on their own, so an account that may not read the brokers'
 * settings still gets the review of its topics.
 */
@Component
@RequiredArgsConstructor
class KafkaSetupChecks implements SetupChecks {

    private static final int PAGE = 1000;
    private static final String CLUSTER_DEFAULT = "*";
    private static final String CLUSTER_MODE = "kafka.cluster_mode";
    private static final Set<String> MODES = Set.of("kraft", "zookeeper");

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    @Override
    public List<String> codes() {
        return KafkaSetupRules.CODES;
    }

    @Override
    public Reviewed review(UUID clusterId, List<ClusterNode> nodes) {
        Map<String, String> unread = new HashMap<>();
        Map<String, Map<String, String>> byBroker = part(Read.SETTINGS, unread, () -> brokerSettings(clusterId));
        List<Topic> topics = part(Read.TOPICS, unread, () -> topics(clusterId));
        List<Partition> partitions = part(Read.PARTITIONS, unread, () -> partitions(clusterId));
        Boolean kraft = part(Read.MODE, unread, () -> kraft(clusterId));

        List<Node> reviewed = new ArrayList<>();
        Map<String, Map<String, String>> byName = byBroker == null ? null : new TreeMap<>();
        for (ClusterNode node : nodes) {
            Map<String, String> settings = byBroker == null ? null : byBroker.get(node.getNativeNodeId());
            if (settings != null) {
                byName.put(node.getName(), settings);
            }
            reviewed.add(new Node(
                    node.getId(),
                    node.getName(),
                    Boolean.TRUE.equals(node.getActive()),
                    settings != null
                            ? null
                            : unread.getOrDefault(Read.SETTINGS, "The cluster does not list it as a running broker.")));
        }
        Set<Integer> known = known(byBroker, partitions);
        int brokers = known.isEmpty() ? nodes.size() : known.size();
        KafkaSetupRules.Result result =
                KafkaSetupRules.evaluate(new Read(brokers, kraft, topics, partitions, byName, unread));
        return new Reviewed(
                reviewed,
                result.findings(),
                result.notAssessed(),
                unread.isEmpty(),
                Set.of(CLUSTER),
                result.skipped(),
                unreadNames(reviewed, topics, partitions));
    }

    /**
     * The brokers of the cluster, by number: the running ones and those that hold a replica. One that is down does not make
     * the cluster smaller.
     */
    private static Set<Integer> known(
            @Nullable Map<String, Map<String, String>> running, @Nullable List<Partition> partitions) {
        Set<Integer> known = new HashSet<>();
        if (running != null) {
            running.keySet().forEach(id -> known.add(Integer.valueOf(id)));
        }
        if (partitions != null) {
            partitions.forEach(p -> known.addAll(p.brokers()));
        }
        return known;
    }

    /** The brokers and topics that this review says nothing about, or not everything. */
    private static Set<String> unreadNames(
            List<Node> nodes, @Nullable List<Topic> topics, @Nullable List<Partition> partitions) {
        Set<String> names = new HashSet<>();
        nodes.stream().filter(node -> !node.reviewed()).map(Node::name).forEach(names::add);
        if (topics != null && partitions != null) {
            Set<String> listed = partitions.stream().map(Partition::topic).collect(Collectors.toSet());
            topics.stream()
                    .filter(t -> t.settings() == null || !listed.contains(t.name()))
                    .map(Topic::name)
                    .forEach(names::add);
        }
        return names;
    }

    /** One part of the read, or null with the reason kept. */
    private static <T> @Nullable T part(String name, Map<String, String> unread, Supplier<T> read) {
        try {
            return read.get();
        } catch (BrokerException e) {
            unread.put(name, e.getMessage() == null ? e.status().name() : e.getMessage());
            return null;
        }
    }

    /** Null when it is not known how the cluster keeps its metadata, such as while its controllers do not answer. */
    private @Nullable Boolean kraft(UUID clusterId) {
        return gateway.cluster(clusterId).nodes().describe(Scope.whole()).value().stream()
                .flatMap(node -> node.attributes().raw(CLUSTER_MODE).stream())
                .map(mode -> String.valueOf(mode).toLowerCase(Locale.ROOT))
                .filter(MODES::contains)
                .map("kraft"::equals)
                .findFirst()
                .orElse(null);
    }

    private Map<String, Map<String, String>> brokerSettings(UUID clusterId) {
        Map<String, Map<String, String>> settings = new HashMap<>();
        for (Resource broker : all(clusterId, ResourceQuery.of(KafkaKinds.BROKER_CONFIG))) {
            if (!broker.id().name().equals(CLUSTER_DEFAULT)) {
                settings.put(broker.id().name(), settings(broker));
            }
        }
        return settings;
    }

    private List<Topic> topics(UUID clusterId) {
        Set<String> wanted = Set.of(
                KafkaKinds.REPLICATION_FACTOR,
                KafkaKinds.INTERNAL,
                KafkaKinds.CONFIGS_UNAVAILABLE,
                KafkaKinds.CONFIG_PREFIX + KafkaSetupRules.MIN_ISR,
                KafkaKinds.CONFIG_PREFIX + KafkaSetupRules.UNCLEAN);
        return all(clusterId, ResourceQuery.of(KafkaKinds.TOPIC).project(wanted)).stream()
                .map(topic -> new Topic(
                        topic.id().name(),
                        topic.attributes()
                                .raw(KafkaKinds.REPLICATION_FACTOR)
                                .map(n -> ((Number) n).longValue())
                                .orElse(0L),
                        topic.attributes()
                                .raw(KafkaKinds.INTERNAL)
                                .map(Boolean.TRUE::equals)
                                .orElse(false),
                        topic.attributes().raw(KafkaKinds.CONFIGS_UNAVAILABLE).isPresent() ? null : settings(topic)))
                .toList();
    }

    private List<Partition> partitions(UUID clusterId) {
        return all(
                        clusterId,
                        ResourceQuery.of(KafkaKinds.PARTITION)
                                .project(Set.of(KafkaKinds.REPLICAS, KafkaKinds.IN_SYNC_REPLICAS)))
                .stream()
                .map(partition -> {
                    List<String> path = partition.id().path().segments();
                    return new Partition(
                            path.getFirst(),
                            path.getFirst() + "/" + path.getLast(),
                            Set.copyOf(ids(partition, KafkaKinds.REPLICAS)),
                            ids(partition, KafkaKinds.IN_SYNC_REPLICAS).size());
                })
                .toList();
    }

    private List<Resource> all(UUID clusterId, ResourceQuery asked) {
        ResourceQuery query = asked.limit(PAGE);
        List<Resource> out = new ArrayList<>();
        Optional<String> next = Optional.empty();
        do {
            ResourcePage page = gateway.cluster(clusterId)
                    .resources()
                    .read(next.map(query::continueFrom).orElse(query))
                    .orThrow();
            out.addAll(page.items());
            next = page.continueToken();
        } while (next.isPresent());
        return out;
    }

    private static Map<String, String> settings(Resource resource) {
        Map<String, String> settings = new HashMap<>();
        resource.attributes().asMap().forEach((key, value) -> {
            if (key.startsWith(KafkaKinds.CONFIG_PREFIX) && value != null) {
                settings.put(key.substring(KafkaKinds.CONFIG_PREFIX.length()), String.valueOf(value));
            }
        });
        return settings;
    }

    private static List<Integer> ids(Resource resource, String key) {
        return resource.attributes().raw(key).stream()
                .flatMap(ids -> ((Collection<?>) ids).stream())
                .map(id -> ((Number) id).intValue())
                .toList();
    }
}
