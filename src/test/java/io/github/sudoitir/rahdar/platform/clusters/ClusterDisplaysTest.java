package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService.ClusterUpdateParams;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqNode;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaOAuth;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.RabbitMqConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ActiveMqConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.KafkaConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.RabbitMqConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ActiveMqConnectionDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ActiveMqNodeDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterConnectionDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterConnectionView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KafkaConnectionDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.RabbitMqConnectionDetail;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A schema registry credential is shown as the fact that one was given, never as the secret. */
class ClusterDisplaysTest {

    private static final String SECRET = "user:registry-secret-value";
    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID ENV = UUID.randomUUID();

    @Test
    void aRegistrationNamesTheRegistryAndRedactsItsCredential() {
        EnvironmentService environments = mock(EnvironmentService.class);
        when(environments.labelOf(ENV)).thenReturn("prod");

        List<DisplayRow> rows = ClusterDisplays.register(
                environments,
                new RegisterClusterRequest(
                        "kafka",
                        "prod-eu",
                        null,
                        ENV,
                        false,
                        new KafkaConnection(
                                "kafka",
                                List.of("k:9092"),
                                "PLAINTEXT",
                                null,
                                null,
                                null,
                                null,
                                "confluent",
                                "https://registry.example",
                                SECRET)));
        List<DisplayRow> none = ClusterDisplays.register(
                environments,
                new RegisterClusterRequest(
                        "kafka",
                        "plain",
                        null,
                        ENV,
                        false,
                        new KafkaConnection(
                                "kafka", List.of("k:9092"), "PLAINTEXT", null, null, null, null, "none", null, null)));
        List<DisplayRow> noUrl = ClusterDisplays.register(
                environments,
                new RegisterClusterRequest(
                        "kafka",
                        "kind-only",
                        null,
                        ENV,
                        false,
                        new KafkaConnection(
                                "kafka",
                                List.of("k:9092"),
                                "PLAINTEXT",
                                null,
                                null,
                                null,
                                null,
                                "confluent",
                                null,
                                null)));

        assertThat(rows)
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(
                        tuple("Schema registry", "confluent"),
                        tuple("Schema registry URL", "https://registry.example"),
                        tuple("Schema registry credential", "(a new password)"));
        assertThat(rows).extracting(DisplayRow::to).doesNotContain(SECRET);
        assertThat(none).extracting(DisplayRow::label).doesNotContain("Schema registry");
        assertThat(noUrl)
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(tuple("Schema registry", "confluent"))
                .doesNotContain(tuple("Schema registry URL", "https://registry.example"))
                .doesNotContain(tuple("Schema registry credential", "(a new password)"));
    }

    @Test
    void anEditRedactsANewRegistryCredentialAndABlankOneIsNotANewOne() {
        ClusterEnvironmentIndex clusters = mock(ClusterEnvironmentIndex.class);
        EnvironmentService environments = mock(EnvironmentService.class);
        when(clusters.labelOf(CLUSTER)).thenReturn("prod-eu");

        List<DisplayRow> given = ClusterDisplays.update(
                stored(null, KAFKA, null, null), clusters, environments, edit("confluent", "https://r", SECRET));
        List<DisplayRow> blank = ClusterDisplays.update(
                stored(null, KAFKA, null, null), clusters, environments, edit("confluent", "https://r", "  "));

        assertThat(given)
                .as("the kind stays as it is")
                .extracting(DisplayRow::label, DisplayRow::to)
                .containsExactly(
                        tuple("Cluster", "prod-eu"),
                        tuple("Schema registry URL", "https://r"),
                        tuple("Schema registry credential", "(a new password)"));
        assertThat(given).extracting(DisplayRow::to).doesNotContain(SECRET);
        assertThat(blank).extracting(DisplayRow::label).doesNotContain("Schema registry credential");
    }

    @Test
    void aRegistrationShowsNoAddressWithWhatIsWrittenIntoItToSignIn() {
        EnvironmentService environments = mock(EnvironmentService.class);
        List<DisplayRow> kafka = ClusterDisplays.register(
                environments,
                new RegisterClusterRequest(
                        "kafka",
                        "eu",
                        null,
                        ENV,
                        false,
                        new KafkaConnection(
                                "kafka",
                                List.of("ops:hidden@k1:9092", "k2:9092"),
                                "PLAINTEXT",
                                null,
                                null,
                                null,
                                null,
                                "confluent",
                                "https://registry/v1?team=a&token=hidden",
                                null,
                                "https://ops:hid/den@connect:8083",
                                null)));
        List<DisplayRow> rabbit = ClusterDisplays.register(
                environments,
                new RegisterClusterRequest(
                        "rabbitmq",
                        "eu",
                        null,
                        ENV,
                        false,
                        new RabbitMqConnection(
                                "rabbitmq",
                                List.of("http://ops:hid@den@r:15672"),
                                List.of("amqp://ops:hidden@r:5672"),
                                null,
                                null,
                                null,
                                null)));

        assertThat(kafka)
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(
                        tuple("Bootstrap servers", "k1:9092, k2:9092"),
                        tuple("Schema registry URL", "https://registry/v1?team=a&token=[redacted]"),
                        tuple("Kafka Connect URL", "https://connect:8083"));
        assertThat(rabbit)
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(tuple("Management URLs", "http://r:15672"), tuple("AMQP endpoints", "amqp://r:5672"));
    }

    private static ClusterUpdateParams edit(String kind, String url, String credentials) {
        return new ClusterUpdateParams(
                CLUSTER,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                new KafkaConnectionUpdate("kafka", null, null, null, null, null, null, kind, url, credentials),
                null,
                null);
    }

