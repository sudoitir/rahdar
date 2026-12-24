package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.ArtemisIntegrationTest;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The clusters file against a real broker: registered once, changed with the file, and kept when its entry goes. */
@ExtendWith(AdminAuthenticationExtension.class)
class DeclaredClustersRealBrokerTest extends PostgresIntegrationTest {

    @TempDir
    static Path dir;

    @DynamicPropertySource
    static void file(DynamicPropertyRegistry registry) {
        registry.add("rahdar.clusters.file", () -> dir.resolve("clusters.yaml").toString());
    }

    @Autowired
    DeclaredClusters declared;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    EnvironmentRepository environments;

    @Autowired
    EnvironmentService environmentService;

    @Autowired
    JdbcClient jdbc;

    private final String name = "declared-" + UUID.randomUUID().toString().substring(0, 8);

    @BeforeEach
    void theSecret() throws IOException {
        Files.writeString(dir.resolve("password"), ArtemisIntegrationTest.BROKER_PASSWORD);
    }

    @AfterEach
    void removeTheCluster() throws IOException {
        declare("clusters: []");
        clusters.deleteAll(mine());
        environments.findByName(name + "-env").ifPresent(environments::delete);
    }

    private void declare(String text) throws IOException {
        Files.writeString(dir.resolve("clusters.yaml"), text);
        run();
    }

    /** As the job runs it: nobody is signed in. */
    private void run() {
        SecurityContext signedIn = SecurityContextHolder.getContext();
        SecurityContextHolder.clearContext();
        try {
            declared.apply();
        } finally {
            SecurityContextHolder.setContext(signedIn);
        }
    }

    private String entry(String description) {
        return """
                clusters:
                  - name: %s
                    system: artemis
                    description: %s
                    environment: %s-env
                    connection:
                      seedUrls: ["%s"]
                      credentials:
                        username: %s
                        password: ${file:%s}
                """.formatted(
                        name,
                        description,
                        name,
                        ArtemisIntegrationTest.jolokiaUrl(),
                        ArtemisIntegrationTest.BROKER_USER,
                        dir.resolve("password"));
    }

    private List<ClusterEntity> mine() {
        return clusters.findAll().stream().filter(c -> c.getName().equals(name)).toList();
    }

    private List<String> audited(UUID clusterId) {
        return jdbc.sql("SELECT action FROM audit_event WHERE cluster_id = ? AND username = 'system' ORDER BY id")
                .param(clusterId)
                .query(String.class)
                .list();
    }

    @Test
    void registersTheClusterOnceAndAppliesAChange() throws IOException {
        declare(entry("first"));

        ClusterEntity cluster = mine().getFirst();
        UUID environment = environments.findByName(name + "-env").orElseThrow().getId();
        assertThat(cluster.getEnvironmentId()).isEqualTo(environment);
        assertThat(service.get(cluster.getId()).connection().declared()).isTrue();

        run();
        assertThat(audited(cluster.getId())).containsExactly("REGISTER_CLUSTER");

        declare(entry("second"));
        assertThat(mine()).singleElement().satisfies(changed -> {
            assertThat(changed.getId()).isEqualTo(cluster.getId());
            assertThat(changed.getDescription()).isEqualTo("second");
        });
        assertThat(audited(cluster.getId())).containsExactly("REGISTER_CLUSTER", "UPDATE_CLUSTER_CONNECTION");
    }

    @Test
    void leavesTheClusterToTheFileUntilItsEntryIsGone() throws IOException {
        declare(entry("first"));
        UUID id = mine().getFirst().getId();
        UpdateClusterRequest edit = new UpdateClusterRequest(name, "by hand", null, null);

        assertThatThrownBy(() -> service.updateConnection(id, edit)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(ConflictException.class);

        declare("clusters: []");
        assertThat(mine()).hasSize(1);
        assertThat(service.updateConnection(id, edit).description()).isEqualTo("by hand");

        // Back in the file, the cluster is taken over and not registered again.
        declare(entry("first"));
        assertThat(mine()).singleElement().satisfies(c -> {
            assertThat(c.getId()).isEqualTo(id);
            assertThat(c.getDescription()).isEqualTo("first");
        });
    }

    @Test
    void keepsAConnectionThatWorksWhenTheNewPasswordDoesNot() throws IOException {
        declare(entry("first"));
        UUID id = mine().getFirst().getId();
        Files.writeString(dir.resolve("password"), "wrong");

        run();
        assertThat(audited(id)).containsExactly("REGISTER_CLUSTER");

        // The entry has not been applied, so the right password is tried at once and changes nothing else.
        Files.writeString(dir.resolve("password"), ArtemisIntegrationTest.BROKER_PASSWORD);
        run();
        assertThat(service.get(id).connection().managementUsername()).isEqualTo(ArtemisIntegrationTest.BROKER_USER);
    }

    @Test
    void keepsTheEnvironmentTheFileGives() throws IOException {
        declare(entry("first"));
        UUID id = mine().getFirst().getId();

        assertThatThrownBy(() -> environmentService.assignCluster(id, null)).isInstanceOf(ConflictException.class);

        environments.delete(environments.findByName(name + "-env").orElseThrow());
        run();
        assertThat(mine().getFirst().getEnvironmentId())
                .isEqualTo(environments.findByName(name + "-env").orElseThrow().getId());
    }

    @Test
    void appliesAnEntryAgainWhenItsDigestCannotBeRead() throws IOException {
        declare(entry("first"));
        UUID id = mine().getFirst().getId();
        jdbc.sql(
                        "UPDATE declared_cluster SET sealed = overlay(sealed placing '\\x00'::bytea from octet_length(sealed) - 1)"
                                + " WHERE cluster_id = ?")
                .param(id)
                .update();

        run();
        assertThat(audited(id)).containsExactly("REGISTER_CLUSTER", "UPDATE_CLUSTER_CONNECTION");
    }

    @Test
    void appliesNothingFromAFileThatCannotBeRead() throws IOException {
        declare(entry("first"));
        UUID id = mine().getFirst().getId();

        declare("clusters: [");

        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(ConflictException.class);
    }
}
