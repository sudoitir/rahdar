package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptorParser;
import io.github.sudoitir.rahdar.kernel.plugin.internal.runtime.PluginRuntime;
import io.github.sudoitir.rahdar.kernel.plugin.internal.runtime.PluginRuntimeFactory;
import io.github.sudoitir.rahdar.kernel.plugin.internal.runtime.PluginRuntimeRegistry;
import io.github.sudoitir.rahdar.kernel.plugin.support.PluginJarBuilder;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.WebApplicationContext;

/** A plugin jar that adds a kind of cluster, and a real HTTP service of that kind. */
abstract class PluginClusterTestBase extends PostgresIntegrationTest {

    static final Duration SOON = Duration.ofSeconds(20);

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    PluginRuntimeFactory runtimeFactory;

    @Autowired
    PluginRuntimeRegistry registry;

    @Autowired
    PluginDescriptorParser descriptorParser;

    @Autowired
    PluginClusterOwnership ownership;

    @Autowired
    ReplicaRegistry replicas;

    @Autowired
    SecretVault vault;

    @Autowired
    JdbcTemplate jdbc;

    final List<PluginRuntime> runtimes = new ArrayList<>();
    String id;
    UUID clusterId;
    HttpServer service;
    final AtomicInteger asked = new AtomicInteger();
    volatile String accepted = "right";
    volatile CountDownLatch hold = new CountDownLatch(0);

