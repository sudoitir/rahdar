package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.feature.resources.mcp.ResourcesMcpReadTools;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService.Cause;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.kafka.mcp.KafkaMcpReadTools;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListTopicsOptions;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.acl.AccessControlEntry;
import org.apache.kafka.common.acl.AclBinding;
import org.apache.kafka.common.acl.AclOperation;
import org.apache.kafka.common.acl.AclPermissionType;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.resource.PatternType;
import org.apache.kafka.common.resource.ResourcePattern;
import org.apache.kafka.common.resource.ResourceType;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kafka leaves out of a list what the account may not describe, without saying so. The lists say it, with the grant, and
 * say nothing of the kind to an account that sees everything, on a cluster with nothing to list too (ADR-0303).
 */
@ExtendWith(AdminAuthenticationExtension.class)
class KafkaListGapsRealBrokerTest extends PostgresIntegrationTest {

    private static final String IMAGE = System.getProperty("kafka.image", "apache/kafka:4.4.0");
    private static final String PLAIN_LOGIN = "org.apache.kafka.common.security.plain.PlainLoginModule";
    private static final String SUPER = "admin";

    /** One each for the ACLs, a topic nobody uses, the two coordinators' topics and a group nobody uses. */
    private static final int MOST_LINES = 5;

    private static KafkaContainer shared;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterFeatureService features;

    @Autowired
    KafkaListVisibility visibility;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ResourcesMcpReadTools resourceTools;

    @Autowired
    KafkaMcpReadTools kafkaTools;

    private MockMvc mvc;
    private KafkaContainer kafka;
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String mine = "mine-" + run;
    private final String other = "other-" + run;
    private final List<UUID> registered = new ArrayList<>();

    /** A cluster with an authorizer that refuses what no ACL allows, as Kafka does by default. */
    private static KafkaContainer withAuthorizer() {
        KafkaContainer container = new KafkaContainer(IMAGE)
                .withEnv(
                        "KAFKA_LISTENER_SECURITY_PROTOCOL_MAP",
                        "BROKER:PLAINTEXT,PLAINTEXT:SASL_PLAINTEXT,CONTROLLER:PLAINTEXT")
                .withEnv("KAFKA_SASL_ENABLED_MECHANISMS", "PLAIN")
                .withEnv(
                        "KAFKA_LISTENER_NAME_PLAINTEXT_PLAIN_SASL_JAAS_CONFIG",
                        PLAIN_LOGIN + " required user_admin=\"admin-secret\" user_limited=\"limited-secret\""
                                + " user_reader=\"reader-secret\" user_denied=\"denied-secret\""
                                + " user_nobody=\"nobody-secret\" user_unread=\"unread-secret\""
                                + " user_quiet=\"quiet-secret\";")
                .withEnv("KAFKA_AUTHORIZER_CLASS_NAME", "org.apache.kafka.metadata.authorizer.StandardAuthorizer")
                .withEnv("KAFKA_SUPER_USERS", "User:ANONYMOUS;User:admin")
                .withEnv("KAFKA_HEAP_OPTS", "-Xms128m -Xmx384m");
        container.start();
        return container;
    }

    @BeforeAll
    static void startKafka() {
        shared = withAuthorizer();
    }

    @AfterAll
    static void stopKafka() {
        shared.stop();
    }

    @BeforeEach
    void setUp() {
        kafka = shared;
        mvc = webAppContextSetup(webContext).build();
    }

    @AfterEach
    void unregister() {
        registered.forEach(clusters::deleteById);
    }

    private Admin admin(String user) {
        return Admin.create(client(user, Map.of()));
    }

    private Map<String, Object> client(String user, Map<String, Object> more) {
        Map<String, Object> settings = new HashMap<>(Map.of(
                "bootstrap.servers",
                kafka.getBootstrapServers(),
                "security.protocol",
                "SASL_PLAINTEXT",
                "sasl.mechanism",
                "PLAIN",
                "sasl.jaas.config",
                PLAIN_LOGIN + " required username=\"" + user + "\" password=\"" + user + "-secret\";"));
        settings.putAll(more);
        return settings;
    }

    /** Two topics, each with a group that has read it. */
    private void twoTopicsWithAGroupEach() throws Exception {
        try (Admin admin = admin(SUPER)) {
            for (String name : List.of(mine, other)) {
                admin.createTopics(List.of(new NewTopic(name, 1, (short) 1)))
                        .all()
                        .get();
                // A new topic is not known to every part of the broker at once.
                await().pollInSameThread()
                        .atMost(Duration.ofSeconds(30))
                        .ignoreExceptionsMatching(e -> e.getCause() instanceof UnknownTopicOrPartitionException)
                        .untilAsserted(() -> admin.alterConsumerGroupOffsets(
                                        "g-" + name, Map.of(new TopicPartition(name, 0), new OffsetAndMetadata(0)))
                                .all()
                                .get());
            }
        }
    }

