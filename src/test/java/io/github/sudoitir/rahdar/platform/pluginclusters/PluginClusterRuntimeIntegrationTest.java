package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.WebApplicationContext;

/** Clusters of a kind that a real plugin jar adds, with a real HTTP service behind them. */
class PluginClusterRuntimeIntegrationTest extends PostgresIntegrationTest {

    private static final Duration SOON = Duration.ofSeconds(20);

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

    private final List<PluginRuntime> runtimes = new ArrayList<>();
    private String id;
    private UUID clusterId;
    private HttpServer service;
    private final AtomicInteger asked = new AtomicInteger();
    private volatile String accepted = "right";
    private volatile CountDownLatch hold = new CountDownLatch(0);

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
        jdbc.update("DELETE FROM plugin_cluster WHERE id = ?", clusterId);
        service.stop(0);
        System.getProperties().stringPropertyNames().stream()
                .filter(name -> name.startsWith(id))
                .forEach(System::clearProperty);
    }

    private static String basic(String account) {
        return "Basic " + Base64.getEncoder().encodeToString(account.getBytes(StandardCharsets.UTF_8));
    }

    private UUID register(String password) {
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

    private byte[] sealed(UUID cluster, String password) {
        return vault.seal(
                SecretVault.aad(cluster, PluginClusterStore.SEALED_AS), "{\"auth.password\":\"" + password + "\"}");
    }

    private Map<String, Object> state() {
        return jdbc.queryForList("SELECT * FROM plugin_cluster_state WHERE cluster_id = ?", clusterId).stream()
                .findFirst()
                .orElse(Map.of());
    }

    private void awaitHealth(String health) {
        await().atMost(SOON).untilAsserted(() -> assertThat(state()).containsEntry("health", health));
    }

    private int count(String what) {
        return Integer.getInteger(id + "." + what, 0);
    }

    @Test
    void itIsLookedAtWithTheSignInTheOperatorChose() throws Exception {
        activate("1.0.0", true, "");
        awaitHealth("OK");

        assertThat(state()).containsEntry("version", "4.2").containsEntry("cause", null);
        assertThat(state().get("facts").toString()).contains("Greeting", "hello");
        assertThat(count("opened")).as("one client serves every look").isEqualTo(1);
    }

    @Test
    void oneThatDoesNotAnswerKeepsWhatIsKnownOfItAndSaysWhy() throws Exception {
        activate("1.0.0", true, "");
        awaitHealth("OK");
        service.stop(0);
        awaitHealth("UNREACHABLE");

        assertThat(state()).containsEntry("version", "4.2");
        assertThat(state().get("cause").toString()).doesNotContain("right").isNotBlank();
        assertThat(state().get("last_ok_at")).isNotNull();
    }

    @Test
    void aFailureOfThePluginsOwnIsNotRepeatedToTheReader() throws Exception {
        activate("1.0.0", true, "throw new IllegalStateException(\"password=hunter2\");");
        awaitHealth("UNREACHABLE");
        assertThat(state().get("cause").toString())
                .contains("IllegalStateException")
                .doesNotContain("hunter2");
    }

    @Test
    void aChangedRegistrationGetsANewClientAndTheOldOneIsClosed() throws Exception {
        activate("1.0.0", true, "");
        awaitHealth("OK");
        accepted = "newer";
        jdbc.update(
                "UPDATE plugin_cluster SET sealed = ?, revision = revision + 1 WHERE id = ?",
                sealed(clusterId, "newer"),
                clusterId);

        await().atMost(SOON).untilAsserted(() -> {
            assertThat(count("opened")).isEqualTo(2);
            assertThat(count("closed")).isEqualTo(1);
        });
        assertThat(state()).containsEntry("health", "OK");
    }

    @Test
    void aRefusedSignInIsNotTriedAgainUntilItIsCorrected() throws Exception {
        accepted = "newer";
        activate("1.0.0", true, "");
        awaitHealth("UNREACHABLE");
        assertThat(state().get("cause").toString()).contains("refused the sign-in");
        int before = asked.get();
        Thread.sleep(4000);
        assertThat(asked).as("asking on could lock the account").hasValue(before);

        jdbc.update(
                "UPDATE plugin_cluster SET sealed = ?, revision = revision + 1 WHERE id = ?",
                sealed(clusterId, "newer"),
                clusterId);
        awaitHealth("OK");
    }

    @Test
    void aLookThatIsCutOffByTurningThePluginOffSaysNothingAboutTheCluster() throws Exception {
        PluginRuntime runtime = activate("1.0.0", true, "");
        awaitHealth("OK");
        int before = asked.get();
        CountDownLatch held = new CountDownLatch(1);
        hold = held;
        await().atMost(SOON).until(() -> asked.get() > before);

        CompletableFuture<Void> closing = CompletableFuture.runAsync(runtime::close);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(replicas.having(ServedKinds.capability(id + ":service")))
                        .as("another replica may take it at once")
                        .isEmpty());
        service.stop(0);
        closing.join();
        held.countDown();

        assertThat(runtime.stuck()).isFalse();
        assertThat(state()).containsEntry("health", "OK");
        assertThat(count("closed")).isEqualTo(1);
    }

    @Test
    void thePluginsOwnCodeCallsWithTheSameClient() throws Exception {
        PluginRuntime runtime = activate("1.0.0", true, "");
        awaitHealth("OK");

        assertThat(ask(runtime)).isEqualTo("4.2");
        assertThat(count("opened")).isEqualTo(1);
    }

    @Test
    void anUpdateHandsOverAndOneThatFailsLeavesTheOldVersionServing() throws Exception {
        PluginRuntime first = activate("1.0.0", true, "");
        awaitHealth("OK");

        PluginRuntime second = activate("2.0.0", true, "");
        assertThat(ask(first))
                .as("the old version still runs, with its own classes")
                .isEqualTo("4.2");
        assertThat(ask(second)).isEqualTo("4.2");
        close(second);
        assertThat(ask(first)).isEqualTo("4.2");
        assertThat(replicas.having(ServedKinds.capability(id + ":service"))).contains(replicas.id());
        ownership.tick();
        assertThat(ownership.owns(clusterId)).isTrue();
    }

    @Test
    void nobodyLooksAfterItWhileThePluginIsOff() throws Exception {
        PluginRuntime runtime = activate("1.0.0", true, "");
        awaitHealth("OK");
        close(runtime);

        assertThat(count("closed")).isEqualTo(1);
        assertThat(replicas.having(ServedKinds.capability(id + ":service"))).isEmpty();
        ownership.tick();
        assertThat(ownership.owns(clusterId)).isFalse();
        assertThat(state()).as("being off says nothing about the cluster").containsEntry("health", "OK");
    }

    @Test
    void aDeclaredKindWithoutItsCodeRefusesActivation() {
        assertThatThrownBy(() -> activate("1.0.0", false, "")).hasStackTraceContaining(id + ":service");
    }

    private void close(PluginRuntime runtime) {
        runtime.close();
        assertThat(runtime.stuck()).isFalse();
        runtimes.remove(runtime);
    }

    /** Through a bean of the plugin, which calls with {@code PluginClusters}. */
    private String ask(PluginRuntime runtime) throws Exception {
        Callable<?> reader = (Callable<?>) runtime.handle().applicationContext().getBean("reader");
        return (String) runtime.runInPlugin(reader);
    }

    private PluginRuntime activate(String version, boolean served, String beforeStatus) throws Exception {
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

    private Path jar(String version, boolean served, String beforeStatus) throws Exception {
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
