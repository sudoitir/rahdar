package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.transfer.TransferMode;
import io.github.sudoitir.rahdar.feature.transfer.TransferService;
import io.github.sudoitir.rahdar.feature.transfer.TransferState;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferRunView;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordRange;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.Finding;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferExecuteRequest;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.FeatureUpdate;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.UpdateFeaturesOptions;
import org.apache.kafka.clients.consumer.AcknowledgeType;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.KafkaShareConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.kafka.KafkaContainer;

/**
 * A re-drive of what a real broker dead-letters for a share group. By default the broker writes only headers, and such
 * a dead letter must never reach the origin topic as an empty record.
 */
class KafkaShareDeadLetterRealBrokerTest extends PostgresIntegrationTest {

    /** Fixed: only Kafka 4.4 and later dead-letters for a share group. */
    private static final String IMAGE = "apache/kafka:4.4.0";

    private static KafkaContainer kafka;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    TransferService transfers;

    @Autowired
    AppUserRepository users;

    @Autowired
    RoleRepository roles;

    @Autowired
    UserRoleRepository userRoles;

    private UserRoleEntity role;

    private UUID cluster;
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String orders = "orders-" + run;
    /** The broker writes only to a topic with its {@code errors.deadletterqueue.topic.name.prefix}, by default this. */
    private final String dead = "dlq." + run;

    @BeforeAll
    static void startKafka() throws Exception {
        // One broker holds the share groups' state topic, so it is not replicated three times.
        kafka = new KafkaContainer(IMAGE)
                .withEnv("KAFKA_SHARE_COORDINATOR_STATE_TOPIC_REPLICATION_FACTOR", "1")
                .withEnv("KAFKA_SHARE_COORDINATOR_STATE_TOPIC_MIN_ISR", "1");
        kafka.start();
        try (Admin admin = admin()) {
            admin.updateFeatures(
                            Map.of("share.version", new FeatureUpdate((short) 2, FeatureUpdate.UpgradeType.UPGRADE)),
                            new UpdateFeaturesOptions())
                    .all()
                    .get();
        }
    }

    @AfterAll
    static void stopKafka() {
        kafka.stop();
    }

    @BeforeEach
    void register() throws Exception {
        signInWithAnAccount();
        try (Admin admin = admin()) {
            admin.createTopics(List.of(
                            new NewTopic(orders, 1, (short) 1),
                            new NewTopic(dead, 1, (short) 1)
                                    .configs(Map.of("errors.deadletterqueue.group.enable", "true"))))
                    .all()
                    .get();
        }
        cluster = ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        "kafka-share-dead-" + run,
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
        SecurityContextHolder.clearContext();
        userRoles.delete(role);
        clusters.deleteById(cluster);
    }

