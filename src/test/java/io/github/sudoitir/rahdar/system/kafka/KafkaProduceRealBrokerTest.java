package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.MessageService;
import io.github.sudoitir.rahdar.feature.messages.MessageService.LogStart;
import io.github.sudoitir.rahdar.feature.messages.ProduceService;
import io.github.sudoitir.rahdar.feature.messages.ProduceService.Outcome;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.MessageDetailView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceHeader;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProducePreviewView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceSide;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaSchemaBindingEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaSchemaBindingRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Produce against a real broker and a real registry (ADR-0240): a record is encoded through the value's registry
 * binding, lands at the offset the produce reports, is browsed back decoded, and the registry holds no new version
 * of the subject.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class KafkaProduceRealBrokerTest extends PostgresIntegrationTest {

    private static final String KAFKA_IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");
    private static final String REGISTRY_IMAGE = "apicurio/apicurio-registry:3.3.5";
    private static final String CCOMPAT = "/apis/ccompat/v7";
    private static final String SCHEMA =
            "{\"type\":\"record\",\"name\":\"Order\",\"fields\":[{\"name\":\"id\",\"type\":\"int\"},"
                    + "{\"name\":\"customer\",\"type\":\"string\"}]}";

    private static KafkaContainer kafka;
    private static GenericContainer<?> registry;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ProduceService produce;

    @Autowired
    MessageService messages;

    @Autowired
    KafkaSchemaBindingRepository bindings;

    private final String run = "kafka-produce-" + UUID.randomUUID().toString().substring(0, 8);
    private final HttpClient http = HttpClient.newHttpClient();
    private UUID cluster;

    @BeforeAll
    static void start() {
        kafka = new KafkaContainer(KAFKA_IMAGE);
        kafka.start();
        registry = new GenericContainer<>(REGISTRY_IMAGE)
                .withExposedPorts(8080)
                .waitingFor(Wait.forHttp(CCOMPAT + "/subjects")
                        .forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)));
        registry.start();
    }

    @AfterAll
    static void stop() {
        registry.stop();
        kafka.stop();
    }

    @AfterEach
    void removeTheCluster() {
        clusters.deleteById(cluster);
    }

    private String registryUrl() {
        return "http://" + registry.getHost() + ":" + registry.getMappedPort(8080) + CCOMPAT;
    }

    private String send(String method, String path, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(registryUrl() + path))
                .header("Content-Type", "application/vnd.schemaregistry.v1+json");
        HttpRequest built = body == null
                ? request.method(method, HttpRequest.BodyPublishers.noBody()).build()
                : request.method(method, HttpRequest.BodyPublishers.ofString(body))
                        .build();
        HttpResponse<String> response = http.send(built, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path + " " + response.body()).isBetween(200, 299);
        return response.body();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRecordIsProducedThroughTheRegistryBindingAndBrowsedBackDecodedWithNoNewSubjectVersion() throws Exception {
        cluster = ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        run,
                        null,
                        null,
                        false,
                        new KafkaConnection(
                                KafkaModule.SYSTEM,
                                List.of(kafka.getBootstrapServers()),
                                "PLAINTEXT",
                                null,
                                null,
                                null,
                                null,
                                "confluent",
                                registryUrl(),
                                null))))
                .value()
                .id();
        String topic = run + "-orders";
        ResourceId topicId = ResourceId.of("kafka.topic", topic);
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(topic, 2, (short) 1))).all().get();
        }
        send(
                "POST",
                "/subjects/" + topic + "-value/versions",
                "{\"schemaType\":\"AVRO\",\"schema\":"
                        + new tools.jackson.databind.json.JsonMapper().writeValueAsString(SCHEMA) + "}");
        String versionsBefore = send("GET", "/subjects/" + topic + "-value/versions", null);
        bindings.save(new KafkaSchemaBindingEntity(cluster, topic, "value", "avro"));

        ProduceRequest request = new ProduceRequest(
                1,
                new ProduceSide("TEXT", "order-7", null, null),
                new ProduceSide("REGISTRY", "{\"id\":7,\"customer\":\"acme\"}", null, null),
                List.of(new ProduceHeader("tenant", "eu", "TEXT")),
                null);
        ProducePreviewView preview = produce.preview(cluster, topicId, request);
        assertThat(preview.partition().rule()).isEqualTo("EXPLICIT");
        assertThat(preview.value().encoding()).isEqualTo("REGISTRY");
        assertThat(preview.value().subject()).isEqualTo(topic + "-value");
        assertThat(preview.value().schemaId()).isNotNull();

        Outcome outcome = produce.produce(
                cluster,
                topicId,
                new ProduceRequest(
                        request.partition(), request.key(), request.value(), request.headers(), preview.etag()));

        assertThat(outcome).isInstanceOf(Outcome.Written.class);
        var produced = ((Outcome.Written) outcome).produced();
        assertThat(produced.partition()).isEqualTo(1);
        assertThat(produced.offset()).isEqualTo(0L);

        MessageDetailView detail = await().pollInSameThread()
                .atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(300))
                .ignoreExceptions()
                .until(() -> messages.detailLog(cluster, topicId, 1, produced.offset()), found -> found != null);
        assertThat(detail.key()).isEqualTo("order-7");
        assertThat(detail.headers()).extracting(h -> h.name() + "=" + h.value()).containsExactly("tenant=eu");
        assertThat(detail.decoded()).isNotNull();
        assertThat(detail.decoded().decoded()).isTrue();
        assertThat(detail.decoded().subject()).isEqualTo(topic + "-value");
        assertThat(String.valueOf(detail.decoded().record())).contains("acme");

        assertThat(send("GET", "/subjects/" + topic + "-value/versions", null)).isEqualTo(versionsBefore);
        assertThat(messages.browseLog(cluster, topicId, 1, LogStart.parse("earliest", null), "key = 'order-7'", 10)
                        .data())
                .hasSize(1);
    }
}
