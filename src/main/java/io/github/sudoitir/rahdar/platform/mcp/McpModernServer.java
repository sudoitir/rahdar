package io.github.sudoitir.rahdar.platform.mcp;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.modern.JsonRpc;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.CacheScope;
import io.modelcontextprotocol.modern.server.McpAsyncResponse;
import io.modelcontextprotocol.modern.server.McpFeature;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpRequestManager;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpTransportResponse;
import io.modelcontextprotocol.modern.server.RequestStateCodec;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serves protocol version 2026-07-28 from the server that serves the earlier ones. Every method is forwarded to
 * the handler {@link McpGate} wraps, so a tool, a refusal and an audit row are the same whichever version a client
 * speaks, and a plugin's tool appears in both at once.
 *
 * <p>What is this version's own is added on the way out: the result type, a fixed order for lists, and how long a
 * client may keep an answer. Every answer depends on who asks, so none may be shared between callers.
 */
final class McpModernServer implements McpRequestManager {

    /** How long a client may reuse a list. A changed grant or a new plugin shows up within this time. */
    static final long LIST_TTL_MS = 60_000;

    /** The code the earlier versions use for an unknown resource; this one uses invalid params. */
    private static final int LEGACY_RESOURCE_NOT_FOUND = -32002;

    private static final Map<String, String> LISTS = Map.of(
            McpSchema.METHOD_TOOLS_LIST, "tools",
            McpSchema.METHOD_PROMPTS_LIST, "prompts",
            McpSchema.METHOD_RESOURCES_LIST, "resources",
            McpSchema.METHOD_RESOURCES_TEMPLATES_LIST, "resourceTemplates");

    /**
     * No answer asks the client to carry state, so a request that brings some is malformed. Without this the SDK makes
     * a random key, and logs a warning, for every server built.
     */
    private static final RequestStateCodec NO_STATE = new RequestStateCodec() {
        @Override
        public String seal(McpRequestContext context, String state) {
            throw new UnsupportedOperationException("No answer carries request state");
        }

        @Override
        public String open(McpRequestContext context, String sealed) {
            throw McpException.invalidParams("This server gave no requestState.");
        }
    };

    private final Supplier<McpStatelessServerHandler> gated;
    private final Supplier<String> instructions;
    private final McpSchema.Implementation info;
    private final JsonMapper json;
    private final McpServer server;

    McpModernServer(
            Supplier<McpStatelessServerHandler> gated,
            Supplier<String> instructions,
            McpSchema.Implementation info,
            JsonMapper json) {
        this.gated = gated;
        this.instructions = instructions;
        this.info = info;
        this.json = json;
        this.server = build(null);
    }

    @Override
    public Mono<McpTransportResponse> handleBlocking(McpTransportContext context, JsonRpc.JSONRPCRequest request) {
        // The instructions name only what this caller is offered, so discovery is answered per caller.
        // Deferred, so that a failure to build them is answered by the transport like any other.
        return Mono.defer(() -> {
            McpServer target =
                    McpSchema.METHOD_SERVER_DISCOVER.equals(request.method()) ? build(instructions.get()) : server;
            return target.handleBlocking(context, request);
        });
    }

    @Override
    public Mono<McpTransportResponse> handle(McpTransportContext context, JsonRpc.JSONRPCRequest request) {
        return server.handle(context, request);
    }

    @Override
    public Mono<Void> handleNotification(McpTransportContext context, JsonRpc.JSONRPCNotification notification) {
        return server.handleNotification(context, notification);
    }

    private McpServer build(String text) {
        McpServer.Builder builder = McpServer.builder()
                .serverInfo(info)
                .feature(new Forwarded())
                .requestStateCodec(NO_STATE)
                .discoverCache(LIST_TTL_MS, CacheScope.PRIVATE);
        return (text == null ? builder : builder.instructions(text)).build();
    }

    private final class Forwarded implements McpFeature {

        @Override
        public Set<String> methods() {
            return Set.of(
                    McpSchema.METHOD_TOOLS_LIST,
                    McpSchema.METHOD_TOOLS_CALL,
                    McpSchema.METHOD_RESOURCES_LIST,
                    McpSchema.METHOD_RESOURCES_TEMPLATES_LIST,
                    McpSchema.METHOD_RESOURCES_READ,
                    McpSchema.METHOD_PROMPTS_LIST,
                    McpSchema.METHOD_PROMPTS_GET);
        }

        @Override
        public void capabilities(McpSchema.ServerCapabilities.Builder capabilities) {
            capabilities.tools(false).resources(false, false).prompts(false);
        }

        @Override
        public Mono<McpAsyncResponse<Answer>> handle(McpRequestContext context, Object params) {
            // Subscribed on the servlet thread, where the caller's security context lives (ADR-0045).
            return Mono.fromCallable(() -> McpAsyncResponse.result(forward(context, params)));
        }
    }

    private Answer forward(McpRequestContext context, Object params) {
        JSONRPCResponse response = gated.get()
                .handleRequest(
                        context.transportContext(),
                        new JSONRPCRequest(
                                io.modelcontextprotocol.spec.McpSchema.JSONRPC_VERSION,
                                context.method(),
                                context.requestId(),
                                params))
                .block();
        if (response == null) {
            throw new McpException(McpSchema.ErrorCodes.INTERNAL_ERROR, "No response");
        }
        if (response.error() != null) {
            int code = response.error().code();
            throw new McpException(
                    code == LEGACY_RESOURCE_NOT_FOUND ? McpSchema.ErrorCodes.INVALID_PARAMS : code,
                    response.error().message(),
                    response.error().data());
        }
        return answer(context.method(), response.result());
    }

    @SuppressWarnings("unchecked")
    private Answer answer(String method, Object result) {
        Map<String, Object> fields = new LinkedHashMap<>(json.convertValue(result, Map.class));
        Object meta = fields.remove("_meta");
        fields.remove("resultType");
        String list = LISTS.get(method);
        if (list != null) {
            if (fields.get(list) instanceof List<?> items) {
                List<Object> ordered = new ArrayList<>(items);
                ordered.sort(Comparator.comparing(McpModernServer::nameOf));
                fields.put(list, ordered);
            }
            fields.put("ttlMs", LIST_TTL_MS);
            fields.put("cacheScope", "private");
        } else if (McpSchema.METHOD_RESOURCES_READ.equals(method)) {
            // A resource is a live reading of a broker.
            fields.put("ttlMs", 0);
            fields.put("cacheScope", "private");
        }
        return new Answer(fields, meta instanceof Map<?, ?> m ? (Map<String, Object>) m : null);
    }

    private static String nameOf(Object item) {
        return item instanceof Map<?, ?> m ? String.valueOf(m.get("name")) : "";
    }

    /** A complete result of any method, field for field what the earlier versions' server answered. */
    record Answer(
            @JsonIgnore Map<String, Object> fields,
            @JsonProperty("_meta") Map<String, Object> meta) implements McpSchema.Result {

        @Override
        @JsonProperty("resultType")
        public String resultType() {
            return "complete";
        }

        @JsonAnyGetter
        Map<String, Object> any() {
            return fields;
        }
    }
}
