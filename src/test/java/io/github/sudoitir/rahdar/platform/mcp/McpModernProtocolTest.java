package io.github.sudoitir.rahdar.platform.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import io.github.sudoitir.rahdar.feature.apitokens.ApiTokenService;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventEntity;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.support.McpFixture;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;

/** {@code /mcp} serves protocol version 2026-07-28 and the earlier ones, through one gate. */
class McpModernProtocolTest extends PostgresIntegrationTest {

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    AuditEventRepository auditEvents;

    @Autowired
    AppUserRepository users;

    @Autowired
    RoleRepository roles;

    @Autowired
    RolePermissionRepository rolePermissions;

    @Autowired
    UserRoleRepository userRoles;

    @Autowired
    ApiTokenService tokens;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void cleanUp() {
        auditEvents.deleteAll();
    }

    @Test
    void discoveryDescribesOnlyWhatThisCallerIsOffered() throws Exception {
        JsonNode result = McpFixture.modernRpc(mvc, key(List.of("list_resources")), "server/discover", Map.of())
                .path("result");

        assertThat(result.path("resultType").asString())
                .describedAs("%s", result)
                .isEqualTo("complete");
        assertThat(result.path("supportedVersions").get(0).asString()).isEqualTo(McpFixture.MODERN);
        assertThat(result.path("cacheScope").asString()).isEqualTo("private");
        assertThat(result.path("instructions").asString())
                .contains("list_resources")
                .doesNotContain("resource_lifecycle", "diagnose");
        assertThat(result.path("capabilities").has("tools")).isTrue();
    }

    @Test
    void bothVersionsOfferTheSameToolsAndTheNewOneInAFixedOrder() throws Exception {
        McpFixture.Key key = key(List.of());

        JsonNode modern = McpFixture.modernRpc(mvc, key, "tools/list", Map.of()).path("result");
        List<String> names = names(modern);

        assertThat(names)
                .isSorted()
                .containsExactlyInAnyOrderElementsOf(
                        names(McpFixture.rpc(mvc, key, "tools/list", Map.of()).path("result")));
        assertThat(modern.path("resultType").asString()).isEqualTo("complete");
        assertThat(modern.path("cacheScope").asString()).isEqualTo("private");
        assertThat(modern.path("ttlMs").asLong()).isEqualTo(McpModernServer.LIST_TTL_MS);
        assertThat(modern.path("tools").get(0).has("inputSchema")).isTrue();
    }

    @Test
    void aCallRunsThroughTheGateAndIsAudited() throws Exception {
        JsonNode result = McpFixture.modernRpc(
                        mvc,
                        key(List.of()),
                        "tools/call",
                        Map.of("name", McpToolCatalog.HELP_TOOL, "arguments", Map.of()))
                .path("result");

        assertThat(result.path("resultType").asString())
                .describedAs("%s", result)
                .isEqualTo("complete");
        assertThat(result.path("content").get(0).path("text").asString()).contains("list_resources");
        assertThat(toolCalls(McpToolCatalog.HELP_TOOL)).singleElement().satisfies(row -> {
            assertThat(row.getOutcome()).isEqualTo("SUCCESS");
            assertThat(row.getUsername()).contains("[token: mcp-test-key]");
        });
    }

    @Test
    void aToolOutsideTheListAnswersAsUnknownAndIsAudited() throws Exception {
        McpFixture.Key key = key(List.of("list_resources"));

        JsonNode refused = McpFixture.modernRpc(
                mvc, key, "tools/call", Map.of("name", "diagnose", "arguments", Map.of("clusterId", "x")));
        JsonNode unknown =
                McpFixture.modernRpc(mvc, key, "tools/call", Map.of("name", "no_such_tool", "arguments", Map.of()));

        assertThat(refused.path("error").path("code").asInt())
                .describedAs("%s", refused)
                .isEqualTo(-32602);
        assertThat(refused.path("error").path("message").asString())
                .isEqualTo(unknown.path("error").path("message").asString());
        assertThat(toolCalls("diagnose").getFirst().getOutcome()).isEqualTo("FAILURE");
    }

    @Test
    void resourcesAndPromptsAnswerAndAnUnknownResourceIsInvalidParams() throws Exception {
        McpFixture.Key key = key(List.of());

        assertThat(McpFixture.modernRpc(mvc, key, "resources/templates/list", Map.of())
                        .path("result")
                        .path("resourceTemplates"))
                .isNotEmpty();
        assertThat(McpFixture.modernRpc(mvc, key, "prompts/list", Map.of())
                        .path("result")
                        .path("prompts"))
                .isNotEmpty();
        JsonNode read = McpFixture.modernRpc(mvc, key, "resources/read", Map.of("uri", "rahdar://tools"))
                .path("result");
        assertThat(read.path("contents")).describedAs("%s", read).isNotEmpty();
        assertThat(read.path("ttlMs").asLong(-1)).isZero();
        assertThat(McpFixture.modernRpc(mvc, key, "resources/read", Map.of("uri", "rahdar://no/such"))
                        .path("error")
                        .path("code")
                        .asInt())
                .isEqualTo(-32602);
    }

