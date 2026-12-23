package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Ends;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.RangeAssignor;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.kafka.KafkaContainer;

/** The ends of every topic of a real Kafka cluster in one listing, for topics without a consumer group too. */
@ExtendWith(AdminAuthenticationExtension.class)
class KafkaLogEndsRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");

    private static final int PARTITIONS = 60;

    private static KafkaContainer kafka;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    KafkaLogBounds bounds;

    private UUID cluster;
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String wide = "wide-" + run;
    private final String empty = "empty-" + run;

    @BeforeAll
    static void startKafka() {
        kafka = new KafkaContainer(IMAGE);
        kafka.start();
    }

    @AfterAll
    static void stopKafka() {
        kafka.stop();
    }

    @BeforeEach
    void register() throws Exception {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(
                            new NewTopic(wide, PARTITIONS, (short) 1),
                            new NewTopic(empty, 2, (short) 1).configs(Map.of("cleanup.policy", "compact,delete"))))
                    .all()
                    .get();
        }
        cluster = ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        "kafka-ends-" + run,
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
                                null))))
                .value()
                .id();
    }

    @AfterEach
    void unregister() {
        clusters.deleteById(cluster);
    }

    @Test
    void aTopicHasTheEndOfEachPartitionAndNobodyHasToReadIt() {
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(
                Map.of("bootstrap.servers", kafka.getBootstrapServers()),
                new StringSerializer(),
                new StringSerializer())) {
            for (int partition = 0; partition < PARTITIONS; partition++) {
                producer.send(new ProducerRecord<>(wide, partition, null, "x"));
            }
        }

        Map<String, Ends> ends = bounds.ends(cluster).orElseThrow();
        assertThat(ends.get(wide).id()).isNotBlank();
        assertThat(ends.get(wide).ends()).hasSize(PARTITIONS).containsOnly(1L);
        assertThat(ends.get(empty).ends()).containsExactly(0L, 0L);
        assertThat(ends.get(wide).compacted()).isFalse();
        assertThat(ends.get(empty).compacted()).isTrue();
    }

    /** Names itself as the assignor of Kafka Streams does, which is how the cluster shows such an application. */
    public static final class StreamsNamedAssignor extends RangeAssignor {
        @Override
        public String name() {
            return "stream";
        }
    }

    @Test
    void aTopicThatAStreamsApplicationReadsIsRead() {
        Map<String, Object> config = Map.of(
                "bootstrap.servers", kafka.getBootstrapServers(),
                "group.id", "streams-" + run,
                "partition.assignment.strategy", StreamsNamedAssignor.class.getName());
        try (KafkaConsumer<String, String> member =
                new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            member.subscribe(List.of(empty));
            Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> {
                member.poll(Duration.ofMillis(200));
                return !member.assignment().isEmpty();
            });

            Map<String, Ends> ends = bounds.ends(cluster).orElseThrow();
            assertThat(ends.get(empty).read()).isTrue();
            assertThat(ends.get(wide).read()).isFalse();
        }
    }
}
