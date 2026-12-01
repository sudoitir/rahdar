package io.github.sudoitir.rahdar.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.ConnectOptions;
import io.github.sudoitir.openbroker.ConnectRequest;
import io.github.sudoitir.openbroker.CredentialSource;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.NodeSpec;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerTarget;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNode;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.test.web.client.ResponseCreator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A Jolokia agent that answers from fixtures, in order, for tests of code that talks to Artemis
 * through an {@link ArtemisNode}. The expectations read like {@code MockRestServiceServer}'s, and take
 * its response creators ({@code withSuccess}, {@code withStatus}): each fixture answers the next request,
 * the matchers given to {@code andExpect} are checked against it, and {@link #requests()} gives what was
 * sent. The answers go
 * through the real broker SDK driver, so its parsing and error mapping are part of the test.
 */
public final class FixtureJolokia implements AutoCloseable {

    private record Answer(
            List<RequestMatcher> matchers, @Nullable ClientHttpResponse response) {}

    private final Queue<Answer> answers = new ConcurrentLinkedQueue<>();
    private final List<AssertionError> mismatches = new CopyOnWriteArrayList<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;
    private final List<AutoCloseable> opened = new ArrayList<>();
    private volatile @Nullable UnaryOperator<String> otherwise;
    private volatile @Nullable Map<String, Object> load;
    private final JsonMapper json = new JsonMapper();

    /** The attribute that tells a load read from the read of the HA attributes. */
    private static final String LOAD_MARKER = "AddressMemoryUsage";

    public FixtureJolokia() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            try (exchange) {
                byte[] sent = exchange.getRequestBody().readAllBytes();
                requests.add(new String(sent, StandardCharsets.UTF_8));
                if (bulk(exchange, sent)) {
                    return;
                }
                Answer next = answers.poll();
                UnaryOperator<String> fallback = otherwise;
                if (next == null && fallback != null) {
                    byte[] body = fallback.apply(new String(sent, StandardCharsets.UTF_8))
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", MediaType.APPLICATION_JSON_VALUE);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    return;
                }
                if (next == null) {
                    exchange.sendResponseHeaders(500, -1);
                    return;
                }
                check(next.matchers(), exchange.getRequestMethod(), sent);
                if (next.response() == null) {
                    // A transport failure: the connection closes before any response, as when nothing listens.
                    return;
                }
                ClientHttpResponse answer = next.response();
                answer.getHeaders()
                        .forEach((name, values) -> exchange.getResponseHeaders().put(name, values));
                byte[] body = answer.getBody().readAllBytes();
                exchange.sendResponseHeaders(answer.getStatusCode().value(), body.length == 0 ? -1 : body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
    }

    /**
     * Answers a Jolokia bulk request, a JSON array of reads, as the real agent does: one answer per element, in order,
     * each element answered as it would be alone, so the driver can describe a node in one round trip. A load read
     * (the broker's memory, disk, connection and uptime attributes) is answered by {@link #load} when a test gave
     * one, and otherwise as a broker that is not started answers it, so a test that expects no load sees none.
     * Returns false for anything else, which is answered by the queue as before.
     */
    private boolean bulk(HttpExchange exchange, byte[] sent) throws IOException {
        JsonNode parsed;
        try {
            parsed = json.readTree(sent);
        } catch (RuntimeException _) {
            return false;
        }
        // Only the node description is split: any other array is one request whose fixture holds its whole answer.
        if (!parsed.isArray() || !hasLoadRead(parsed) || (answers.isEmpty() && otherwise != null)) {
            return false;
        }
        ArrayNode out = json.createArrayNode();
        for (JsonNode element : parsed) {
            if (isLoadRead(element)) {
                out.add(loadAnswer(element));
                continue;
            }
            Answer next = answers.poll();
            UnaryOperator<String> fallback = otherwise;
            if (next == null && fallback != null) {
                out.add(json.readTree(fallback.apply(element.toString())));
                continue;
            }
            if (next == null) {
                exchange.sendResponseHeaders(500, -1);
                return true;
            }
            check(
                    next.matchers(),
                    exchange.getRequestMethod(),
                    element.toString().getBytes(StandardCharsets.UTF_8));
            if (next.response() == null) {
                // A transport failure: the connection closes before any response.
                return true;
            }
            ClientHttpResponse answer = next.response();
            byte[] body = answer.getBody().readAllBytes();
            if (answer.getStatusCode().value() != 200) {
                answer.getHeaders()
                        .forEach((name, values) -> exchange.getResponseHeaders().put(name, values));
                exchange.sendResponseHeaders(answer.getStatusCode().value(), body.length == 0 ? -1 : body.length);
                exchange.getResponseBody().write(body);
                return true;
            }
            out.add(json.readTree(body));
        }
        byte[] body = out.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        return true;
    }

    private static boolean hasLoadRead(JsonNode requests) {
        for (JsonNode request : requests) {
            if (isLoadRead(request)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLoadRead(JsonNode request) {
        JsonNode attribute = request.path("attribute");
        if (attribute.isArray()) {
            for (JsonNode a : attribute) {
                if (a.asString("").equals(LOAD_MARKER)) {
                    return true;
                }
            }
            return false;
        }
        return attribute.asString("").equals(LOAD_MARKER);
    }

    private JsonNode loadAnswer(JsonNode request) {
        ObjectNode response = json.createObjectNode();
        response.set("request", request);
        Map<String, Object> supplied = load;
        if (supplied == null) {
            response.put("status", 500);
            response.put("error_type", "java.lang.IllegalStateException");
            response.put("error", "Broker is not started, so it has no load to read");
            return response;
        }
        response.put("status", 200);
        response.set("value", json.valueToTree(supplied));
        return response;
    }

    /**
     * The load a broker reports for a bulk read, by the broker's own attribute names ({@code AddressMemoryUsage},
     * {@code GlobalMaxSize}, {@code DiskStoreUsage}, {@code MaxDiskUsage}, {@code ConnectionCount},
     * {@code UptimeMillis}). Without it the load read is answered as a broker that is not started answers it.
     */
    public FixtureJolokia load(Map<String, Object> attributes) {
        load = Map.copyOf(attributes);
        return this;
    }

    /** The next request is answered by what {@code andRespond} creates. */
    public Expectation expect() {
        return new Expectation();
    }

    /** Answers every request no expectation is left for: the request body in, the response body out. */
    public FixtureJolokia otherwise(UnaryOperator<String> answer) {
        otherwise = answer;
        return this;
    }

    /** The agent's URL. */
    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/console/jolokia";
    }

    /** An Artemis node reached at this agent, through the broker SDK. */
    public ArtemisNode node() {
        return ArtemisNodes.node(target());
    }

    /** The node as the SDK sees it, for code that takes a {@link BrokerTarget}. */
    public BrokerTarget target() {
        BrokerDrivers drivers = BrokerDrivers.load();
        ClusterConnection connection = drivers.connect(new ConnectRequest(
                "artemis",
                ClusterSpec.ofNodes(List.of(
                        new NodeSpec(NodeId.of(url()), List.of(new Endpoint(Plane.MANAGEMENT, "jolokia", url()))))),
                CredentialSource.none(),
                ConnectOptions.defaults()));
        opened.add(connection);
        opened.add(drivers);
        return new BrokerTarget(connection, NodeId.of(url()));
    }

    /**
     * One cluster connection whose nodes are these agents, each named as the gateway names the node
     * of that id, for code that reads a cluster through {@code BrokerGateway.cluster}. It closes with
     * the first agent.
     */
    public static ClusterConnection cluster(Map<UUID, FixtureJolokia> nodes) {
        BrokerDrivers drivers = BrokerDrivers.load();
        List<NodeSpec> specs = nodes.entrySet().stream()
                .map(e -> new NodeSpec(
                        BrokerGateway.idOf(e.getKey()),
                        List.of(new Endpoint(
                                Plane.MANAGEMENT, "jolokia", e.getValue().url()))))
                .toList();
        ClusterConnection connection = drivers.connect(new ConnectRequest(
                "artemis", ClusterSpec.ofNodes(specs), CredentialSource.none(), ConnectOptions.defaults()));
        FixtureJolokia first = nodes.values().iterator().next();
        first.opened.add(connection);
        first.opened.add(drivers);
        return connection;
    }

    /** The request bodies the agent received, in order. */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    /** Fails with the first {@code andExpect} matcher a request did not meet. */
    public void verify() {
        if (!mismatches.isEmpty()) {
            throw mismatches.getFirst();
        }
    }

    private void check(List<RequestMatcher> matchers, String method, byte[] body) throws IOException {
        MockClientHttpRequest request = new MockClientHttpRequest(HttpMethod.valueOf(method), URI.create(url()));
        request.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        request.getBody().write(body);
        for (RequestMatcher matcher : matchers) {
            try {
                matcher.match(request);
            } catch (AssertionError e) {
                mismatches.add(e);
            }
        }
    }

    @Override
    public void close() {
        for (AutoCloseable c : opened) {
            try {
                c.close();
            } catch (Exception _) {
                // A test helper: nothing to do about a close that fails.
            }
        }
        server.stop(0);
    }

    /**
     * One expected request. The matcher given to {@code expect} names the URL, which this agent does not
     * serve, and is not checked; the ones given to {@code andExpect} are checked against the request.
     */
    public final class Expectation {

        private final List<RequestMatcher> matchers = new ArrayList<>();

        private Expectation() {}

        public Expectation andExpect(RequestMatcher matcher) {
            matchers.add(matcher);
            return this;
        }

        /** Answers with what {@code creator} makes; a creator that throws drops the connection instead. */
        public void andRespond(ResponseCreator creator) {
            ClientHttpResponse response;
            try {
                response = creator.createResponse(null);
            } catch (IOException _) {
                response = null;
            }
            answers.add(new Answer(List.copyOf(matchers), response));
        }
    }
}
