package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry.Expiry;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.RecordsToDelete;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.kafka.KafkaContainer;

/** Unread records that a real Kafka cluster deletes by age, or has deleted. */
@ExtendWith(AdminAuthenticationExtension.class)
class KafkaUnreadExpiryRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");

    private static KafkaContainer kafka;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    KafkaUnreadExpiry expiry;

    private UUID cluster;
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String topic = "orders-" + run;
    private final String state = "state-" + run;
    private final String group = "billing-" + run;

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
                            new NewTopic(topic, 1, (short) 1).configs(Map.of("retention.ms", "604800000")),
                            new NewTopic(state, 1, (short) 1).configs(Map.of("cleanup.policy", "compact"))))
                    .all()
                    .get();
        }
        cluster = ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        "kafka-expiry-" + run,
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

    /** One record for each age, oldest first. */
    private void send(String to, Duration... ages) {
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(
                Map.of("bootstrap.servers", kafka.getBootstrapServers()),
                new StringSerializer(),
                new StringSerializer())) {
            for (Duration age : ages) {
                producer.send(
                        new ProducerRecord<>(to, 0, Instant.now().minus(age).toEpochMilli(), "key", "x"));
            }
        }
    }

    private void commit(String of, long offset) {
        try (KafkaConsumer<String, String> member = new KafkaConsumer<>(
                Map.of("bootstrap.servers", kafka.getBootstrapServers(), "group.id", group),
                new StringDeserializer(),
                new StringDeserializer())) {
            member.commitSync(Map.of(new TopicPartition(of, 0), new OffsetAndMetadata(offset)));
        }
    }

    private Expiry ask(String of) {
        return expiry.of(cluster, new ResourceId(KafkaKinds.GROUP_TOPIC, ResourcePath.of(group, of)), Instant.now())
                .orElse(null);
    }

    @Test
    void whatIsNearlyAsOldAsTheTopicKeepsItIsExpiring() {
        send(topic, Duration.ofHours(160), Duration.ofHours(150), Duration.ofHours(100), Duration.ZERO);
        commit(topic, 0);
        assertThat(ask(topic)).isEqualTo(new Expiry(0, 2, Duration.ofDays(1)));

        commit(topic, 1);
        assertThat(ask(topic).expiring()).isEqualTo(1);

        commit(topic, 3);
        assertThat(ask(topic).expiring()).isZero();
    }

    @Test
    void whatWasDeletedBeforeItWasReadIsLost() throws Exception {
        send(topic, Duration.ofHours(160), Duration.ofHours(150), Duration.ofHours(149), Duration.ZERO);
        commit(topic, 0);
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.deleteRecords(Map.of(new TopicPartition(topic, 0), RecordsToDelete.beforeOffset(2)))
                    .all()
                    .get();
        }

        assertThat(ask(topic).lost()).isEqualTo(2);
        assertThat(ask(topic).expiring()).isEqualTo(1);
    }

    @Test
    void aCompactedTopicDeletesNothingByAge() {
        send(state, Duration.ofHours(160));
        commit(state, 0);

        assertThat(ask(state)).isEqualTo(new Expiry(0, 0, Duration.ZERO));
    }

    @Test
    void aGroupThatLostAllItHadNotReadIsFoundThoughItHasNoLag() throws Exception {
        send(topic, Duration.ofHours(160), Duration.ofHours(150));
        commit(topic, 0);
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.deleteRecords(Map.of(new TopicPartition(topic, 0), RecordsToDelete.beforeOffset(2)))
                    .all()
                    .get();
        }

        assertThat(ask(topic)).isEqualTo(new Expiry(2, 0, Duration.ofDays(1)));
    }

    @Test
    void aShortRetentionHasAShorterNotice() {
        assertThat(KafkaUnreadExpiry.notice(Duration.ofHours(4))).isEqualTo(Duration.ofHours(1));
        assertThat(KafkaUnreadExpiry.notice(Duration.ofDays(30))).isEqualTo(Duration.ofDays(1));
    }
}