    private static AclBinding acl(
            String user, ResourceType type, PatternType pattern, String name, AclOperation op, AclPermissionType how) {
        return new AclBinding(
                new ResourcePattern(type, name, pattern), new AccessControlEntry("User:" + user, "*", op, how));
    }

    private static AclBinding allow(String user, ResourceType type, String name, AclOperation op) {
        return acl(user, type, PatternType.LITERAL, name, op, AclPermissionType.ALLOW);
    }

    private void grant(AclBinding... rules) throws Exception {
        try (Admin admin = admin(SUPER)) {
            admin.createAcls(List.of(rules)).all().get();
        }
    }

    /** A cluster whose brokers have only just started may not say its id yet, which refuses the registration. */
    private UUID register(String user) {
        return await().pollInSameThread()
                .atMost(Duration.ofSeconds(60))
                .ignoreException(ConflictException.class)
                .until(() -> registered(user), Objects::nonNull);
    }

    private UUID registered(String user) {
        boolean open = user == null;
        UUID id = ((Attempt.Ok<ClusterDetail>) service.register(new RegisterClusterRequest(
                        KafkaModule.SYSTEM,
                        "kafka-gaps-" + user + "-" + run,
                        null,
                        null,
                        false,
                        new KafkaConnection(
                                KafkaModule.SYSTEM,
                                List.of(kafka.getBootstrapServers()),
                                open ? "PLAINTEXT" : "SASL_PLAINTEXT",
                                open ? null : "PLAIN",
                                open ? null : new KafkaCredentials(user, user + "-secret", null),
                                null,
                                null))))
                .value()
                .id();
        registered.add(id);
        return id;
    }

    private String list(UUID cluster, String path) throws Exception {
        var response = mvc.perform(get("/api/v1/clusters/{c}/" + path, cluster))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return response.getContentAsString();
    }

    private static List<String> reasons(String json) {
        return JsonPath.read(json, "$.gaps[*].reason");
    }

    /** Asks the cluster now, as a check does; one that is under way already may have asked before the last change. */
    private void assessedUntil(UUID cluster, String path, org.assertj.core.api.ThrowingConsumer<String> expected) {
        await().pollInSameThread().atMost(Duration.ofSeconds(40)).untilAsserted(() -> {
            features.assess(cluster, Cause.EVENT);
            assertThat(list(cluster, path)).satisfies(expected);
        });
    }

    @Test
    void anAccountThatSeesOneTopicAndOneGroupOfTwoIsToldUntilItIsGrantedTheRest() throws Exception {
        twoTopicsWithAGroupEach();
        grant(
                allow("limited", ResourceType.TOPIC, mine, AclOperation.ALL),
                allow("limited", ResourceType.GROUP, "g-" + mine, AclOperation.ALL));
        UUID cluster = register("limited");

        assessedUntil(cluster, "destinations", topics -> {
            assertThat(JsonPath.<List<String>>read(topics, "$.data[*].name")).containsExactly(mine);
            assertThat(reasons(topics)).containsExactly("Shows only the topics this account may see");
            assertThat(JsonPath.<Boolean>read(topics, "$.gaps[0].certain")).isFalse();
            assertThat(JsonPath.<String>read(topics, "$.gaps[0].grant")).isEqualTo("Describe on every topic");
            assertThat(JsonPath.<String>read(topics, "$.gaps[0].snippet")).endsWith("--operation Describe --topic '*'");
        });
        String groups = list(cluster, "kafka/groups");
        assertThat(JsonPath.<List<String>>read(groups, "$.data[*].id")).containsExactly("g-" + mine);
        assertThat(reasons(groups)).containsExactly("Shows only the groups this account may see");
        assertThat(JsonPath.<String>read(groups, "$.gaps[0].snippet")).endsWith("--operation Describe --group '*'");
        assertThat(reasons(list(cluster, "subscriptions")))
                .containsExactlyInAnyOrder(
                        "Shows only the topics this account may see", "Shows only the groups this account may see");
        assertThat(reasons(list(cluster, "kafka/groups/g-" + mine)))
                .containsExactly("Shows only the topics this account may see");
        assertThat(reasons(list(cluster, "kafka/transactions")))
                .singleElement()
                .asString()
                .contains("transactions this account");

        JsonMapper json = JsonMapper.builder().build();
        assertThat(json.writeValueAsString(resourceTools
                        .listResources(cluster.toString(), "destination", null, null, null)
                        .structuredContent()))
                .contains("Shows only the topics this account may see", "Describe on every topic");
        assertThat(json.writeValueAsString(kafkaTools
                        .kafkaListGroups(cluster.toString(), null, null, null, null, null)
                        .structuredContent()))
                .contains("Shows only the groups this account may see");

        assertThat(reasons(deletePreview(cluster)))
                .containsExactly("This account may not see every group, so others may be affected");

        grant(
                allow("limited", ResourceType.TOPIC, "*", AclOperation.DESCRIBE),
                allow("limited", ResourceType.GROUP, "*", AclOperation.DESCRIBE));
        assessedUntil(cluster, "destinations", topics -> {
            assertThat(JsonPath.<List<String>>read(topics, "$.data[*].name")).contains(mine, other);
            assertThat(topics).doesNotContain("\"gaps\"");
        });
        assertThat(list(cluster, "kafka/groups")).contains("g-" + other).doesNotContain("\"gaps\"");
        assertThat(deletePreview(cluster)).doesNotContain("\"gaps\"");
    }