    /** A run checks before each batch what its operator's account still holds, so it needs a stored one. */
    private void signInWithAnAccount() {
        AppUserEntity user = users.save(AppUserEntity.local("admin-" + run, null, "{noop}x"));
        role = userRoles.save(new UserRoleEntity(
                user.getId(), roles.findByName("ADMIN").orElseThrow().getId(), "GLOBAL", ScopeIds.GLOBAL));
        RahdarPrincipal admin = RahdarPrincipal.live(user.getId(), user.getUsername(), false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities()));
    }

    @Test
    void onlyTheDeadLetterThatHoldsTheRecordGoesBack() throws Exception {
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(
                Map.of("bootstrap.servers", kafka.getBootstrapServers()),
                new StringSerializer(),
                new StringSerializer())) {
            producer.send(new ProducerRecord<>(orders, "k", "v")).get();
        }
        reject("bare-" + run, false);
        reject("copied-" + run, true);
        List<ConsumerRecord<String, String>> letters = read(dead, 2);
        assertThat(letters).extracting(ConsumerRecord::key).containsExactly(null, "k");
        assertThat(letters).extracting(ConsumerRecord::value).containsExactly(null, "v");

        LogTransferRunView preview = (LogTransferRunView) transfers.previewLog(
                cluster,
                new LogTransferPreviewRequest(
                        LogPurpose.REDRIVE,
                        TransferMode.COPY,
                        "kafka.topic/" + dead,
                        new LogSelection(null, new RecordRange(null, null, null, null, null), null),
                        cluster,
                        null,
                        false));

        assertThat(preview.targets())
                .extracting(t -> t.topic() + "=" + t.count())
                .containsExactly("kafka.topic/" + orders + "=1");
        assertThat(preview.headersOnly()).isEqualTo(1);
        assertThat(preview.findings()).extracting(Finding::code).containsExactly("headers-only-records");

        transfers.executeRun(
                cluster,
                preview.id(),
                new TransferExecuteRequest(preview.planHash(), false, List.of("headers-only-records"), null));
        // In this thread, which holds the signed-in user.
        Awaitility.await()
                .pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .until(() -> finished().state() != TransferState.RUNNING);

        LogTransferRunView done = finished();
        assertThat(done.state()).isEqualTo(TransferState.PARTIAL);
        assertThat(done.copied()).isEqualTo(1);
        assertThat(done.missing()).isEqualTo(1);
        assertThat(done.headersOnly()).isEqualTo(1);
        assertThat(read(orders, 2)).extracting(ConsumerRecord::value).containsExactly("v", "v");
    }

    private LogTransferRunView finished() {
        return (LogTransferRunView) transfers.historyRuns(cluster).getFirst();
    }

    /** Reads the topic's one record as a share group and rejects it, so the broker dead-letters it. */
    private void reject(String group, boolean copyRecord) throws Exception {
        try (Admin admin = admin()) {
            admin.incrementalAlterConfigs(Map.of(
                            new ConfigResource(ConfigResource.Type.GROUP, group),
                            List.of(
                                    set("errors.deadletterqueue.topic.name", dead),
                                    set("errors.deadletterqueue.copy.record.enable", String.valueOf(copyRecord)),
                                    set("share.auto.offset.reset", "earliest"))))
                    .all()
                    .get();
        }
        long before = end(dead);
        try (KafkaShareConsumer<String, String> member = new KafkaShareConsumer<>(
                Map.of(
                        "bootstrap.servers",
                        kafka.getBootstrapServers(),
                        "group.id",
                        group,
                        "share.acknowledgement.mode",
                        "explicit"),
                new StringDeserializer(),
                new StringDeserializer())) {
            member.subscribe(List.of(orders));
            Awaitility.await().atMost(Duration.ofSeconds(60)).until(() -> {
                member.poll(Duration.ofMillis(500)).forEach(r -> member.acknowledge(r, AcknowledgeType.REJECT));
                member.commitSync();
                return end(dead) > before;
            });
        }
    }

    private static AlterConfigOp set(String name, String value) {
        return new AlterConfigOp(new ConfigEntry(name, value), AlterConfigOp.OpType.SET);
    }

    /** Every record of the topic's one partition, once it holds exactly {@code count}. */
    private static List<ConsumerRecord<String, String>> read(String topic, int count) {
        assertThat(end(topic)).isEqualTo(count);
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = consumer()) {
            TopicPartition partition = new TopicPartition(topic, 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(out::add);
                return out.size() >= count;
            });
        }
        return out;
    }

    private static long end(String topic) {
        try (KafkaConsumer<String, String> consumer = consumer()) {
            TopicPartition partition = new TopicPartition(topic, 0);
            return consumer.endOffsets(List.of(partition)).get(partition);
        }
    }

    private static KafkaConsumer<String, String> consumer() {
        return new KafkaConsumer<>(
                Map.of("bootstrap.servers", kafka.getBootstrapServers()),
                new StringDeserializer(),
                new StringDeserializer());
    }

    private static Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()));
    }
}
