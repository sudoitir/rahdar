package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.RouteEndpoint;
import io.github.sudoitir.openbroker.model.StandardAttributes;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqRouter.Bound;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqRouter.Exchange;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RouteStep;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutedQueue;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingPreview;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Tells which queues a message would reach, without sending one. */
@Service
@RequiredArgsConstructor
public class RabbitMqRouting {

    /** The name the driver gives the exchange that has none. */
    private static final String DEFAULT_EXCHANGE = "amq.default";

    private final BrokerGateway gateway;
    private final ClusterAccessGuard access;

    public RoutingPreview preview(UUID clusterId, RoutingRequest request) {
        if (request.vhost() == null || request.vhost().isBlank()) {
            throw new IllegalArgumentException("Name the virtual host of the exchange.");
        }
        access.requireCluster(clusterId, Permissions.DESTINATION_READ);
        ClusterConnection connection = gateway.cluster(clusterId);
        Map<String, String> vhost = Map.of(RabbitMqIds.VHOST_SELECTOR, request.vhost());
        String key = request.routingKey() == null ? "" : request.routingKey();
        String start =
                request.exchange() == null || request.exchange().isBlank() ? DEFAULT_EXCHANGE : request.exchange();
        if (DEFAULT_EXCHANGE.equals(start)) {
            return byName(connection, vhost, key);
        }

        RabbitMqReads.Found exchanges = read(connection, RabbitMqIds.EXCHANGE, vhost);
        List<Exchange> known =
                exchanges.items().stream().map(RabbitMqRouting::exchange).toList();
        if (known.stream().noneMatch(e -> e.name().equals(start))) {
            throw new NotFoundException("exchange", start);
        }
        RabbitMqReads.Found toQueues = read(connection, RabbitMqIds.BINDING, vhost);
        RabbitMqReads.Found toExchanges = read(connection, RabbitMqIds.EXCHANGE_BINDING, vhost);
        List<Bound> bindings = Stream.concat(toQueues.items().stream(), toExchanges.items().stream())
                .map(RabbitMqRouting::bound)
                .toList();

        List<String> unknown = new ArrayList<>();
        if (exchanges.truncated() || toQueues.truncated() || toExchanges.truncated()) {
            unknown.add("Only the first %,d exchanges and bindings were read, so more queues may get it."
                    .formatted(RabbitMqReads.CAP));
        }
        RabbitMqRouter router =
                new RabbitMqRouter(known, bindings, name -> policyAlternate(connection, vhost, name, unknown));
        RoutingPreview routed = router.route(start, key, request.headers() == null ? Map.of() : request.headers());
        unknown.addAll(routed.unknown());
        return new RoutingPreview(routed.queues(), unknown);
    }

    /** The default exchange sends a message to the queue its key names. */
    private static RoutingPreview byName(ClusterConnection connection, Map<String, String> vhost, String key) {
        RabbitMqReads.Found queues = RabbitMqReads.all(
                connection,
                ResourceQuery.of(ResourceClass.SUBSCRIPTION).where(vhost).project(Set.of(RabbitMqIds.DURABLE)));
        List<RoutedQueue> named = queues.items().stream()
                .filter(q -> q.id().name().equals(key))
                .map(q -> new RoutedQueue(q.id().format(), key, List.of(new RouteStep(DEFAULT_EXCHANGE, key, false))))
                .toList();
        return new RoutingPreview(
                named,
                named.isEmpty() && queues.truncated()
                        ? List.of("Only the first %,d queues were read, so one of this name may exist."
                                .formatted(RabbitMqReads.CAP))
                        : List.of());
    }

    /** The alternate exchange of the policy that applies; one that cannot be read is said to be unknown. */
    private static Optional<String> policyAlternate(
            ClusterConnection connection, Map<String, String> vhost, String exchange, List<String> unknown) {
        try {
            RabbitMqReads.Found policies = read(connection, RabbitMqIds.POLICY, vhost);
            return PolicyMatches.winner(
                            new PolicyMatches.Candidate(PolicyMatches.EXCHANGE, exchange),
                            policies.items().stream()
                                    .map(RabbitMqPolicies::matched)
                                    .toList())
                    .flatMap(won -> policies.items().stream()
                            .filter(p -> p.id().name().equals(won.name()))
                            .findFirst())
                    .map(p -> RabbitMqReads.text(p, RabbitMqIds.DEFINITION_PREFIX + "alternate-exchange"))
                    .filter(definition -> !definition.isEmpty())
                    // The driver keeps a policy's definition as the JSON it is written in.
                    .map(definition -> JsonMapper.shared().readTree(definition).asString());
        } catch (NotFoundException | BrokerConnectionException _) {
            unknown.add("The policies could not be read, so exchange " + exchange
                    + " may have an alternate exchange that takes the message.");
            return Optional.empty();
        }
    }

    private static RabbitMqReads.Found read(ClusterConnection connection, String kind, Map<String, String> vhost) {
        return RabbitMqReads.all(connection, RabbitMqReads.of(RabbitMqIds.kind(kind), vhost));
    }

    private static Exchange exchange(Resource resource) {
        return new Exchange(
                resource.id().name(), RabbitMqReads.text(resource, RabbitMqIds.EXCHANGE_TYPE), arguments(resource));
    }

    private static Bound bound(Resource resource) {
        List<String> segments = resource.id().path().segments();
        boolean queue = RabbitMqIds.BINDING.equals(resource.id().kind().value());
        return new Bound(
                segments.get(1),
                segments.get(2),
                queue ? target(resource) : null,
                RabbitMqReads.text(resource, RabbitMqIds.FILTER),
                arguments(resource));
    }

    /** The id of the queue a binding leads to, which carries the queue's kind. */
    private static String target(Resource binding) {
        return binding.attributes()
                .raw(StandardAttributes.ROUTE_TARGET.name())
                .map(t -> t instanceof RouteEndpoint.Local(var id) ? id.format() : null)
                .orElseThrow(() -> new IllegalStateException("A binding without its queue: " + binding.id()));
    }

    /** The arguments with their types, which a headers exchange compares too. */
    private static Map<String, Object> arguments(Resource resource) {
        Map<String, Object> out = new TreeMap<>();
        resource.attributes().asMap().forEach((name, value) -> {
            if (name.startsWith(RabbitMqIds.ARGUMENT_PREFIX)) {
                out.put(name.substring(RabbitMqIds.ARGUMENT_PREFIX.length()), value);
            }
        });
        return out;
    }
}