    private static final KafkaConnectionDetail KAFKA = new KafkaConnectionDetail(
            List.of("k:9092"),
            "PLAINTEXT",
            null,
            null,
            false,
            null,
            null,
            "confluent",
            "https://old",
            true,
            "https://connect-old",
            false,
            null,
            null,
            null);

    private static ClusterConnectionView stored(
            List<String> seeds,
            KafkaConnectionDetail kafka,
            RabbitMqConnectionDetail rabbit,
            ActiveMqConnectionDetail mq) {
        return new ClusterConnectionView(
                CLUSTER,
                "prod-eu",
                null,
                new ClusterConnectionDetail(null, seeds, null, null, null, kafka, rabbit, mq, false));
    }

    private static List<DisplayRow> rows(ClusterConnectionView stored, ConnectionUpdate edit) {
        return ClusterDisplays.update(
                stored,
                mock(ClusterEnvironmentIndex.class),
                mock(EnvironmentService.class),
                new ClusterUpdateParams(CLUSTER, null, null, null, null, null, null, null, false, edit, null, null));
    }

    @Test
    void anEditShowsEveryAddressBeforeAndAfter() {
        assertThat(rows(
                        stored(null, KAFKA, null, null),
                        new KafkaConnectionUpdate(
                                "kafka",
                                List.of("other:9092"),
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                "https://new",
                                null,
                                "https://connect-new",
                                null)))
                .contains(
                        new DisplayRow("Bootstrap servers", "k:9092", "other:9092"),
                        new DisplayRow("Schema registry URL", "https://old", "https://new"),
                        new DisplayRow("Kafka Connect URL", "https://connect-old", "https://connect-new"));
        assertThat(rows(
                        stored(
                                null,
                                null,
                                new RabbitMqConnectionDetail(
                                        List.of("http://r:15672"),
                                        List.of("r:5672"),
                                        "ops",
                                        false,
                                        true,
                                        null,
                                        "/",
                                        30),
                                null),
                        new RabbitMqConnectionUpdate(
                                "rabbitmq", List.of("http://s:15672"), List.of("s:5672"), null, null, null, null)))
                .contains(
                        new DisplayRow("Management URLs", "http://r:15672", "http://s:15672"),
                        new DisplayRow("AMQP endpoints", "r:5672", "s:5672"));
        assertThat(rows(
                        stored(
                                null,
                                null,
                                null,
                                new ActiveMqConnectionDetail(
                                        List.of(new ActiveMqNodeDetail(
                                                "n1", "tcp://a:61616", "http://a:8161/api/jolokia", null)),
                                        "ops",
                                        true,
                                        null,
                                        30)),
                        new ActiveMqConnectionUpdate(
                                "activemq",
                                List.of(new ActiveMqNode("n1", "tcp://b:61616", "http://b:8161/api/jolokia", null)),
                                null,
                                null,
                                null)))
                .contains(
                        new DisplayRow("Jolokia URLs", "http://a:8161/api/jolokia", "http://b:8161/api/jolokia"),
                        new DisplayRow("OpenWire URLs", "tcp://a:61616", "tcp://b:61616"));
    }

    @Test
    void anEditShowsEachOauthExtensionItAddsChangesOrRemoves() {
        KafkaConnectionDetail before = new KafkaConnectionDetail(
                List.of("k:9092"),
                "SASL_SSL",
                "OAUTHBEARER",
                "rahdar",
                true,
                null,
                null,
                "none",
                null,
                false,
                null,
                false,
                "https://login",
                null,
                Map.of("kept", "1", "changed", "1", "removed", "1"));
        KafkaOAuth after = new KafkaOAuth(
                "https://login", "rahdar", null, null, Map.of("kept", "1", "changed", "2, added=3", "added", "3"));

        assertThat(rows(
                        stored(null, before, null, null),
                        new KafkaConnectionUpdate(
                                "kafka", null, null, null, new KafkaCredentials(null, null, null, after), null, null)))
                .filteredOn(row -> row.label().startsWith("OAuth extension"))
                .containsExactly(
                        new DisplayRow("OAuth extension added", null, "3"),
                        new DisplayRow("OAuth extension changed", "1", "2, added=3"),
                        new DisplayRow("OAuth extension removed", "1", "none"));
    }

    @Test
    void aLongHostileAddressIsReadInOnePass() {
        List<String> hostile = List.of(
                "tcp://a:1?" + "password".repeat(40_000),
                "tcp://a:1" + "?key".repeat(80_000),
                "tcp:" + "//a".repeat(100_000),
                "tcp:" + "/".repeat(300_000));

        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> hostile.forEach(address -> assertThat(ClusterDisplays.address("Data URL", null, address)
                                .to())
                        .isEqualTo(address)));
    }

    @Test
    void anAddressNeverShowsWhatIsWrittenIntoItToSignIn() {
        String hidden = "hidden";
        DisplayRow row = ClusterDisplays.address(
                "Data URL",
                "tcp://ops:" + hidden + "@a:61616?x=1",
                "tcp://ops:" + hidden + "@a:61616?x=1&trustStorePassword=" + hidden);
        DisplayRow same = ClusterDisplays.address("Data URL", "tcp://u:" + hidden + "@a:1", "tcp://a:1");

        assertThat(row.from()).isEqualTo("tcp://a:61616?x=1");
        assertThat(row.to()).startsWith("tcp://a:61616?x=1&trustStorePassword=").doesNotContain(hidden);
        assertThat(same.to()).isEqualTo(ChangedRows.NOT_SHOWN);
    }
}
