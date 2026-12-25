package io.github.sudoitir.rahdar.kernel.plugin.internal.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.feature.apitokens.ApiTokenService;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import io.github.sudoitir.rahdar.kernel.plugin.internal.runtime.PluginRuntimeRegistry;
import io.github.sudoitir.rahdar.kernel.plugin.internal.store.PluginStore;
import io.github.sudoitir.rahdar.kernel.plugin.support.PluginJarBuilder;
import io.github.sudoitir.rahdar.kernel.plugin.support.TrustedTestKey;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RolePermissionRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.support.McpFixture;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.lang.management.ManagementFactory;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.management.ObjectName;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * A plugin that did real work unloads completely (design.md §2, ADR-0104): its API answered JSON
 * built from its own types behind a {@code @PreAuthorize} reading a parameter, its assistant tool
 * was listed and called with typed input and output, and it contributed a job and a setting.
 * Every JVM-wide cache that was found holding such a plugin — Spring Security's annotation
 * scanners, Spring AI's JSON mapper and MCP schema caches, Spring's {@code @Bean} metadata — is
 * covered here; without the eviction, this test fails with a heap dump in {@code target/}.
 */
class PluginUnloadIntegrationTest extends PostgresIntegrationTest {

    private static final String ID = "acme-unload";
    private static final String PKG = "com.acme.unload";

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    PluginHost host;

    @Autowired
    PluginStore store;

    @Autowired
    PluginRuntimeRegistry registry;

    @Autowired
    JdbcTemplate jdbc;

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

    @BeforeEach
    void trustThePublisher() {
        TrustedTestKey.trust(jdbc);
    }

    @AfterEach
    void cleanUp() {
        registry.remove(ID);
        jdbc.update("DELETE FROM plugin_cluster WHERE plugin_id = ?", ID);
        jdbc.update("DELETE FROM plugin_install WHERE id = ?", ID);
    }

    private PluginJarBuilder plugin() {
        return new PluginJarBuilder(ID)
                .descriptorField("basePackage", PKG)
                .descriptorField("configuration", PKG + ".Config")
                .descriptorField("permissions", List.of(Map.of("action", ID + ":read", "scope", "global")))
                .descriptorField("settingKeys", List.of(ID + ".limit"))
                .descriptorField(
                        "mcpTools",
                        List.of(Map.of(
                                "name", "acme_unload_list",
                                "posture", "read",
                                "scope", "global",
                                "permission", ID + ":read",
                                "description", "Lists.")))
                .source(PKG + ".Config", """
                        package com.acme.unload;
                        import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
                        import java.time.Duration;
                        import org.springframework.context.annotation.*;
                        @Configuration
                        @ComponentScan(basePackageClasses = Config.class)
                        public class Config {
                            @Bean
                            ScheduledJob tick() {
                                return ScheduledJob.fixedDelay("acme-unload-tick", "acme-unload", ScheduledJob.Scope.INSTANCE, () -> Duration.ofHours(1), () -> {});
                            }
                        }
                        """)
                .removeDescriptorField("contract")
                .descriptorField("schemaVersion", 2)
                .descriptorField("api", 1)
                .descriptorField(
                        "clusterKinds",
                        List.of(Map.of("id", ID + ":box", "label", "Box", "labelPlural", "Boxes", "pollSeconds", 10)))
                .source(PKG + ".Boxes", """
                        package com.acme.unload;
                        import io.github.sudoitir.rahdar.platform.pluginclusters.*;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class Boxes implements PluginClusterKind<Boxes.Client> {
                            public record Client(Thread watcher) {}
                            public String kind() { return "acme-unload:box"; }
                            public Client open(ClusterAccess access) {
                                Thread watcher = access.threads("watch").newThread(() -> {
                                    try { Thread.sleep(600_000); } catch (InterruptedException e) { /* the end */ }
                                });
                                watcher.start();
                                return new Client(watcher);
                            }
                            public void close(Client client) {}
                            public ClusterStatus status(Client client, ClusterAccess access) { return ClusterStatus.ok("1"); }
                        }
                        """)
                .source(PKG + ".Item", """
                        package com.acme.unload;
                        public record Item(String name, java.util.List<String> tags) {}
                        """)
                .source(PKG + ".Api", """
                        package com.acme.unload;
                        import java.util.List;
                        import java.util.UUID;
                        import org.springframework.security.access.prepost.PreAuthorize;
                        import org.springframework.web.bind.annotation.*;
                        @RestController
                        @RequestMapping("/api/v1/clusters/{clusterId}/p/acme-unload")
                        public class Api {
                            @GetMapping("/items/{name}")
                            @PreAuthorize("@perm.can(#clusterId, 'acme-unload:read') && #name != 'nope'")
                            public List<Item> items(@PathVariable UUID clusterId, @PathVariable String name) {
                                return List.of(new Item(name, List.of("a")));
                            }
                        }
                        """)
                .source(PKG + ".Tools", """
                        package com.acme.unload;
                        import java.util.List;
                        import org.springframework.ai.mcp.annotation.McpTool;
                        import org.springframework.ai.mcp.annotation.McpToolParam;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class Tools {
                            @McpTool(name = "acme_unload_list", description = "Lists.", annotations = @McpTool.McpAnnotations(readOnlyHint = true))
                            public List<Item> list(@McpToolParam(required = true, description = "A name") String name) {
                                return List.of(new Item(name, List.of("b")));
                            }
                        }
                        """)
                .source(PKG + ".Purge", """
                        package com.acme.unload;
                        import io.github.sudoitir.rahdar.kernel.gate.*;
                        import java.util.List;
                        import java.util.Set;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class Purge implements GatedOperation<Purge.Params> {
                            public record Params(String name, String seen) {}
                            public String type() { return "acme-unload:purge"; }
                            public int version() { return 1; }
                            public Class<Params> paramsType() { return Params.class; }
                            public Set<Trait> traits(Params p) { return Set.of(); }
                            public ExecutionMode mode() { return ExecutionMode.ON_APPROVAL; }
                            public OperationScope scope(Params p) { return OperationScope.GLOBAL; }
                            public String summary(Params p) { return "Purge " + p.name(); }
                            public List<DisplayRow> display(Params p) { return List.of(); }
                            public Set<String> redactedPaths() { return Set.of(); }
                            public Effect estimate(Params p) { return new Effect(1, "items", "e", null); }
                            public void replay(Params p) {}
                        }
                        """)
                .source(PKG + ".PublishedPurge", """
                        package com.acme.unload;
                        import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class PublishedPurge implements PublishedOperation<PublishedPurge.Input, Purge.Params> {
                            public record Input(String name) {}
                            public Class<Purge.Params> paramsType() { return Purge.Params.class; }
                            public Class<Input> inputType() { return Input.class; }
                            public String description() { return "Purges."; }
                            public Purge.Params resolve(Input input) { return new Purge.Params(input.name(), "now"); }
                        }
                        """)
                .source(PKG + ".Settings", """
                        package com.acme.unload;
                        import io.github.sudoitir.rahdar.kernel.settings.*;
                        import java.util.List;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class Settings implements SettingsContribution {
                            public String featureId() { return "acme-unload"; }
                            public List<SettingDef> settings() {
                                return List.of(new SettingDef("acme-unload.limit", "plugins", "Limit", "hint",
                                        SettingDef.Kind.INT, () -> "5", null));
                            }
                        }
                        """);
    }

