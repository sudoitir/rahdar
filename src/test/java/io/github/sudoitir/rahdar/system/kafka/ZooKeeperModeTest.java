package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Rahdar holds no ZooKeeper connection: no dependency, no client in its sources and no field to register one. A
 * ZooKeeper-mode cluster is reached through its brokers, and a test that starts one may only reach it that way
 * (ADR-0267).
 */
class ZooKeeperModeTest {

    @Test
    void theBuildDeclaresNoZooKeeperDependency() throws IOException {
        String pom = Files.readString(Path.of("pom.xml"));

        assertThat(pom)
                .doesNotContainIgnoringCase("<artifactId>zookeeper")
                .doesNotContainIgnoringCase("<artifactId>curator")
                .doesNotContainIgnoringCase("org.apache.zookeeper");
    }

    @Test
    void noSourceImportsAZooKeeperOrCuratorClient() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src"))) {
            assertThat(files.filter(f -> f.toString().endsWith(".java"))
                            .filter(f -> !f.getFileName().toString().equals("ZooKeeperModeTest.java"))
                            .filter(ZooKeeperModeTest::importsAZooKeeperClient))
                    .isEmpty();
        }
    }

    @Test
    void registeringAKafkaClusterTakesNoZooKeeperAddress() {
        assertThat(Arrays.stream(KafkaConnection.class.getRecordComponents()))
                .noneMatch(component ->
                        component.getName().toLowerCase(Locale.ROOT).contains("zookeeper"));
    }

    private static boolean importsAZooKeeperClient(Path file) {
        try {
            return Files.readAllLines(file).stream()
                    .anyMatch(line -> line.startsWith("import org.apache.zookeeper")
                            || line.startsWith("import org.apache.curator"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
