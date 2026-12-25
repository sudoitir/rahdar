package io.github.sudoitir.rahdar.kernel.plugin.internal.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.plugin.Contract;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import io.github.sudoitir.rahdar.kernel.plugin.internal.persistence.PluginArtifactRepository;
import io.github.sudoitir.rahdar.kernel.plugin.internal.persistence.PluginInstallEntity;
import io.github.sudoitir.rahdar.kernel.plugin.internal.persistence.PluginInstallRepository;
import io.github.sudoitir.rahdar.kernel.plugin.internal.store.PluginStore;
import io.github.sudoitir.rahdar.kernel.plugin.support.PluginJarBuilder;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * design.md §5's "Rahdar upgraded outside {@code since..until}": at boot, an {@code active} row
 * whose stored descriptor no longer matches the running Rahdar version becomes {@code
 * incompatible} rather than being started (task 6.8). Its own {@code @TestPropertySource} pins
 * {@code rahdar.plugins.rahdar-version-override} to a version older than every fixture
 * plugin's {@code rahdar.since} — a separate Spring context from {@link PluginHostIntegrationTest}'s, because
 * the override is read once into the singleton {@code RahdarVersion} bean at context start.
 */
@TestPropertySource(properties = "rahdar.plugins.rahdar-version-override=2020.01.0")
class PluginHostIncompatibleIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    PluginHost host;

    @Autowired
    PluginStore store;

    @Autowired
    PluginInstallRepository installs;

    @Autowired
    PluginArtifactRepository artifacts;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    private String seededId;
    private String seededSha;

    @AfterEach
    void cleanUp() {
        if (seededId != null) {
            installs.deleteById(seededId);
        }
        if (seededSha != null) {
            artifacts.deleteById(seededSha);
        }
        cleanUpSeeded();
    }

    @Test
    void activeRowOutsideTheOverriddenRahdarVersionBecomesIncompatibleAtBoot() throws Exception {
        String id = "acme-incompatible-" + Long.toString(System.nanoTime(), 36);
        seededId = id;
        // PluginJarBuilder.defaultDescriptor's rahdar.since (2026.01.0) is newer than this
        // context's overridden running version (2020.01.0) — the running Rahdar is too old.
        String descriptorJson = json.writeValueAsString(PluginJarBuilder.defaultDescriptor(id));
        seededSha = store.put(("not-a-real-jar-" + id).getBytes());
        PluginInstallEntity entity = new PluginInstallEntity(id, "1.0.0", "Acme", seededSha, "tester", descriptorJson);
        entity.transitionTo(PluginInstallStatus.ACTIVE);
        installs.save(entity);

        jdbc.update(
                "DELETE FROM rahdar_replica WHERE stopped_at IS NULL AND heartbeat_at < now() - interval '15 seconds'");
        host.runStartupSequence();

        assertThat(host.status(id)).get().satisfies(s -> {
            assertThat(s.status()).isEqualTo(PluginInstallStatus.INCOMPATIBLE);
            assertThat(s.failure()).contains("2026.01.0");
        });
    }

    /** The row is shared: a replica of the release before still runs the plugin, and must go on. */
    @Test
    void besideAnotherReleaseTheRefusalStaysHereUntilThatReleaseIsGone() {
        String id = seed(row -> row.transitionTo(PluginInstallStatus.ACTIVE), true);
        UUID older = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, id)"
                        + " VALUES (now(), now() + interval '1 hour', 'old', '2019.01.0', 'ready', ?)",
                older);
        try {
            boot();
            assertThat(installs.findById(id)).get().satisfies(row -> {
                assertThat(row.status()).isEqualTo(PluginInstallStatus.ACTIVE);
                assertThat(row.getFailure()).isNull();
            });
            assertThat(host.status(id))
                    .get()
                    .satisfies(s -> assertThat(s.failure()).contains("2026.01.0"));
            host.reconcileRuntimes();
            assertThat(installs.findById(id))
                    .get()
                    .satisfies(row -> assertThat(row.status()).isEqualTo(PluginInstallStatus.ACTIVE));
        } finally {
            jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", older);
        }
        host.reconcileRuntimes();
        assertThat(installs.findById(id))
                .get()
                .satisfies(row -> assertThat(row.status()).isEqualTo(PluginInstallStatus.INCOMPATIBLE));
    }

    /** A plugin that waited for this very restart is judged too, and not left saying "restart". */
    @Test
    void aRefusedRowThatWaitedForARestartGetsItsVerdictToo() {
        String id = seed(row -> row.needsRestart("Restart to finish."), true);
        UUID older = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, id)"
                        + " VALUES (now(), now() + interval '1 hour', 'old', '2019.01.0', 'ready', ?)",
                older);
        try {
            boot();
            assertThat(installs.findById(id).orElseThrow().status()).isEqualTo(PluginInstallStatus.NEEDS_RESTART);
        } finally {
            jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", older);
        }
        host.reconcileRuntimes();
        assertThat(installs.findById(id).orElseThrow().status()).isEqualTo(PluginInstallStatus.INCOMPATIBLE);
    }

    /** An older release fails a manifest it cannot read; the release that can read it takes the plugin up again. */
    @Test
    void aRowThatFailedOnlyBecauseItCouldNotBeReadIsJudgedAgain() {
        String readable = seed(row -> row.fail("Stored descriptor unreadable: unknown field"), false);
        String other = seed(row -> row.fail("Its bean could not be created"), false);
        boot();
        assertThat(installs.findById(readable))
                .get()
                .satisfies(row -> assertThat(row.getFailure()).doesNotContain("Stored descriptor unreadable"));
        assertThat(installs.findById(other))
                .get()
                .satisfies(row -> assertThat(row.getFailure()).isEqualTo("Its bean could not be created"));
    }

    @Test
    void aRowBuiltForAnApiThisReleaseLacksBecomesIncompatible() {
        String id = seed(row -> row.transitionTo(PluginInstallStatus.ACTIVE), false, Map.of("contract", 3));
        boot();
        assertThat(installs.findById(id)).get().satisfies(row -> {
            assertThat(row.status()).isEqualTo(PluginInstallStatus.INCOMPATIBLE);
            assertThat(row.getFailure()).contains("contract 3");
        });
    }

    /** An older release would fail the manifest for every replica, so it is not even stored beside one. */
    @Test
    void aSecondManifestWaitsForTheLastOlderReplica() throws Exception {
        String id = "acme-incompatible-" + Long.toString(System.nanoTime(), 36);
        Path jar = new PluginJarBuilder(id)
                .descriptorField("schemaVersion", 2)
                .removeDescriptorField("contract")
                .descriptorField("api", Contract.API)
                .descriptorField("rahdar", Map.of("since", "2019.01.0"))
                .build();
        UUID older = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, id)"
                        + " VALUES (now(), now() + interval '1 hour', 'old-host', '2019.01.0', 'ready', ?)",
                older);
        try {
            assertThatThrownBy(() -> host.inspect(jar, "tester"))
                    .isInstanceOfSatisfying(
                            PluginRefusedException.class,
                            e -> assertThat(e.violations()).singleElement().satisfies(v -> {
                                assertThat(v.code()).isEqualTo("replicas-too-old");
                                assertThat(v.message()).contains("old-host");
                            }));
        } finally {
            jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", older);
        }
        host.forgetUpload(host.inspect(jar, "tester").sha256());
    }

    private void boot() {
        jdbc.update(
                "DELETE FROM rahdar_replica WHERE stopped_at IS NULL AND heartbeat_at < now() - interval '15 seconds'");
        host.runStartupSequence();
    }

    private final List<String> seeded = new ArrayList<>();

    private String seed(Consumer<PluginInstallEntity> state, boolean tooNew) {
        return seed(state, tooNew, Map.of());
    }

    private String seed(Consumer<PluginInstallEntity> state, boolean tooNew, Map<String, Object> changes) {
        String id = "acme-incompatible-" + Long.toString(System.nanoTime(), 36);
        var descriptor = PluginJarBuilder.defaultDescriptor(id);
        if (!tooNew) {
            descriptor.put("rahdar", Map.of("since", "2019.01.0"));
        }
        descriptor.putAll(changes);
        String sha = store.put(("not-a-real-jar-" + id).getBytes());
        PluginInstallEntity entity =
                new PluginInstallEntity(id, "1.0.0", "Acme", sha, "tester", json.writeValueAsString(descriptor));
        state.accept(entity);
        installs.save(entity);
        seeded.add(id);
        return id;
    }

    private void cleanUpSeeded() {
        seeded.forEach(id -> {
            String sha = installs.findById(id).orElseThrow().getSha256();
            installs.deleteById(id);
            artifacts.deleteById(sha);
        });
    }
}