    /** Kafka lists every group to this account and refuses it one, which fails the read of the groups on topics. */
    @Test
    void anAccountThatIsListedAGroupItMayNotReadIsToldOnTheGroupsOnTopics() throws Exception {
        twoTopicsWithAGroupEach();
        grant(
                allow("unread", ResourceType.TOPIC, "*", AclOperation.DESCRIBE),
                allow("unread", ResourceType.CLUSTER, "kafka-cluster", AclOperation.DESCRIBE),
                allow("unread", ResourceType.GROUP, "g-" + mine, AclOperation.DESCRIBE));
        UUID cluster = register("unread");

        assessedUntil(cluster, "subscriptions", groups -> {
            assertThat(JsonPath.<List<?>>read(groups, "$.data")).isEmpty();
            assertThat(reasons(groups))
                    .containsExactly("May be empty or out of date, because this account may not read every group");
            assertThat(JsonPath.<String>read(groups, "$.gaps[0].grant")).isEqualTo("Describe on every group");
        });

        grant(allow("unread", ResourceType.GROUP, "*", AclOperation.DESCRIBE));
        assessedUntil(cluster, "subscriptions", groups -> assertThat(groups).doesNotContain("\"gaps\""));
    }

    /** A broker logs a line for each transactional id it leaves out of a list, so finding out must not list them. */
    @Test
    void findingOutCostsTheBrokersLogAFewLinesHoweverMuchIsHidden() throws Exception {
        twoTopicsWithAGroupEach();
        // A group it is listed has it asked about one nobody uses too, which is the most that is asked.
        grant(allow("quiet", ResourceType.GROUP, "g-" + mine, AclOperation.DESCRIBE));
        List<String> ids =
                IntStream.range(0, 20).mapToObj(i -> "tx-" + run + "-" + i).toList();
        for (String id : ids) {
            try (KafkaProducer<String, String> producer = new KafkaProducer<>(
                    client(SUPER, Map.of("transactional.id", id)), new StringSerializer(), new StringSerializer())) {
                producer.initTransactions();
            }
        }
        UUID cluster = register("quiet");
        assessedUntil(
                cluster,
                "kafka/transactions",
                list -> assertThat(reasons(list)).containsExactly("There may be transactions this account cannot see"));
        assertThat(settled("quiet")).as("the page itself lists them").anyMatch(line -> line.contains(ids.getFirst()));

        // The replica may look by itself meanwhile, which is why this is the least of several.
        int least = Integer.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            int before = settled("quiet").size();
            visibility.find(cluster);
            List<String> lines = settled("quiet");
            List<String> own = lines.subList(before, lines.size());
            assertThat(own).noneMatch(line -> line.contains("tx-" + run));
            least = Math.min(least, own.size());
        }
        assertThat(least).isBetween(1, MOST_LINES);
    }

    /** The lines of the authorizer's log that refuse the user something. */
    private List<String> refusals(String user) throws IOException, InterruptedException {
        return kafka.execInContainer("cat", "/opt/kafka/logs/kafka-authorizer.log")
                .getStdout()
                .lines()
                .filter(line -> line.contains("User:" + user + " is Denied"))
                .toList();
    }

    /** As above, once no more arrive. */
    private List<String> settled(String user) throws IOException, InterruptedException {
        List<String> before;
        List<String> now = refusals(user);
        do {
            before = now;
            Thread.sleep(500);
            now = refusals(user);
        } while (now.size() != before.size());
        return now;
    }

    private String deletePreview(UUID cluster) throws Exception {
        var response = mvc.perform(post("/api/v1/clusters/{c}/kafka/topics/{t}:delete-preview", cluster, mine)
                        .contentType(APPLICATION_JSON))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return response.getContentAsString();
    }

    /** An account that reads every group without a right on the cluster sees them all: nothing may be said of groups. */
    @Test
    void anAccountThatMayReadEveryGroupIsNotWarnedAboutGroups() throws Exception {
        twoTopicsWithAGroupEach();
        grant(
                allow("reader", ResourceType.TOPIC, mine, AclOperation.READ),
                allow("reader", ResourceType.GROUP, "*", AclOperation.READ));
        UUID cluster = register("reader");

        assessedUntil(
                cluster,
                "destinations",
                topics -> assertThat(reasons(topics)).containsExactly("Shows only the topics this account may see"));

        assertThat(list(cluster, "kafka/groups"))
                .contains("g-" + mine, "g-" + other)
                .doesNotContain("\"gaps\"");
    }

    /** The account may use a name nobody uses, so only the rule itself shows that a topic is left out. */
    @Test
    void aRuleThatDeniesSomeTopicsIsNoticedWhereTheAccountMayReadTheRules() throws Exception {
        twoTopicsWithAGroupEach();
        grant(
                allow("denied", ResourceType.TOPIC, "*", AclOperation.DESCRIBE),
                allow("denied", ResourceType.CLUSTER, "kafka-cluster", AclOperation.DESCRIBE),
                allow("denied", ResourceType.GROUP, "*", AclOperation.DESCRIBE),
                acl(
                        "denied",
                        ResourceType.TOPIC,
                        PatternType.PREFIXED,
                        "other-",
                        AclOperation.DESCRIBE,
                        AclPermissionType.DENY));
        UUID cluster = register("denied");

        assessedUntil(cluster, "destinations", topics -> {
            assertThat(JsonPath.<List<String>>read(topics, "$.data[*].name"))
                    .contains(mine)
                    .doesNotContain(other);
            assertThat(reasons(topics)).containsExactly("Shows only the topics this account may see");
            assertThat(JsonPath.<String>read(topics, "$.gaps[0].grant")).contains("whose own rules");
            assertThat(JsonPath.<String>read(topics, "$.gaps[0].snippet")).isNull();
        });
        assertThat(list(cluster, "kafka/groups")).contains("g-" + other).doesNotContain("\"gaps\"");
    }

    @Test
    void onAnEmptyClusterNobodyWhoSeesEverythingIsWarnedAndAskingCreatesNothing() throws Exception {
        KafkaContainer empty = withAuthorizer();
        try {
            kafka = empty;
            UUID everything = register(SUPER);
            features.assess(everything, Cause.EVENT);
            for (String path : List.of("destinations", "subscriptions", "kafka/groups", "kafka/transactions")) {
                assertThat(list(everything, path)).as(path).doesNotContain("\"gaps\"");
            }
            clusters.deleteById(registered.removeLast());

            UUID nothing = register("nobody");
            assessedUntil(
                    nothing,
                    "kafka/groups",
                    groups ->
                            assertThat(reasons(groups)).containsExactly("There may be groups this account cannot see"));
            assertThat(reasons(list(nothing, "destinations")))
                    .containsExactly("Shows only the topics this account may see");

            try (Admin admin = admin(SUPER)) {
                assertThat(admin.listTopics(new ListTopicsOptions().listInternal(true))
                                .names()
                                .get())
                        .isEmpty();
            }
        } finally {
            registered.forEach(clusters::deleteById);
            registered.clear();
            empty.stop();
        }
    }

    @Test
    void aClusterWithoutAnAuthorizerLeavesNothingOut() throws Exception {
        try (KafkaContainer open = new KafkaContainer(IMAGE).withEnv("KAFKA_HEAP_OPTS", "-Xms128m -Xmx384m")) {
            open.start();
            kafka = open;
            UUID cluster = register(null);
            features.assess(cluster, Cause.EVENT);

            for (String path : List.of("destinations", "subscriptions", "kafka/groups", "kafka/transactions")) {
                assertThat(list(cluster, path)).as(path).doesNotContain("\"gaps\"");
            }
            clusters.deleteById(registered.removeLast());
        }
    }
}
