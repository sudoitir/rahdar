package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourcePage;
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
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingDoubt;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingDoubt.Doubt;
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

    private static final String INTERNAL = "rabbitmq.internal";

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
            return new RoutingPreview(byName(connection, vhost, key), null, List.of());
        }

        List<Resource> exchanges = whole(connection, of(RabbitMqIds.EXCHANGE, vhost));
        Resource first = exchanges.stream()
                .filter(e -> e.id().name().equals(start))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("exchange", start));
        if (RabbitMqReads.flag(first, INTERNAL)) {
            return new RoutingPreview(
                    List.of(), "Exchange " + start + " is internal: only other exchanges can send to it.", List.of());
        }
        List<Bound> bindings = Stream.of(RabbitMqIds.BINDING, RabbitMqIds.EXCHANGE_BINDING)
                .flatMap(kind -> whole(connection, of(kind, vhost)).stream())
                .map(RabbitMqRouting::bound)
                .toList();
        boolean mayReadPolicies = access.holds(clusterId, RabbitMqModule.POLICY_READ);
        List<RoutingDoubt> doubts = new ArrayList<>();
        RabbitMqRouter router = new RabbitMqRouter(
                exchanges.stream().map(RabbitMqRouting::exchange).toList(),
                bindings,
                name -> policyAlternate(connection, vhost, name, mayReadPolicies, doubts));
        RoutingPreview routed = router.route(start, key, request.headers() == null ? Map.of() : request.headers());
        return new RoutingPreview(
                routed.queues(),
                null,
                Stream.concat(doubts.stream(), routed.unknown().stream()).toList());
    }

    /** The default exchange sends a message to the queue its key names. */
    private static List<RoutedQueue> byName(ClusterConnection connection, Map<String, String> vhost, String key) {
        if (key.isEmpty()) {
            return List.of();
        }
        ResourceQuery query = ResourceQuery.of(ResourceClass.SUBSCRIPTION)
                .where(vhost)
                .named(key)
                .project(Set.of(RabbitMqIds.DURABLE));
        return whole(connection, query).stream()
                // The query reads * and ? as wildcards; a queue's name may contain either.
                .filter(q -> q.id().name().equals(key))
                .map(q -> new RoutedQueue(q.id().format(), key, List.of(new RouteStep(DEFAULT_EXCHANGE, key, false))))
                .toList();
    }

    /** The alternate exchange of the policy that applies; a doubt about which one that is goes to the caller. */
    private static Optional<String> policyAlternate(
            ClusterConnection connection,
            Map<String, String> vhost,
            String exchange,
            boolean mayRead,
            List<RoutingDoubt> doubts) {
        if (!mayRead) {
            doubts.add(new RoutingDoubt(
                    Doubt.POLICIES_UNREAD,
                    exchange,
                    "You may not read this cluster's policies, and one may give exchange " + exchange
                            + " an alternate exchange that takes the message."));
            return Optional.empty();
        }
        List<Resource> policies;
        try {
            policies = whole(connection, of(RabbitMqIds.POLICY, vhost));
        } catch (NotFoundException | BrokerConnectionException _) {
            doubts.add(new RoutingDoubt(
                    Doubt.POLICIES_UNREAD,
                    exchange,
                    "The policies could not be read, and one may give exchange " + exchange
                            + " an alternate exchange that takes the message."));
            return Optional.empty();
        }
        PolicyMatches.Standing standing = PolicyMatches.standing(
                new PolicyMatches.Candidate(PolicyMatches.EXCHANGE, exchange),
                policies.stream().map(RabbitMqPolicies::matched).toList());
        Optional<String> alternate = standing.winner().flatMap(won -> alternateOf(policies, won));
        List<String> rivals = standing.rivals().stream()
                .filter(rival -> !alternateOf(policies, rival).equals(alternate))
                .map(PolicyMatches.Policy::name)
                .toList();
        if (!rivals.isEmpty()) {
            doubts.add(new RoutingDoubt(
                    Doubt.POLICY_UNCERTAIN,
                    exchange,
                    "Policy " + String.join(", ", rivals) + " may apply to exchange " + exchange
                            + " and give it another alternate exchange."));
        }
        return alternate;
    }

    private static Optional<String> alternateOf(List<Resource> policies, PolicyMatches.Policy policy) {
        return policies.stream()
                .filter(p -> p.id().name().equals(policy.name()))
                .map(p -> RabbitMqReads.text(p, RabbitMqIds.DEFINITION_PREFIX + "alternate-exchange"))
                .filter(definition -> !definition.isEmpty())
                // The driver keeps a policy's definition as the JSON it is written in.
                .map(definition -> JsonMapper.shared().readTree(definition).asString())
                .findFirst();
    }

    private static ResourceQuery of(String kind, Map<String, String> vhost) {
        return RabbitMqReads.of(RabbitMqIds.kind(kind), vhost);
    }

    /**
     * Everything the query selects, and no page of it: the management API gives bindings and policies whole for every
     * page, and an answer from a part of them could name queues that get nothing.
     */
    private static List<Resource> whole(ClusterConnection connection, ResourceQuery query) {
        return RabbitMqFailures.call(() -> {
            List<Resource> out = new ArrayList<>();
            Optional<String> next = Optional.empty();
            do {
                ResourcePage page = connection
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                out.addAll(page.items());
                next = page.continueToken();
            } while (next.isPresent());
            return out;
        });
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
