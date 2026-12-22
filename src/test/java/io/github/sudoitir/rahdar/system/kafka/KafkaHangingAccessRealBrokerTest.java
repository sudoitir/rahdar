package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.KafkaHangingAborts.HangingAbortParams;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.FeatureUpdate;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.UpdateFeaturesOptions;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.acl.AccessControlEntry;
import org.apache.kafka.common.acl.AclBinding;
import org.apache.kafka.common.acl.AclOperation;
import org.apache.kafka.common.acl.AclPermissionType;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.TransactionalIdNotFoundException;
import org.apache.kafka.common.resource.PatternType;
import org.apache.kafka.common.resource.ResourcePattern;
import org.apache.kafka.common.resource.ResourceType;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.kafka.KafkaContainer;

/**
 * What a cluster with an authorizer tells an account about transactions it may not describe, and that a running one is
 * never aborted on that account's word (ADR-0216).
 */
@ExtendWith(AdminAuthenticationExtension.class)
class KafkaHangingAccessRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");
    private static final String PLAIN_LOGIN = "org.apache.kafka.common.security.plain.PlainLoginModule";
    private static final String SUPER = "admin";
    private static final String LIMITED = "limited";
    private static final String TRANSACTION_VERSION = "transaction.version";

    private static KafkaContainer kafka;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    KafkaHangingAborts aborts;

    private MockMvc mvc;
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String topic = "replayed-" + run;
    private final List<UUID> registered = new ArrayList<>();

    @BeforeAll
    static void startKafka() throws Exception {
        start(false);
    }

    /** A cluster with an authorizer, which allows what no ACL names or, as Kafka does by default, refuses it. */
    private static void start(boolean allowWithoutAcl) throws Exception {
        kafka = new KafkaContainer(IMAGE)
                .withEnv(
                        "KAFKA_LISTENER_SECURITY_PROTOCOL_MAP",
                        "BROKER:PLAINTEXT,PLAINTEXT:SASL_PLAINTEXT,CONTROLLER:PLAINTEXT")
                .withEnv("KAFKA_SASL_ENABLED_MECHANISMS", "PLAIN")
                .withEnv(
                        "KAFKA_LISTENER_NAME_PLAINTEXT_PLAIN_SASL_JAAS_CONFIG",
                        PLAIN_LOGIN + " required user_admin=\"admin-secret\" user_limited=\"limited-secret\";")
                .withEnv("KAFKA_AUTHORIZER_CLASS_NAME", "org.apache.kafka.metadata.authorizer.StandardAuthorizer")
                .withEnv("KAFKA_ALLOW_EVERYONE_IF_NO_ACL_FOUND", String.valueOf(allowWithoutAcl))
                .withEnv("KAFKA_SUPER_USERS", "User:ANONYMOUS;User:admin")
                .withEnv("KAFKA_HEAP_OPTS", "-Xms128m -Xmx384m");
        kafka.start();
        try (Admin admin = Admin.create(client(SUPER))) {
            admin.createAcls(List.of(
                            allow(ResourceType.TOPIC, "*", AclOperation.READ),
                            allow(ResourceType.TOPIC, "*", AclOperation.WRITE),
                            allow(ResourceType.CLUSTER, "kafka-cluster", AclOperation.DESCRIBE),
                            allow(ResourceType.CLUSTER, "kafka-cluster", AclOperation.DESCRIBE_CONFIGS),
                            allow(ResourceType.CLUSTER, "kafka-cluster", AclOperation.ALTER)))
                    .all()
                    .get();
        }
    }

    @AfterAll
    static void stopKafka() {
        kafka.stop();
    }

    @BeforeEach
    void createTheTopic() throws Exception {
        mvc = webAppContextSetup(webContext).build();
        try (Admin admin = Admin.create(client(SUPER))) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get();
        }
    }

    @AfterEach
    void removeTheClusterAndTheTopic() throws Exception {
        registered.forEach(clusters::deleteById);
        try (Admin admin = Admin.create(client(SUPER))) {
            admin.deleteTopics(List.of(topic)).all().get();
        }
    }

    private static AclBinding allow(ResourceType type, String name, AclOperation operation) {
        return acl(type, PatternType.LITERAL, name, LIMITED, operation, AclPermissionType.ALLOW);
    }

    private static AclBinding acl(
            ResourceType type,
            PatternType pattern,
            String name,
            String user,
            AclOperation operation,
            AclPermissionType permission) {
        return new AclBinding(
                new ResourcePattern(type, name, pattern),
                new AccessControlEntry("User:" + user, "*", operation, permission));
    }

    private static Map<String, Object> client(String user) {
        return new HashMap<>(Map.of(
                "bootstrap.servers",
                kafka.getBootstrapServers(),
                "security.protocol",
                "SASL_PLAINTEXT",
                "sasl.mechanism",
                "PLAIN",
                "sasl.jaas.config",
                PLAIN_LOGIN + " required username=\"" + user + "\" password=\"" + user + "-secret\";"));
    }

    private UUID register(String user) {
        UUID id = ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        "kafka-hanging-" + user + "-" + run,
                        null,
                        null,
                        false,
                        new KafkaConnection(
                                KafkaModule.SYSTEM,
                                List.of(kafka.getBootstrapServers()),
                                "SASL_PLAINTEXT",
                                "PLAIN",
                                new KafkaCredentials(user, user + "-secret", null),
                                null,
                                null))))
                .value()
                .id();
        registered.add(id);
        return id;
    }

    private KafkaProducer<byte[], byte[]> transactional() {
        Map<String, Object> config = client(SUPER);
        config.put("transactional.id", "replay-" + run);
        config.put("transaction.timeout.ms", 600_000);
        var producer = new KafkaProducer<>(config, new ByteArraySerializer(), new ByteArraySerializer());
        producer.initTransactions();
        producer.beginTransaction();
        return producer;
    }

    private void write(KafkaProducer<byte[], byte[]> producer, Duration age) throws Exception {
        long timestamp = System.currentTimeMillis() - age.toMillis();
        producer.send(new ProducerRecord<>(topic, 0, timestamp, null, "old".getBytes(StandardCharsets.UTF_8)))
                .get();
    }

    /** A producer in the middle of its transaction, the record it wrote carrying the given age. */
    private KafkaProducer<byte[], byte[]> openTransaction(Duration age) throws Exception {
        var producer = transactional();
        write(producer, age);
        return producer;
    }

    private int committedRecords() {
        Map<String, Object> config = client(SUPER);
        config.put("isolation.level", "read_committed");
        try (var consumer = new KafkaConsumer<>(config, new ByteArrayDeserializer(), new ByteArrayDeserializer())) {
            TopicPartition partition = new TopicPartition(topic, 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            return consumer.poll(Duration.ofSeconds(5)).count();
        }
    }

    private MockHttpServletResponse call(UUID cluster, String action, String body) throws Exception {
        return mvc.perform(post("/api/v1/clusters/{c}/kafka/hanging-transactions:" + action, cluster)
                        .contentType(APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse();
    }

    private String find(UUID cluster) throws Exception {
        MockHttpServletResponse response = call(cluster, "find", "");
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return response.getContentAsString();
    }

    private static String target(String topic, long producerId, String etag) {
        return "{\"topic\":\"" + topic + "\",\"partition\":0,\"producerId\":" + producerId
                + (etag == null ? "" : ",\"etag\":\"" + etag + "\"") + "}";
    }

    private void assertRefused(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getContentAsString())
                .contains("transaction-may-be-running")
                .contains("Describe on every transactional id");
    }

    /**
     * A replay's records carry their original timestamps, so its transaction looks days old while it runs. An account
     * that may not describe transactional ids is not told that the coordinator knows it: it is listed, and not aborted.
     */
    @Test
    void aRunningTransactionTheAccountMayNotDescribeIsNotAbortedAndItsRecordsAreCommitted() throws Exception {
        UUID full = register(SUPER);
        try (var producer = openTransaction(Duration.ofDays(3))) {
            assertThat((Integer) JsonPath.read(find(full), "$.data.length()")).isZero();
            clusters.deleteById(registered.removeLast());

            assertNeverAborted(register(LIMITED));

            producer.commitTransaction();
        }
        assertThat(committedRecords()).isEqualTo(1);
    }

    /** The running transaction is listed as one that may be running, and every way to abort it is refused. */
    private void assertNeverAborted(UUID limited) throws Exception {
        String found = find(limited);
        assertThat((String) JsonPath.read(found, "$.data[0].topic")).isEqualTo(topic);
        assertThat((String) JsonPath.read(found, "$.data[0].verdict")).isEqualTo("MAY_BE_RUNNING");
        long producerId = ((Number) JsonPath.read(found, "$.data[0].producerId")).longValue();

        assertRefused(call(limited, "abort-preview", target(topic, producerId, null)));
        assertRefused(call(limited, "abort", target(topic, producerId, "any")));
        assertThatThrownBy(() -> aborts.replay(new HangingAbortParams(limited, topic, 0, producerId, "from-before")))
                .isInstanceOf(ConflictException.class);
    }

    /** The account is refused nothing about an id nobody uses, and still is not told of the running transaction. */
    private void awaitHiddenFromAnAccountAllowedUnusedIds() {
        try (Admin admin = Admin.create(client(LIMITED))) {
            await().pollInSameThread().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                assertThatThrownBy(() -> admin.describeTransactions(List.of("unused-" + run))
                                .all()
                                .get())
                        .hasCauseInstanceOf(TransactionalIdNotFoundException.class);
                assertThat(admin.listTransactions().all().get()).isEmpty();
            });
        }
    }

    @Test
    void aRuleThatDeniesSomeIdsHidesTheirTransactionsAndNoneIsAborted() throws Exception {
        List<AclBinding> rules = List.of(
                allow(ResourceType.TRANSACTIONAL_ID, "*", AclOperation.DESCRIBE),
                acl(
                        ResourceType.TRANSACTIONAL_ID,
                        PatternType.PREFIXED,
                        "replay-",
                        "*",
                        AclOperation.DESCRIBE,
                        AclPermissionType.DENY));
        try (Admin admin = Admin.create(client(SUPER))) {
            admin.createAcls(rules).all().get();
            try (var producer = openTransaction(Duration.ofDays(3))) {
                awaitHiddenFromAnAccountAllowedUnusedIds();

                assertNeverAborted(register(LIMITED));

                producer.commitTransaction();
            } finally {
                admin.deleteAcls(rules.stream().map(AclBinding::toFilter).toList())
                        .all()
                        .get();
            }
        }
        assertThat(committedRecords()).isEqualTo(1);
    }

    @Test
    void aClusterThatAllowsWhatNoAclNamesHidesTheIdsOfOthersAndNoneIsAborted() throws Exception {
        KafkaContainer strict = kafka;
        try {
            start(true);
            try (Admin admin = Admin.create(client(SUPER))) {
                admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1)))
                        .all()
                        .get();
                admin.createAcls(List.of(acl(
                                ResourceType.TRANSACTIONAL_ID,
                                PatternType.LITERAL,
                                "replay-" + run,
                                "payments",
                                AclOperation.WRITE,
                                AclPermissionType.ALLOW)))
                        .all()
                        .get();
            }
            try (var producer = openTransaction(Duration.ofDays(3))) {
                awaitHiddenFromAnAccountAllowedUnusedIds();

                assertNeverAborted(register(LIMITED));

                producer.commitTransaction();
            }
            assertThat(committedRecords()).isEqualTo(1);
        } finally {
            registered.forEach(clusters::deleteById);
            registered.clear();
            if (kafka != strict) {
                kafka.stop();
            }
            kafka = strict;
        }
    }

    @Test
    void aHangingTransactionIsAbortedOnceTheAccountMayDescribeEveryTransactionalId() throws Exception {
        AclBinding grant = allow(ResourceType.TRANSACTIONAL_ID, "*", AclOperation.DESCRIBE);
        try (Admin admin = Admin.create(client(SUPER))) {
            short level = transactionVersion(admin);
            verifyPartitions(admin, false, level > 1 ? (short) 1 : level);
            try (var producer = hangingTransaction()) {
                UUID limited = register(LIMITED);
                String before = find(limited);
                assertThat((String) JsonPath.read(before, "$.data[0].verdict")).isEqualTo("MAY_BE_RUNNING");
                long producerId = ((Number) JsonPath.read(before, "$.data[0].producerId")).longValue();
                assertRefused(call(limited, "abort-preview", target(topic, producerId, null)));

                admin.createAcls(List.of(grant)).all().get();
                await().pollInSameThread()
                        .atMost(Duration.ofSeconds(20))
                        .untilAsserted(() -> assertThat((String) JsonPath.read(find(limited), "$.data[0].verdict"))
                                .isEqualTo("HANGING"));
                String preview = call(limited, "abort-preview", target(topic, producerId, null))
                        .getContentAsString();
                var abort = call(limited, "abort", target(topic, producerId, JsonPath.read(preview, "$.etag")));

                assertThat(abort.getStatus()).as(abort.getContentAsString()).isEqualTo(200);
                assertThat((Boolean) JsonPath.read(abort.getContentAsString(), "$.aborted"))
                        .isTrue();
                assertThat((Integer) JsonPath.read(find(limited), "$.data.length()"))
                        .isZero();
            } finally {
                admin.deleteAcls(List.of(grant.toFilter())).all().get();
                verifyPartitions(admin, true, level);
            }
        }
    }

    /** The level of the transaction protocol; zero where the release does not have the newer one. */
    private static short transactionVersion(Admin admin) throws Exception {
        var level = admin.describeFeatures()
                .featureMetadata()
                .get()
                .finalizedFeatures()
                .get(TRANSACTION_VERSION);
        return level == null ? 0 : level.maxVersionLevel();
    }

    /**
     * Whether the broker checks a write with the coordinator, and the protocol it speaks. A transaction can hang only
     * with the older protocol and without that check.
     */
    private static void verifyPartitions(Admin admin, boolean verify, short level) throws Exception {
        short current = transactionVersion(admin);
        if (current != level) {
            admin.updateFeatures(
                            Map.of(
                                    TRANSACTION_VERSION,
                                    new FeatureUpdate(
                                            level,
                                            level < current
                                                    ? FeatureUpdate.UpgradeType.SAFE_DOWNGRADE
                                                    : FeatureUpdate.UpgradeType.UPGRADE)),
                            new UpdateFeaturesOptions())
                    .all()
                    .get();
        }
        admin.incrementalAlterConfigs(Map.of(
                        new ConfigResource(ConfigResource.Type.BROKER, ""),
                        List.of(new AlterConfigOp(
                                new ConfigEntry("transaction.partition.verification.enable", String.valueOf(verify)),
                                AlterConfigOp.OpType.SET))))
                .all()
                .get();
        Thread.sleep(2000);
    }

    /** A record in a transaction the coordinator was never told of: the client believes the partition is registered. */
    @SuppressWarnings("unchecked")
    private KafkaProducer<byte[], byte[]> hangingTransaction() throws Exception {
        var producer = transactional();
        Object manager = ReflectionTestUtils.getField(producer, "transactionManager");
        ((Set<TopicPartition>) ReflectionTestUtils.getField(manager, "partitionsInTransaction"))
                .add(new TopicPartition(topic, 0));
        write(producer, Duration.ofDays(3));
        return producer;
    }
}
