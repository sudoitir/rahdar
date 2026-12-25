package io.github.sudoitir.rahdar.platform.mcp;

import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcModernServerTransport;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * Puts {@link McpGate} between the servlet transports and the MCP server (ADR-0137), and serves two generations of
 * the protocol on {@code /mcp}.
 *
 * <p>The autoconfigured {@link WebMvcStatelessServerTransport} serves the versions up to 2025-11-25 through its
 * router; the server is handed {@link #mcpGatedTransport} instead, whose {@code setMcpHandler} installs the
 * server's handler on the real transport wrapped in the gate. The router bean asks for the concrete type and the
 * server for the interface, which is what lets both coexist. {@link McpModernServer} forwards version 2026-07-28
 * into that same wrapped handler.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "spring.ai.mcp.server", name = "enabled", havingValue = "true", matchIfMissing = true)
class McpGateConfiguration {

    static final String VERSION_HEADER = "MCP-Protocol-Version";
    static final String METHOD_HEADER = "Mcp-Method";

    /** The versions that start with {@code initialize}. Any other version is the new server's to answer or refuse. */
    static final Set<String> HANDSHAKE_VERSIONS = Set.of("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25");

    /** The gated handler, once the server has registered it. */
    static final class GatedHandler {

        private final AtomicReference<McpStatelessServerHandler> handler = new AtomicReference<>();

        McpStatelessServerHandler get() {
            McpStatelessServerHandler current = handler.get();
            if (current == null) {
                throw new IllegalStateException("The MCP server is not ready");
            }
            return current;
        }
    }

    @Bean
    GatedHandler mcpGatedHandler() {
        return new GatedHandler();
    }

    @Bean
    @Primary
    McpStatelessServerTransport mcpGatedTransport(
            WebMvcStatelessServerTransport transport, McpGate gate, GatedHandler gated) {
        return new McpStatelessServerTransport() {
            @Override
            public void setMcpHandler(McpStatelessServerHandler handler) {
                McpStatelessServerHandler wrapped = gate.wrap(handler);
                gated.handler.set(wrapped);
                transport.setMcpHandler(wrapped);
            }

            @Override
            public void close() {
                transport.close();
            }

            @Override
            public Mono<Void> closeGracefully() {
                return transport.closeGracefully();
            }

            @Override
            public List<String> protocolVersions() {
                return transport.protocolVersions();
            }
        };
    }

    @Bean
    McpServerCustomizer<WebMvcStatelessServerTransport.Builder> mcpTransportOriginCheck(McpOriginCheck origins) {
        return builder ->
                builder.securityValidator(headers -> origins.check(header(headers, "Origin"), header(headers, "Host")));
    }

    /** Before the autoconfigured router, which takes every request that is left. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    RouterFunction<ServerResponse> mcpModernRouter(
            GatedHandler gated,
            McpToolCatalog catalog,
            McpOriginCheck origins,
            @Qualifier("mcpServerJsonMapper") JsonMapper json,
            @Value("${spring.ai.mcp.server.name}") String name,
            @Value("${spring.ai.mcp.server.version}") String version) {
        McpModernServer server = new McpModernServer(
                gated::get,
                catalog::instructions,
                McpSchema.Implementation.builder(name, version).build(),
                json);
        RequestPredicate modern = McpGateConfiguration::isModern;
        return RouterFunctions.nest(
                modern,
                WebMvcModernServerTransport.builder(server)
                        .jsonMapper(new JacksonMcpJsonMapper(json))
                        .messageEndpoint("/mcp")
                        .httpHeaderValidator(
                                headers -> origins.check(headers.getHeader("Origin"), headers.getHeader("Host")))
                        .build()
                        .getRouterFunction());
    }

    /**
     * Whether a request belongs to the new generation: it names its method in a header, or a version that does not
     * start with a handshake. A request that names neither is an earlier client's.
     */
    static boolean isModern(ServerRequest request) {
        if (request.headers().firstHeader(METHOD_HEADER) != null) {
            return true;
        }
        String version = request.headers().firstHeader(VERSION_HEADER);
        return version != null && !HANDSHAKE_VERSIONS.contains(version);
    }

    private static List<String> header(Map<String, List<String>> headers, String name) {
        return headers.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(name))
                .flatMap(e -> e.getValue().stream())
                .toList();
    }
}