    @BeforeEach
    void setUp() throws IOException {
        id = "acme-svc-" + Math.abs(new SecureRandom().nextInt());
        service = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        service.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        service.createContext("/version", exchange -> {
            try (exchange) {
                String who = exchange.getRequestHeaders().getFirst("Authorization");
                asked.incrementAndGet();
                hold.await();
                boolean known = basic("rahdar:" + accepted).equals(who);
                byte[] body = (known ? "4.2" : "no").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(known ? 200 : 401, body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        });
        service.start();
        clusterId = register("right");
    }

    @AfterEach
    void tearDown() {
        runtimes.reversed().forEach(PluginRuntime::close);
        registry.remove(id);
        // One by one, as a poller that takes several over may otherwise lock them in another order.
        jdbc.queryForList("SELECT id FROM plugin_cluster WHERE plugin_id = ?", UUID.class, id)
                .forEach(made -> jdbc.update("DELETE FROM plugin_cluster WHERE id = ?", made));
        jdbc.update("DELETE FROM plugin_cluster_check_window");
        service.stop(0);
        System.getProperties().stringPropertyNames().stream()
                .filter(name -> name.startsWith(id))
                .forEach(System::clearProperty);
    }

    static String basic(String account) {
        return "Basic " + Base64.getEncoder().encodeToString(account.getBytes(StandardCharsets.UTF_8));
    }

    UUID register(String password) {
        UUID made = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO plugin_cluster (id, config_version, name, plugin_id, kind, kind_label, auth_type, config, sealed)"
                        + " VALUES (?, 1, ?, ?, ?, 'Service', 'basic', ?::jsonb, ?)",
                made,
                "billing-" + made,
                id,
                id + ":service",
                "{\"address\":\"http://127.0.0.1:%d\",\"auth.username\":\"rahdar\"}"
                        .formatted(service.getAddress().getPort()),
                sealed(made, password));
        return made;
    }

    byte[] sealed(UUID cluster, String password) {
        return vault.seal(
                SecretVault.aad(cluster, PluginClusterStore.SEALED_AS), "{\"auth.password\":\"" + password + "\"}");
    }

    Map<String, Object> state() {
        return jdbc.queryForList("SELECT * FROM plugin_cluster_state WHERE cluster_id = ?", clusterId).stream()
                .findFirst()
                .orElse(Map.of());
    }

    void close(PluginRuntime runtime) {
        runtime.close();
        assertThat(runtime.stuck()).isFalse();
        runtimes.remove(runtime);
    }

    /** Through a bean of the plugin, which calls with {@code PluginClusters}. */
    String ask(PluginRuntime runtime) throws Exception {
        Callable<?> reader = (Callable<?>) runtime.handle().applicationContext().getBean("reader");
        return (String) runtime.runInPlugin(reader);
    }

    PluginRuntime activate(String version, boolean served, String beforeStatus) throws Exception {
        Path jar = jar(version, served, beforeStatus);
        PluginDescriptor descriptor;
        try (JarFile file = new JarFile(jar.toFile())) {
            descriptor = descriptorParser.parse(file.getInputStream(file.getEntry("META-INF/rahdar/plugin.json"))
                    .readAllBytes());
        }
        PluginRuntime runtime = runtimeFactory.activate(descriptor, jar, webContext.getServletContext());
        runtimes.add(runtime);
        registry.set(id, new PluginRuntimeRegistry.Active(runtime));
        ownership.tick();
        return runtime;
    }

    Path jar(String version, boolean served, String beforeStatus) throws Exception {
        PluginJarBuilder jar = new PluginJarBuilder(id)
                .removeDescriptorField("contract")
                .descriptorField("schemaVersion", 2)
                .descriptorField("api", 1)
                .descriptorField("version", version)
                .descriptorField("basePackage", "com.acme.svc")
                .descriptorField("configuration", "com.acme.svc.PluginConfig")
                .descriptorField(
                        "clusterKinds",
                        List.of(Map.of(
                                "id",
                                id + ":service",
                                "label",
                                "Service",
                                "labelPlural",
                                "Services",
                                "pollSeconds",
                                1,
                                "auth",
                                List.of("basic"),
                                "fields",
                                List.of(
                                        Map.of(
                                                "name", "address",
                                                "label", "Address",
                                                "type", "url",
                                                "required", true),
                                        Map.of(
                                                "name", "greeting",
                                                "label", "Greeting",
                                                "type", "text",
                                                "default", "hello")))))
                .changelog("""
                        <?xml version="1.0" encoding="UTF-8"?>
                        <databaseChangeLog
                                xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
                                xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                                xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
                                    http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-latest.xsd">
                        </databaseChangeLog>
                        """)
                .source("com.acme.svc.PluginConfig", """
                        package com.acme.svc;
                        import org.springframework.context.annotation.ComponentScan;
                        import org.springframework.context.annotation.Configuration;
                        @Configuration
                        @ComponentScan(basePackages = "com.acme.svc")
                        public class PluginConfig {}
                        """)
                .source("com.acme.svc.Client", """
                        package com.acme.svc;
                        import io.github.sudoitir.rahdar.platform.outbound.OutboundHttp;
                        public record Client(OutboundHttp http) {
                            String version() {
                                return http.send(OutboundHttp.Request.get("/version")).requireSuccessful().text();
                            }
                        }
                        """)
                .source("com.acme.svc.Reader", """
                        package com.acme.svc;
                        import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusters;
                        import java.util.concurrent.Callable;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class Reader implements Callable<String> {
                            private final PluginClusters clusters;
                            Reader(PluginClusters clusters) { this.clusters = clusters; }
                            public String call() throws Exception {
                                return clusters.call(clusters.all().getFirst().id(), Client.class, Client::version);
                            }
                        }
                        """);
        if (served) {
            jar.source("com.acme.svc.Service", """
                    package com.acme.svc;
                    import io.github.sudoitir.rahdar.platform.pluginclusters.*;
                    import org.springframework.stereotype.Component;
                    @Component
                    public class Service implements PluginClusterKind<Client> {
                        public String kind() { return "%1$s:service"; }
                        public Client open(ClusterAccess access) { count("opened"); return new Client(access.http("address")); }
                        public void close(Client client) { count("closed"); }
                        public ClusterStatus status(Client client, ClusterAccess access) {
                            if (access.clusterId() != null) { %2$s }
                            return ClusterStatus.ok(client.version()).with("Greeting", access.config().text("greeting"));
                        }
                        private static synchronized void count(String what) {
                            String key = "%1$s." + what;
                            System.setProperty(key, String.valueOf(Integer.getInteger(key, 0) + 1));
                        }
                    }
                    """.formatted(id, beforeStatus));
        }
        return jar.build();
    }
}