    @Test
    void aHeaderThatDisagreesWithTheBodyIsRefused() throws Exception {
        var request = McpFixture.modern(
                key(List.of("list_resources")),
                "tools/call",
                Map.of("name", McpToolCatalog.HELP_TOOL, "arguments", Map.of()));
        MockHttpServletResponse response = mvc.perform(request.with(sent -> {
                    sent.removeHeader("Mcp-Name");
                    sent.addHeader("Mcp-Name", "list_resources");
                    return sent;
                }))
                .andReturn()
                .getResponse();

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(toolCalls(McpToolCatalog.HELP_TOOL)).isEmpty();
    }

    @Test
    void anUnknownVersionIsAnsweredWithTheOnesThatWork() throws Exception {
        MockHttpServletResponse response = mvc.perform(MockMvcRequestBuilders.post("/mcp")
                        .header("Authorization", key(List.of()).bearer())
                        .header("MCP-Protocol-Version", "2099-01-01")
                        .header("Mcp-Method", "tools/list")
                        .contentType("application/json")
                        .accept("application/json", "text/event-stream")
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"_meta\":{"
                                + "\"io.modelcontextprotocol/protocolVersion\":\"2099-01-01\","
                                + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}"))
                .andReturn()
                .getResponse();

        assertThat(response.getContentAsString()).contains("-32022").contains(McpFixture.MODERN);
    }

    @Test
    void everyEarlierVersionStillReachesTheEarlierServer() throws Exception {
        McpFixture.Key key = key(List.of());
        for (String version : McpGateConfiguration.HANDSHAKE_VERSIONS) {
            String body = mvc.perform(MockMvcRequestBuilders.post("/mcp")
                            .header("Authorization", key.bearer())
                            .header("MCP-Protocol-Version", version)
                            .contentType("application/json")
                            .accept("application/json", "text/event-stream")
                            .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            assertThat(body).describedAs(version).contains("list_resources").doesNotContain("resultType");
        }
    }

    @Test
    void anUnauthenticatedCallIsRefused() throws Exception {
        int status = mvc.perform(MockMvcRequestBuilders.post("/mcp")
                        .with(csrf())
                        .header("MCP-Protocol-Version", McpFixture.MODERN)
                        .header("Mcp-Method", "tools/list")
                        .contentType("application/json")
                        .content("{}"))
                .andReturn()
                .getResponse()
                .getStatus();
        assertThat(status).isEqualTo(401);
    }

    @Test
    void aPageOnAnotherSiteIsRefusedInBothVersionsAndAnApplicationIsNot() throws Exception {
        McpFixture.Key key = key(List.of());
        for (String origin : List.of("https://evil.example", "http://localhost:6274", "null")) {
            assertThat(status(key, origin, true)).describedAs("new, " + origin).isEqualTo(403);
            assertThat(status(key, origin, false))
                    .describedAs("earlier, " + origin)
                    .isEqualTo(403);
        }
        for (String origin : List.of("http://localhost", "vscode-file://vscode-app")) {
            assertThat(status(key, origin, true)).describedAs("new, " + origin).isEqualTo(200);
            assertThat(status(key, origin, false))
                    .describedAs("earlier, " + origin)
                    .isEqualTo(200);
        }
    }

    private int status(McpFixture.Key key, String origin, boolean modern) throws Exception {
        var request = modern
                ? McpFixture.modern(key, "tools/list", Map.of())
                : MockMvcRequestBuilders.post("/mcp")
                        .header("Authorization", key.bearer())
                        .contentType("application/json")
                        .accept("application/json", "text/event-stream")
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
        return mvc.perform(request.header("Origin", origin).header("Host", "localhost"))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private McpFixture.Key key(List<String> tools) {
        return McpFixture.mintKey(
                users,
                roles,
                rolePermissions,
                userRoles,
                tokens,
                Grant.ScopeType.GLOBAL,
                null,
                Set.of(Permissions.CLUSTER_READ),
                tools);
    }

    private static List<String> names(JsonNode result) {
        List<String> names = new ArrayList<>();
        result.path("tools").forEach(t -> names.add(t.path("name").asString()));
        return names;
    }

    private List<AuditEventEntity> toolCalls(String tool) {
        return auditEvents.findAll().stream()
                .filter(e -> McpGate.AUDIT_ACTION.equals(e.getAction()) && tool.equals(e.getTargetName()))
                .toList();
    }
}