    @Test
    void aPluginThatDidRealWorkIsCollectedAfterItIsUninstalled() throws Exception {
        WeakReference<ClassLoader> loader = installExerciseAndUninstall();
        try {
            await().atMost(Duration.ofSeconds(5))
                    .pollInterval(Duration.ofMillis(200))
                    .until(() -> {
                        System.gc();
                        return loader.get() == null;
                    });
        } catch (ConditionTimeoutException _) {
            ManagementFactory.getPlatformMBeanServer()
                    .invoke(
                            new ObjectName("com.sun.management:type=HotSpotDiagnostic"),
                            "dumpHeap",
                            new Object[] {"target/plugin-unload.hprof", true},
                            new String[] {"java.lang.String", "boolean"});
        }
        assertThat(loader.get())
                .as("the unloaded plugin's classes are still reachable; heap dump in target/plugin-unload.hprof")
                .isNull();
    }

    /** Its own frame, so no local variable of it is still on the stack while the test waits for collection. */
    private WeakReference<ClassLoader> installExerciseAndUninstall() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        var key = McpFixture.mintKey(
                users, roles, rolePermissions, userRoles, tokens, Grant.ScopeType.GLOBAL, null, Set.of("*"));
        String sha = store.put(Files.readAllBytes(plugin().build()));
        host.activate(sha, "test", false);
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> host.status(ID)
                        .filter(x -> x.status() == PluginInstallStatus.ACTIVE)
                        .isPresent());
        var active = (PluginRuntimeRegistry.Active) registry.get(ID).orElseThrow();
        WeakReference<ClassLoader> loader = new WeakReference<>(active.runtime().classLoader());

        // Looked at once, so a client with a thread of its own is open.
        jdbc.update("INSERT INTO plugin_cluster (config_version, name, plugin_id, kind, kind_label, auth_type, config)"
                + " VALUES (1, 'box', 'acme-unload', 'acme-unload:box', 'Box', 'none', '{}')");
        await().atMost(Duration.ofSeconds(30))
                .until(() -> jdbc.queryForObject(
                                "SELECT count(*) FROM plugin_cluster_state s JOIN plugin_cluster c ON c.id = s.cluster_id"
                                        + " WHERE c.plugin_id = 'acme-unload' AND s.health = 'OK'",
                                Integer.class)
                        == 1);

        String cluster = UUID.randomUUID().toString();
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/v1/clusters/{c}/p/acme-unload/items/n{i}", cluster, i)
                            .header("Authorization", key.bearer()))
                    .andExpect(status().isOk());
        }
        McpFixture.rpc(mvc, key, "tools/list", null);
        assertThat(McpFixture.callTool(mvc, key, "acme_unload_list", Map.of("name", "x"))
                        .toString())
                .contains("\"isError\":false")
                .contains("tags");

        String byType = "/api/v1/operations/types/acme-unload:purge/";
        String plan = mvc.perform(post(byType + "preview")
                        .header("Authorization", key.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":{\"name\":\"x\"}}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        mvc.perform(post(byType + "run")
                        .header("Authorization", key.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":{\"name\":\"x\"},\"etag\":\"%s\"}"
                                .formatted(JsonPath.<String>read(plan, "$.etag"))))
                .andExpect(status().isOk());

        host.uninstall(ID, false, "test");
        mvc.perform(get("/api/v1/operations/types").header("Authorization", key.bearer()))
                .andExpect(content().string(not(containsString("acme-unload"))));
        return loader;
    }
}
