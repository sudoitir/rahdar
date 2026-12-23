package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.model.ConditionStatus;
import io.github.sudoitir.openbroker.model.ConditionTypes;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourcePage;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.openbroker.rabbitmq.admin.RabbitMqKinds;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupNotAssessed;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqSetupRules.Feature;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqSetupRules.Queue;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqSetupRules.Read;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqSetupRules.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * RabbitMQ: its nodes, queues, users, feature flags and deprecated features, judged by {@link RabbitMqSetupRules}. The
 * queues are read a page at a time and without their statistics. The parts fail on their own, so an account that may not
 * see the users still gets the review of its queues.
 */
@Component
@RequiredArgsConstructor
class RabbitMqSetupChecks implements SetupChecks {

    private static final int PAGE = 500;

    private static final Set<String> QUEUE_FACTS =
            Set.of(StandardAttributes.DURABLE.name(), StandardAttributes.TEMPORARY.name());

    /** How many virtual hosts without a queue are asked whether the account may enter them. */
    private static final int ASKED = 100;

    /** What the account sees of the queues, and the virtual hosts it may not enter: their queues are left out unsaid. */
    private record Seen(List<Queue> queues, Set<String> closed) {}

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return RabbitMqModule.SYSTEM;
    }

    @Override
    public List<String> codes() {
        return RabbitMqSetupRules.CODES;
    }

    @Override
    public Reviewed review(UUID clusterId, List<ClusterNode> nodes) {
        Map<String, String> unread = new HashMap<>();
        List<NodeDescription> described = part(
                Read.NODES,
                unread,
                () -> gateway.cluster(clusterId).nodes().describe(Scope.whole()).value());
        Map<String, String> versions = running(described == null ? List.of() : described);
        Set<String> administrators = part(Read.USERS, unread, () -> administrators(clusterId));
        List<String> flags = part(Read.FLAGS, unread, () -> flagsOff(clusterId));
        List<Feature> features = part(Read.FEATURES, unread, () -> inUse(clusterId));
        Seen seen = part(Read.QUEUES, unread, () -> queues(clusterId));

        List<Node> reviewed = nodes.stream()
                .map(node -> new Node(
                        node.getId(),
                        node.getName(),
                        Boolean.TRUE.equals(node.getActive()),
                        versions.containsKey(node.getNativeNodeId())
                                ? null
                                : unread.getOrDefault(
                                        Read.NODES, "The node is not running, or does not say its release.")))
                .toList();
        RabbitMqSetupRules.Result result = RabbitMqSetupRules.evaluate(new Read(
                described == null ? 0 : described.size(),
                versions,
                seen == null ? null : seen.queues(),
                administrators,
                flags,
                features,
                unread));
        List<SetupNotAssessed> notAssessed = new ArrayList<>(result.notAssessed());
        Set<String> closed = seen == null ? Set.of() : seen.closed();
        if (!closed.isEmpty()) {
            notAssessed.add(new SetupNotAssessed(
                    RabbitMqSetupRules.ONE_COPY,
                    CLUSTER,
                    "The account may not enter these virtual hosts: "
                            + closed.stream().sorted().limit(10).collect(Collectors.joining(", ")) + "."));
        }
        return new Reviewed(
                reviewed, result.findings(), notAssessed, unread.isEmpty(), Set.of(CLUSTER), result.skipped(), closed);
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

    /** The release of each node that runs and says it; one whose statistics are not there yet does not. */
    private static Map<String, String> running(List<NodeDescription> nodes) {
        return nodes.stream()
                .filter(node -> node.conditions().stream()
                        .anyMatch(c -> c.type().equals(ConditionTypes.SERVING) && c.status() == ConditionStatus.TRUE))
                .filter(node -> node.version().filter(v -> !v.isBlank()).isPresent())
                .collect(Collectors.toMap(
                        NodeDescription::nativeId, node -> node.version().orElseThrow(), (a, b) -> a));
    }

    /** Classic and quorum queues, in one pass over the listing and without any statistics, which cost a call to each. */
    private Seen queues(UUID clusterId) {
        List<Queue> out = new ArrayList<>();
        Set<String> empty = all(clusterId, ResourceQuery.of(RabbitMqKinds.VHOST)).stream()
                .map(vhost -> vhost.id().name())
                .collect(Collectors.toCollection(TreeSet::new));
        for (Resource queue :
                all(clusterId, ResourceQuery.of(ResourceClass.SUBSCRIPTION).project(QUEUE_FACTS))) {
            empty.remove(queue.id().path().segments().getFirst());
            if (RabbitMqKinds.CLASSIC_QUEUE.equals(queue.id().kind())) {
                out.add(queue(queue, Type.CLASSIC));
            } else if (RabbitMqKinds.QUORUM_QUEUE.equals(queue.id().kind())) {
                out.add(queue(queue, Type.QUORUM));
            }
        }
        Set<String> closed = new HashSet<>();
        int asked = 0;
        for (String vhost : empty) {
            if (++asked > ASKED || !mayEnter(clusterId, vhost)) {
                closed.add(vhost);
            }
        }
        return new Seen(out, closed);
    }

    /** RabbitMQ leaves the queues of a closed virtual host out of the whole list, and refuses the list of that host. */
    private boolean mayEnter(UUID clusterId, String vhost) {
        try {
            gateway.cluster(clusterId)
                    .resources()
                    .read(ResourceQuery.of(RabbitMqKinds.CLASSIC_QUEUE)
                            .where(Map.of("vhost", vhost))
                            .project(QUEUE_FACTS)
                            .limit(1))
                    .orThrow();
            return true;
        } catch (BrokerException _) {
            return false;
        }
    }

    private static Queue queue(Resource queue, Type type) {
        return new Queue(
                String.join("/", queue.id().path().segments()),
                type,
                queue.attributes().get(StandardAttributes.DURABLE).orElse(true),
                queue.attributes().get(StandardAttributes.TEMPORARY).orElse(false),
                queue.placements().size());
    }

    private Set<String> administrators(UUID clusterId) {
        return all(clusterId, ResourceQuery.of(RabbitMqKinds.USER)).stream()
                .filter(user -> Arrays.asList(
                                RabbitMqReads.text(user, RabbitMqKinds.TAGS).split(","))
                        .contains("administrator"))
                .map(user -> user.id().name())
                .collect(Collectors.toSet());
    }

    private List<String> flagsOff(UUID clusterId) {
        return all(clusterId, ResourceQuery.of(RabbitMqKinds.FEATURE_FLAG)).stream()
                .filter(flag -> "stable".equals(RabbitMqReads.text(flag, RabbitMqKinds.STABILITY))
                        && "disabled".equals(RabbitMqReads.text(flag, RabbitMqKinds.FLAG_STATE)))
                .map(flag -> flag.id().name())
                .toList();
    }

    private List<Feature> inUse(UUID clusterId) {
        return all(clusterId, ResourceQuery.of(RabbitMqKinds.DEPRECATED_FEATURE)).stream()
                .filter(feature -> RabbitMqReads.flag(feature, RabbitMqKinds.IN_USE))
                .map(feature -> new Feature(feature.id().name(), RabbitMqReads.text(feature, RabbitMqKinds.PHASE)))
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
}
