package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RouteStep;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutedQueue;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingDoubt;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingDoubt.Doubt;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RoutingPreview;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Where RabbitMQ would send a message, worked out from the exchanges and bindings of one virtual host as the broker does
 * it: a message goes through each exchange once, and an exchange with no match hands it to its alternate exchange.
 * {@code RabbitMqRoutingRealBrokerTest} holds it to what a broker delivers.
 */
final class RabbitMqRouter {

    private static final String ALTERNATE = "alternate-exchange";
    private static final String MATCH = "x-match";

    /** An exchange as it matters here; the arguments are without the driver's prefix. */
    record Exchange(String name, String type, Map<String, Object> arguments) {}

    /** A binding; {@code queueId} is null for one to another exchange. */
    record Bound(String source, String destination, String queueId, String key, Map<String, Object> arguments) {}

    private record Stop(String exchange, List<RouteStep> path) {}

    private final Map<String, Exchange> exchanges = new LinkedHashMap<>();
    private final List<Bound> bindings;
    /** The alternate exchange a policy gives an exchange, asked only when a message has nowhere else to go. */
    private final Function<String, Optional<String>> policyAlternate;

    private final Map<String, RoutedQueue> queues = new LinkedHashMap<>();
    private final List<RoutingDoubt> unknown = new ArrayList<>();

    RabbitMqRouter(List<Exchange> exchanges, List<Bound> bindings, Function<String, Optional<String>> policyAlternate) {
        exchanges.forEach(e -> this.exchanges.put(e.name(), e));
        this.bindings = bindings;
        this.policyAlternate = policyAlternate;
    }

    RoutingPreview route(String start, String key, Map<String, String> headers) {
        Set<String> seen = new HashSet<>(Set.of(start));
        Deque<Stop> work = new ArrayDeque<>(List.of(new Stop(start, List.of())));
        while (!work.isEmpty()) {
            Stop stop = work.poll();
            Exchange exchange = exchanges.get(stop.exchange());
            if (exchange == null) {
                // RabbitMQ drops a message for an alternate exchange that is not there.
                continue;
            }
            Optional<String> type = routedAs(exchange);
            if (type.isEmpty()) {
                unknown.add(new RoutingDoubt(
                        Doubt.EXCHANGE_TYPE,
                        exchange.name(),
                        "Exchange " + exchange.name() + " is of type " + exchange.type()
                                + ", whose choice of queues cannot be told in advance."));
                continue;
            }
            List<Bound> matched = bindings.stream()
                    .filter(b -> b.source().equals(exchange.name()))
                    .filter(b -> matches(type.get(), b, key, headers))
                    .toList();
            for (Bound bound : matched) {
                List<RouteStep> path = with(stop.path(), new RouteStep(exchange.name(), bound.key(), false));
                if (bound.queueId() != null) {
                    queues.putIfAbsent(bound.queueId(), new RoutedQueue(bound.queueId(), bound.destination(), path));
                } else if (seen.add(bound.destination())) {
                    work.add(new Stop(bound.destination(), path));
                }
            }
            if (matched.isEmpty()) {
                alternate(exchange)
                        .filter(seen::add)
                        .ifPresent(a ->
                                work.add(new Stop(a, with(stop.path(), new RouteStep(exchange.name(), "", true)))));
            }
        }
        return new RoutingPreview(List.copyOf(queues.values()), null, List.copyOf(unknown));
    }

    private Optional<String> alternate(Exchange exchange) {
        Object declared = exchange.arguments().get(ALTERNATE);
        return declared != null ? Optional.of(String.valueOf(declared)) : policyAlternate.apply(exchange.name());
    }

    /** The built-in type that decides, or empty for a type of a plugin whose choice is its own. */
    private static Optional<String> routedAs(Exchange exchange) {
        String type = "x-delayed-message".equals(exchange.type())
                ? String.valueOf(exchange.arguments().get("x-delayed-type"))
                : exchange.type();
        return switch (type) {
            case "direct", "fanout", "topic", "headers" -> Optional.of(type);
            default -> Optional.empty();
        };
    }

    private static boolean matches(String type, Bound bound, String key, Map<String, String> headers) {
        return switch (type) {
            case "direct" -> bound.key().equals(key);
            case "topic" -> topic(words(bound.key()), words(key));
            case "headers" -> headers(bound.arguments(), headers);
            default -> true;
        };
    }

    private static List<String> words(String key) {
        return key.isEmpty() ? List.of() : List.of(key.split("\\.", -1));
    }

    /** Whether the pattern covers the words: {@code *} is one word, {@code #} any number of them. */
    static boolean topic(List<String> pattern, List<String> words) {
        // covered[i]: the pattern read so far covers the first i words.
        boolean[] covered = new boolean[words.size() + 1];
        covered[0] = true;
        for (String part : pattern) {
            boolean[] next = new boolean[covered.length];
            for (int i = 0; i < covered.length; i++) {
                if ("#".equals(part)) {
                    next[i] = covered[i] || i > 0 && next[i - 1];
                } else {
                    next[i] = i > 0 && covered[i - 1] && ("*".equals(part) || part.equals(words.get(i - 1)));
                }
            }
            covered = next;
        }
        return covered[words.size()];
    }

    /** A sent header is text, so a binding that asks for a number or a flag does not match it, as on the broker. */
    private static boolean headers(Map<String, Object> arguments, Map<String, String> headers) {
        String mode = String.valueOf(arguments.getOrDefault(MATCH, "all"));
        boolean withX = mode.endsWith("-with-x");
        Stream<Map.Entry<String, Object>> asked = arguments.entrySet().stream()
                .filter(a -> withX ? !MATCH.equals(a.getKey()) : !a.getKey().startsWith("x-"));
        return mode.startsWith("any") ? asked.anyMatch(a -> has(headers, a)) : asked.allMatch(a -> has(headers, a));
    }

    private static boolean has(Map<String, String> headers, Map.Entry<String, Object> asked) {
        String sent = headers.get(asked.getKey());
        // RabbitMQ shows an argument without a value as undefined, and then asks only that the header is there.
        return sent != null && ("undefined".equals(asked.getValue()) || sent.equals(asked.getValue()));
    }

    private static List<RouteStep> with(List<RouteStep> path, RouteStep step) {
        return Stream.concat(path.stream(), Stream.of(step)).toList();
    }
}
