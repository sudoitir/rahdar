package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.platform.clusters.ClusterFile.Entry;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** What the clusters file may say, and that a mistake in it names the place and never a value. */
class ClusterFileTest {

    private static final ValidatorFactory VALIDATION = Validation.buildDefaultValidatorFactory();

    @TempDir
    Path dir;

    private final ClusterFile file = new ClusterFile(JsonMapper.builder().build(), VALIDATION.getValidator());

    @AfterAll
    static void close() {
        VALIDATION.close();
    }

    private Path write(String text) throws IOException {
        return Files.writeString(dir.resolve("clusters.yaml"), text);
    }

    private Entry only(String text) throws IOException {
        return file.read(write(text)).getFirst();
    }

    private String kafka(String secret) {
        return """
                clusters:
                  - name: eu-west-kafka
                    system: kafka
                    environment: Production
                    connection:
                      bootstrapServers: ["kafka-1.example.com:9093"]
                      securityProtocol: SASL_SSL
                      saslMechanism: SCRAM-SHA-512
                      credentials:
                        username: rahdar
                        password: %s
                """.formatted(secret);
    }

    @Test
    void readsAnEntryWithItsSecretFromAnotherFile() throws IOException {
        Path secret = Files.writeString(dir.resolve("password"), "first\n");

        Entry entry = only(kafka("${file:" + secret + "}"));

        assertThat(entry.problem()).isNull();
        assertThat(entry.environment()).isEqualTo("Production");
        assertThat(entry.request().name()).isEqualTo("eu-west-kafka");
        assertThat(((KafkaConnection) entry.request().connection())
                        .credentials()
                        .password())
                .isEqualTo("first");
        assertThat(entry.toString()).doesNotContain("first");
    }

    @Test
    void changesItsDigestWithTheSecretAndNotWithTheLayout() throws IOException {
        Path secret = Files.writeString(dir.resolve("password"), "first");
        String text = kafka("${file:" + secret + "}");
        String before = only(text).digest();

        assertThat(only("# a comment\n" + text).digest()).isEqualTo(before);
        Files.writeString(secret, "second");
        assertThat(only(text).digest()).isNotEqualTo(before);
    }

    @Test
    void saysWhichReferenceIsMissing() throws IOException {
        assertThat(only(kafka("${env:RAHDAR_NO_SUCH_VARIABLE}")).problem())
                .contains("connection.credentials.password", "RAHDAR_NO_SUCH_VARIABLE");
        assertThat(only(kafka("${file:/no/such/file}")).problem()).contains("/no/such/file");
    }

    @Test
    void refusesASettingItDoesNotKnowWithoutRepeatingItsValue() throws IOException {
        String text = kafka("x").replace("password: x", "passwrd: do-not-print");

        assertThat(only(text).problem()).contains("passwrd").doesNotContain("do-not-print");
    }

    @Test
    void refusesASecretThatYamlReadsAsANumber() throws IOException {
        assertThat(only(kafka("0123")).problem())
                .contains("connection.credentials.password", "quotes")
                .doesNotContain("83", "0123");
    }

    @Test
    void keepsTheOtherEntriesWhenOneIsWrong() throws IOException {
        String text = kafka("x") + """
                  - name: broken
                    system: kafka
                    connection: {}
                """;

        assertThat(file.read(write(text)))
                .satisfiesExactly(
                        good -> assertThat(good.problem()).isNull(),
                        broken -> assertThat(broken.problem()).isNotBlank());
    }

    @Test
    void refusesAFileThatIsNotAListOfNamedClusters() throws IOException {
        for (String text : new String[] {
            "",
            "clusters: 1",
            "cluster: []",
            "clusters: [{system: kafka}]",
            "clusters: [{name: a}, {name: a}]",
            "clusters: [",
            "clusters: []\nclusters: []",
            "clusters: !!java.net.URL [http://example.com]"
        }) {
            Path path = write(text);
            assertThatThrownBy(() -> file.read(path)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> file.read(dir.resolve("absent.yaml"))).isInstanceOf(IllegalArgumentException.class);
    }
}
