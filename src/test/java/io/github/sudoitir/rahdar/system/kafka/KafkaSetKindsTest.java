package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.kafka.quota.ClientQuota;
import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.feature.sets.Declared;
import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.Planned.SetState;
import io.github.sudoitir.rahdar.feature.sets.SetPlace;
import io.github.sudoitir.rahdar.feature.sets.SetPlan;
import io.github.sudoitir.rahdar.feature.sets.SetPlanner.Limits;
import io.github.sudoitir.rahdar.feature.sets.SetPlanners;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CoreProblems;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules.Rules;
import io.github.sudoitir.rahdar.platform.clusters.CreationRulesFixture;
import io.github.sudoitir.rahdar.system.kafka.KafkaAclSetKind.AccessRuleEntry;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaSetKind.QuotaEntry;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicSetKind.TopicEntry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterClientQuotasOptions;
import org.apache.kafka.clients.admin.AlterClientQuotasResult;
import org.apache.kafka.clients.admin.AlterConfigsOptions;
import org.apache.kafka.clients.admin.AlterConfigsResult;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.CreatePartitionsOptions;
import org.apache.kafka.clients.admin.CreatePartitionsResult;
import org.apache.kafka.clients.admin.CreateTopicsOptions;
import org.apache.kafka.clients.admin.CreateTopicsResult;
import org.apache.kafka.clients.admin.DescribeConfigsOptions;
import org.apache.kafka.clients.admin.DescribeConfigsResult;
import org.apache.kafka.clients.admin.DescribeTopicsResult;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.ApiException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.PolicyViolationException;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.apache.kafka.common.errors.UnknownServerException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.apache.kafka.common.quota.ClientQuotaAlteration;
import org.apache.kafka.common.quota.ClientQuotaEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Topics and quotas in a set, against a cluster made of its admin client's answers. */
class KafkaSetKindsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final SetPlace PLACE = new SetPlace(CLUSTER, (_, _) -> false);

    private final Admin admin = mock(Admin.class);
    private final KafkaAdminReads reads = mock(KafkaAdminReads.class);
    private final KafkaQuotas quotas = mock(KafkaQuotas.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ClusterFeatureGuard features = mock(ClusterFeatureGuard.class);
    private final KafkaTopicBatches batches = new KafkaTopicBatches(reads);

    /** Topics by name, with the number of partitions. */
    private final Map<String, Integer> topics = new HashMap<>();

    private final Map<String, ConfigEntry> settings = new HashMap<>();
    private final Map<String, RuntimeException> failing = new HashMap<>();
    private final Map<String, RuntimeException> refused = new HashMap<>();
    private final Set<String> validated = new HashSet<>();
    private final Set<String> denied = new HashSet<>();

    @BeforeEach
    void cluster() {
        when(reads.admin(CLUSTER)).thenReturn(admin);
        when(access.holds(eq(CLUSTER), any())).thenAnswer(call -> !denied.contains(call.<String>getArgument(1)));
        when(access.mayAll(eq(CLUSTER), any()))
                .thenAnswer(call -> call.<List<ClusterAccessGuard.Requirement>>getArgument(1).stream()
                        .noneMatch(needed -> denied.contains(needed.permission())));
        when(admin.describeTopics(anyCollection())).thenAnswer(call -> {
            Map<String, KafkaFuture<TopicDescription>> answers =
                    answers(call.<Collection<String>>getArgument(0), this::describe);
            DescribeTopicsResult result = mock(DescribeTopicsResult.class);
            when(result.topicNameValues()).thenReturn(answers);
            return result;
        });
        when(admin.describeConfigs(anyCollection(), any(DescribeConfigsOptions.class)))
                .thenAnswer(call -> {
                    Map<ConfigResource, KafkaFuture<Config>> answers = answers(
                            call.<Collection<ConfigResource>>getArgument(0), _ -> new Config(settings.values()));
                    DescribeConfigsResult result = mock(DescribeConfigsResult.class);
                    when(result.values()).thenReturn(answers);
                    return result;
                });
        when(admin.createTopics(
                        anyCollection(), argThat((CreateTopicsOptions o) -> o != null && o.shouldValidateOnly())))
                .thenAnswer(call -> {
                    Map<String, KafkaFuture<Void>> answers = answers(
                            call.<Collection<NewTopic>>getArgument(0).stream()
                                    .map(NewTopic::name)
                                    .toList(),
                            this::validate);
                    CreateTopicsResult result = mock(CreateTopicsResult.class);
                    when(result.values()).thenReturn(answers);
                    return result;
                });
        when(admin.createPartitions(anyMap(), argThat((CreatePartitionsOptions o) -> o != null && o.validateOnly())))
                .thenAnswer(call -> {
                    Map<String, KafkaFuture<Void>> answers =
                            answers(call.<Map<String, ?>>getArgument(0).keySet(), this::validate);
                    CreatePartitionsResult result = mock(CreatePartitionsResult.class);
                    when(result.values()).thenReturn(answers);
                    return result;
                });
        when(admin.incrementalAlterConfigs(
                        anyMap(), argThat((AlterConfigsOptions o) -> o != null && o.shouldValidateOnly())))
                .thenAnswer(call -> {
                    Map<ConfigResource, KafkaFuture<Void>> answers = answers(
                            call.<Map<ConfigResource, ?>>getArgument(0).keySet(),
                            resource -> validate(resource.name()));
                    AlterConfigsResult result = mock(AlterConfigsResult.class);
                    when(result.values()).thenReturn(answers);
                    return result;
                });
        when(admin.alterClientQuotas(
                        anyCollection(), argThat((AlterClientQuotasOptions o) -> o != null && o.validateOnly())))
                .thenAnswer(call -> {
                    Map<ClientQuotaEntity, KafkaFuture<Void>> answers = answers(
                            call.<Collection<ClientQuotaAlteration>>getArgument(0).stream()
                                    .map(ClientQuotaAlteration::entity)
                                    .toList(),
                            entity -> validate(String.valueOf(entity.entries().get("user"))));
                    AlterClientQuotasResult result = mock(AlterClientQuotasResult.class);
                    when(result.values()).thenReturn(answers);
                    return result;
                });
    }

    private static <K, V> Map<K, KafkaFuture<V>> answers(Collection<K> asked, Function<K, V> answer) {
        Map<K, KafkaFuture<V>> answers = new HashMap<>();
        for (K key : asked) {
            KafkaFutureImpl<V> future = new KafkaFutureImpl<>();
            try {
                future.complete(answer.apply(key));
            } catch (RuntimeException e) {
                future.completeExceptionally(e);
            }
            answers.put(key, future);
        }
        return answers;
    }

    private TopicDescription describe(String name) {
        if (failing.containsKey(name)) {
            throw failing.get(name);
        }
        if (!topics.containsKey(name)) {
            throw new UnknownTopicOrPartitionException("no such topic");
        }
        List<Node> replicas = List.of(new Node(1, "a", 9092), new Node(2, "b", 9092));
        return new TopicDescription(
                name,
                name.startsWith("__"),
                IntStream.range(0, topics.get(name))
                        .mapToObj(i -> new TopicPartitionInfo(i, replicas.getFirst(), replicas, replicas))
                        .toList());
    }

    private Void validate(String name) {
        validated.add(name);
        if (refused.containsKey(name)) {
            throw refused.get(name);
        }
        return null;
    }

    private void setting(String name, String value, ConfigEntry.ConfigSource source, String otherwise) {
        ConfigEntry.ConfigSynonym synonym = mock(ConfigEntry.ConfigSynonym.class);
        when(synonym.source()).thenReturn(ConfigEntry.ConfigSource.DEFAULT_CONFIG);
        when(synonym.value()).thenReturn(otherwise);
        ConfigEntry entry = mock(ConfigEntry.class);
        when(entry.name()).thenReturn(name);
        when(entry.value()).thenReturn(value);
        when(entry.source()).thenReturn(source);
        when(entry.synonyms()).thenReturn(List.of(synonym));
        settings.put(name, entry);
    }

    private List<Planned> planTopics(CreationRules rules, TopicEntry... entries) {
        return new KafkaTopicSetKind(batches, access, features, rules)
                .plan(
                        PLACE,
                        Arrays.stream(entries)
                                .map(entry -> new Declared<>(entry, Set.of()))
                                .toList());
    }

    private Planned planTopic(TopicEntry entry) {
        return planTopics(CreationRulesFixture.none(), entry).getFirst();
    }

    private static TopicEntry topic(String name, Integer partitions, Integer replicas, Map<String, String> settings) {
        return new TopicEntry(name, partitions, replicas, settings);
    }

    private int adminCalls() {
        return mockingDetails(admin).getInvocations().size();
    }

    @Test
    void twoThousandTopicsCostAHandfulOfAdminCalls() {
        setting("retention.ms", "1000", ConfigEntry.ConfigSource.DYNAMIC_TOPIC_CONFIG, "604800000");
        List<TopicEntry> entries = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) {
            if (i % 4 != 0) {
                topics.put("t" + i, 3);
            }
            entries.add(topic("t" + i, i % 4 == 1 ? 3 : 6, null, i % 4 == 2 ? null : Map.of("retention.ms", "2000")));
        }

        List<Planned> planned = planTopics(CreationRulesFixture.none(), entries.toArray(TopicEntry[]::new));

        assertThat(planned.stream().collect(Collectors.groupingBy(Planned::state, Collectors.counting())))
                .isEqualTo(Map.of(SetState.CREATE, 500L, SetState.CHANGE, 1_500L));
        // Names 4, settings 2, creations 1, partitions 2, setting changes 2.
        assertThat(adminCalls()).isEqualTo(11);
    }

    @Test
    void aMissingTopicWouldBeCreatedAsDeclared() {
        Planned planned = planTopic(topic("orders", 6, 2, Map.of("retention.ms", "1000")));

        assertThat(planned.state()).isEqualTo(SetState.CREATE);
        assertThat(planned.operations()).containsExactly("destination.create");
        assertThat(planned.changes())
                .containsExactly(
                        new Change("partitions", null, "6"),
                        new Change("replicationFactor", null, "2"),
                        new Change("settings.retention.ms", null, "1000"));
        assertThat(validated).containsExactly("orders");
    }

    @Test
    void onlyDeclaredFieldsThatDifferAreShown() {
        topics.put("orders", 3);
        setting("cleanup.policy", "compact,delete", ConfigEntry.ConfigSource.DYNAMIC_TOPIC_CONFIG, "delete");
        setting("retention.ms", "1000", ConfigEntry.ConfigSource.DYNAMIC_TOPIC_CONFIG, "604800000");
        setting("retention.bytes", "-1", ConfigEntry.ConfigSource.DEFAULT_CONFIG, "-1");

        Planned same = planTopic(topic("orders", null, 2, Map.of("cleanup.policy", "delete, compact")));
        assertThat(same.state()).isEqualTo(SetState.UNCHANGED);
        assertThat(same.notes()).isEmpty();

        Planned inherited = planTopic(topic("orders", null, null, Map.of("retention.bytes", "-1")));
        assertThat(inherited.state()).isEqualTo(SetState.UNCHANGED);
        assertThat(inherited.notes()).containsExactly(KafkaTopicSetKind.inherited(List.of("retention.bytes")));

        Map<String, String> declared = new HashMap<>();
        declared.put("retention.ms", null);
        declared.put("retention.bytes", null);
        Planned planned = planTopic(topic("orders", 6, null, declared));
        assertThat(planned.state()).isEqualTo(SetState.CHANGE);
        assertThat(planned.changes())
                .containsExactly(
                        new Change("partitions", "3", "6"), new Change("settings.retention.ms", "1000", "604800000"));
        assertThat(planned.operations())
                .containsExactly("destination.increase-partitions", "destination.update-config");
        assertThat(planned.notes()).containsExactly(KafkaTopicSetKind.MORE_PARTITIONS);
    }

    @Test
    void whatKafkaCannotDoIsBlockedWithWhatToDo() {
        topics.put("orders", 6);
        topics.put("__internal", 1);

        assertThat(planTopic(topic("orders", 3, null, null))).satisfies(planned -> {
            assertThat(planned.state()).isEqualTo(SetState.BLOCKED);
            assertThat(planned.reason()).contains("cannot be lowered").contains("leave the field out");
        });
        assertThat(planTopic(topic("orders", null, 3, null)).reason()).contains("replication factor");
        assertThat(planTopic(topic("__internal", 2, null, null)).reason()).contains("internal");
        assertThat(validated).isEmpty();
    }

    @Test
    void theClustersRefusalAndTheInstallationsRulesBlock() {
        topics.put("small", 1);
        refused.put("orders", new PolicyViolationException("names start with a team"));
        Rules four = new Rules(List.of(), false, 4, null, null);

        List<Planned> planned = planTopics(
                CreationRulesFixture.of(four, new KafkaCreationLimits()),
                topic("orders", 2, null, null),
                topic("large", 6, null, null),
                topic("small", 6, null, null));

        assertThat(planned).extracting(Planned::state).containsOnly(SetState.BLOCKED);
        assertThat(planned.getFirst().reason()).contains("names start with a team");
        assertThat(planned.get(1).reason()).contains("4");
        assertThat(planned.getLast().reason()).contains("4");
        assertThat(validated).containsExactly("orders");
    }

    @Test
    void aTopicWithAlmostTheSameNameIsNamedOnlyToWhoMayReadIt() {
        refused.put(
                "orders.eu",
                new InvalidTopicException("Topic 'orders.eu' collides with existing topics: orders_eu, orders.eu_"));
        refused.put("odd", new UnknownServerException("internal.Thing failed for User:app"));

        assertThat(planTopic(topic("orders.eu", 3, null, null)).reason()).contains("orders_eu, orders.eu_");
        assertThat(planTopic(topic("odd", 3, null, null)).reason())
                .contains("UnknownServerException")
                .doesNotContain("Thing", "User:app");

        when(access.mayAll(eq(CLUSTER), any()))
                .thenAnswer(call -> call.<List<ClusterAccessGuard.Requirement>>getArgument(1).stream()
                        .noneMatch(needed -> needed.resource().name().contains("_")));
        Planned hidden = planTopic(topic("orders.eu", 3, null, null));
        assertThat(hidden.state()).isEqualTo(SetState.BLOCKED);
        assertThat(hidden.reason()).contains("dots and underscores").doesNotContain("orders_eu", "orders.eu_");
    }

    @Test
    void whoMayNotCreateATopicGetsTheSameAnswerWhateverTheClusterWouldSay() {
        denied.add(ResourcePermissions.DESTINATION_CREATE);
        refused.put(
                "orders.eu", new InvalidTopicException("Topic 'orders.eu' collides with existing topic: orders_eu"));

        List<Planned> planned = planTopics(
                CreationRulesFixture.none(), topic("orders.eu", 3, null, null), topic("free", 3, null, null));

        assertThat(planned.getFirst()).isEqualTo(planned.getLast());
        assertThat(planned.getFirst().state()).isEqualTo(SetState.CREATE);
        assertThat(planned.getFirst().checked()).isFalse();
        assertThat(planned.getFirst().notes()).contains(KafkaTopicSetKind.NOT_YOURS_TO_CHECK);
        assertThat(validated).isEmpty();
    }

    @Test
    void anAnswerThatIsNotUnderstoodIsAboutItsOwnTopicAndNoAnswerIsAboutAll() {
        refused.put("odd", new ApiException("internal.Thing failed for User:app"));

        assertThat(planTopics(CreationRulesFixture.none(), topic("odd", 3, null, null), topic("free", 3, null, null)))
                .extracting(Planned::state)
                .containsExactly(SetState.BLOCKED, SetState.CREATE);

        refused.put("odd", new TimeoutException("no broker"));
        assertThatThrownBy(() -> planTopic(topic("odd", 3, null, null))).isInstanceOf(BrokerConnectionException.class);
    }

    @Test
    void aLaterKindIsPlannedAfterARefusalOfOneTopic() {
        refused.put("odd", new UnknownServerException("internal.Thing failed for User:app"));
        when(quotas.call(eq(CLUSTER), any())).thenReturn(List.of());

        SetPlan plan = SetPlanners.of(
                        CLUSTER,
                        "east",
                        KafkaModule.SYSTEM,
                        new KafkaTopicSetKind(batches, access, features, CreationRulesFixture.none()),
                        new KafkaQuotaSetKind(quotas, batches, access, features))
                .plan(
                        """
                format: 1
                set: orders
                clusters: [main]
                topics:
                  - { cluster: main, name: odd, partitions: 1 }
                  - { cluster: main, name: free, partitions: 1 }
                quotas:
                  - { cluster: main, entity: { user: app }, limits: { producer_byte_rate: 1 } }
                """,
                        "format: 1\nclusters: { main: { name: east } }\n",
                        new Limits(Duration.ofSeconds(5), Duration.ofSeconds(5)));

        assertThat(plan.items())
                .extracting(SetPlan.Item::name, item -> item.planned().state())
                .containsExactly(
                        tuple("odd", SetState.BLOCKED),
                        tuple("free", SetState.CREATE),
                        tuple("user app", SetState.CREATE));
    }

    @Test
    void aBlockedChangeStillSaysWhichPermissionIsMissing() {
        ConflictException old = new ConflictException(CoreProblems.STALE_PREVIEW, "This cluster is too old.");
        doThrow(old).when(features).require(CLUSTER, ClusterFeatureIds.KAFKA_ACLS);
        when(quotas.call(eq(CLUSTER), any())).thenThrow(old);
        denied.add(ResourcePermissions.ACCESS_RULE_WRITE);
        denied.add(KafkaModule.QUOTA_WRITE);

        assertThat(List.of(
                        planRules(rule("User:app", null, "read")).getFirst(),
                        planQuotas(quota("app", "producer_byte_rate", 1.0)).getFirst()))
                .allSatisfy(planned -> {
                    assertThat(planned.state()).isEqualTo(SetState.BLOCKED);
                    assertThat(planned.allowed()).isFalse();
                    assertThat(planned.missing()).contains(":write");
                });
    }

    @Test
    void aReaderWhoMayNotReadLearnsNotWhetherItExists() {
        topics.put("there", 1);
        denied.add(Permissions.DESTINATION_READ);

        List<Planned> planned =
                planTopics(CreationRulesFixture.none(), topic("there", 3, null, null), topic("missing", 3, null, null));

        assertThat(planned.getFirst()).isEqualTo(planned.getLast());
        assertThat(planned.getFirst().state()).isEqualTo(SetState.UNKNOWN);
        assertThat(planned.getFirst().changes()).isEmpty();
        assertThat(planned.getFirst().missing()).contains(Permissions.DESTINATION_READ);
        assertThat(adminCalls()).isZero();
    }

    @Test
    void aReaderWhoMayNotChangeSeesTheDifferenceAndThePermission() {
        topics.put("there", 1);
        denied.add(ResourcePermissions.DESTINATION_UPDATE);
        denied.add(ResourcePermissions.DESTINATION_CREATE);

        TopicEntry[] entries = {
            topic("there", 3, null, null), topic("missing", 3, null, null), topic("large", 2, null, null)
        };
        topics.put("large", 6);
        refused.put("there", new PolicyViolationException("names start with a team"));

        List<Planned> planned = planTopics(CreationRulesFixture.none(), entries);

        assertThat(planned)
                .extracting(Planned::state)
                .containsExactly(SetState.BLOCKED, SetState.CREATE, SetState.BLOCKED);
        assertThat(planned).extracting(Planned::allowed).containsOnly(false);
        assertThat(planned.getFirst().missing()).contains(ResourcePermissions.DESTINATION_UPDATE);
        assertThat(planned.get(1).missing()).contains(ResourcePermissions.DESTINATION_CREATE);
        // Its text can name what a reader may not see.
        assertThat(planned.getFirst().reason()).contains("policy").doesNotContain("names start with a team");
        assertThat(planned.getLast().reason()).contains("cannot be lowered");
        assertThat(planned).allSatisfy(p -> assertThat(p.changes()).hasSize(1));

        denied.clear();
        assertThat(planTopics(CreationRulesFixture.none(), entries))
                .extracting(Planned::state, Planned::observed, Planned::changes, Planned::operations)
                .isEqualTo(planned.stream()
                        .map(p -> tuple(p.state(), p.observed(), p.changes(), p.operations()))
                        .toList());
    }

    @Test
    void whatTheAccountMayNotDescribeIsUnknownAndNotMissing() {
        failing.put("secret", new TopicAuthorizationException("no"));

        Planned planned = planTopic(topic("secret", 3, null, null));

        assertThat(planned.state()).isEqualTo(SetState.UNKNOWN);
        assertThat(planned.reason()).contains("Describe");
    }

    @Test
    void aClusterThatDoesNotAnswerFailsTheWholeKind() {
        failing.put("orders", new TimeoutException("no broker"));

        assertThatThrownBy(() -> planTopic(topic("orders", 3, null, null)))
                .isInstanceOf(BrokerConnectionException.class);
    }

    @Test
    void settingsASetDoesNotChangeAreNamed() {
        List<String> fields = new ArrayList<>();
        new KafkaTopicSetKind(batches, access, features, CreationRulesFixture.none())
                .check(topic("orders", 1, 1, Map.of("ssl.key", "example", "retention.ms", "1")), (field, message) -> {
                    fields.add(field);
                    assertThat(message).doesNotContain("example");
                });

        assertThat(fields).containsExactly("settings.ssl.key");
    }

    // ---- access rules ------------------------------------------------------------------------------------

    private final KafkaAcls acls = mock(KafkaAcls.class);

    private List<Planned> planRules(AccessRuleEntry... entries) {
        return new KafkaAclSetKind(acls, access, features)
                .plan(
                        PLACE,
                        Arrays.stream(entries)
                                .map(entry -> new Declared<>(entry, Set.of()))
                                .toList());
    }

    private static AccessRuleEntry rule(String principal, String permission, String... operations) {
        return new AccessRuleEntry(principal, "topic", "orders", null, List.of(operations), permission, null);
    }

    @Test
    void accessRulesAreComparedByOperationAndNoneIsTakenAway() {
        when(acls.held(eq(CLUSTER), any()))
                .thenReturn(new KafkaAcls.Held(
                        List.of(
                                rule("User:app", null, "read").acl("read"),
                                rule("User:app", null, "read").acl("write")),
                        false));

        List<Planned> planned = planRules(
                rule("User:app", null, "read"),
                rule("User:app", "allow", "read", "write", "describe"),
                rule("User:app", "deny", "delete"));

        assertThat(planned)
                .extracting(Planned::state)
                .containsExactly(SetState.UNCHANGED, SetState.CHANGE, SetState.CREATE);
        assertThat(planned.getFirst().notes()).singleElement().asString().contains("also has write");
        assertThat(planned.get(1).changes())
                .containsExactly(new Change("operations", "read, write", "describe, read, write"));
        assertThat(planned.getLast().notes()).containsExactly(KafkaAclSetKind.DENY_WINS);
        assertThat(planned.getLast().operations()).containsExactly("access-rule.change");
    }

    @Test
    void anAccessRuleThatCouldNotBeReadIsUnknownAndNotMissing() {
        when(acls.held(eq(CLUSTER), any())).thenReturn(new KafkaAcls.Held(List.of(), true));
        assertThat(planRules(rule("User:app", null, "read")).getFirst().state()).isEqualTo(SetState.UNKNOWN);

        when(acls.held(eq(CLUSTER), any()))
                .thenThrow(new BrokerConnectionException(BrokerConnectionException.Kind.NOT_AUTHORIZED, "no"));
        assertThat(planRules(rule("User:app", null, "read")).getFirst())
                .extracting(Planned::state, Planned::reason)
                .containsExactly(SetState.UNKNOWN, KafkaAcls.ACL_REFUSED);
    }

    @Test
    void accessRulesNeedTheirPermissions() {
        when(acls.held(eq(CLUSTER), any())).thenReturn(new KafkaAcls.Held(List.of(), false));
        denied.add(ResourcePermissions.ACCESS_RULE_WRITE);
        assertThat(planRules(rule("User:app", null, "read")).getFirst()).satisfies(planned -> {
            assertThat(planned.state()).isEqualTo(SetState.CREATE);
            assertThat(planned.missing()).contains(ResourcePermissions.ACCESS_RULE_WRITE);
            assertThat(planned.changes()).hasSize(1);
        });
        denied.add(ResourcePermissions.ACCESS_RULE_READ);
        assertThat(planRules(rule("User:app", null, "read")).getFirst().changes())
                .isEmpty();
    }

    @Test
    void anAccessRuleThatKafkaDoesNotHaveIsNamed() {
        List<String> fields = new ArrayList<>();
        KafkaAclSetKind kind = new KafkaAclSetKind(acls, access, features);
        kind.check(rule("User:app", "maybe", "read", "fly"), (field, _) -> fields.add(field));
        kind.check(rule("app", null, "read"), (field, _) -> fields.add(field));
        kind.check(rule("User:app", null, "idempotent_write"), (field, _) -> fields.add(field));
        assertThat(fields).containsExactly("permission", "operations", "principal", "operations");

        fields.clear();
        kind.check(
                new AccessRuleEntry("User:app", "cluster", "foo", null, List.of("alter"), null, null),
                (field, _) -> fields.add(field));
        kind.check(
                new AccessRuleEntry("User:app", "cluster", "kafka-cluster", null, List.of("alter"), null, null),
                (field, _) -> fields.add(field));
        assertThat(fields).containsExactly("name");
    }

    // ---- quotas ------------------------------------------------------------------------------------------

    private List<Planned> planQuotas(QuotaEntry... entries) {
        return new KafkaQuotaSetKind(quotas, batches, access, features)
                .plan(
                        PLACE,
                        Arrays.stream(entries)
                                .map(entry -> new Declared<>(entry, Set.of()))
                                .toList());
    }

    private static QuotaEntry quota(String user, String limit, Double value) {
        return new QuotaEntry(Collections.singletonMap("user", user), Collections.singletonMap(limit, value));
    }

    @Test
    void quotasAreComparedByLimit() {
        when(quotas.call(eq(CLUSTER), any()))
                .thenReturn(List.of(
                        new ClientQuota(quota("app", "x", 1.0).of(), Map.of("producer_byte_rate", 1048576.0)),
                        new ClientQuota(quota("<default>", "x", 1.0).of(), Map.of("producer_byte_rate", 5.0))));
        refused.put("bad", new PolicyViolationException("too much"));

        List<Planned> planned = planQuotas(
                quota("app", "producer_byte_rate", 1048576.0),
                quota("app", "producer_byte_rate", null),
                quota("app", "consumer_byte_rate", null),
                quota("new", "producer_byte_rate", 2.5),
                quota("<default>", "producer_byte_rate", 6.0),
                quota("bad", "producer_byte_rate", 1.0));

        assertThat(planned)
                .extracting(Planned::state)
                .containsExactly(
                        SetState.UNCHANGED,
                        SetState.CHANGE,
                        SetState.UNCHANGED,
                        SetState.CREATE,
                        SetState.CHANGE,
                        SetState.BLOCKED);
        assertThat(planned.get(1).changes()).containsExactly(new Change("limits.producer_byte_rate", "1048576", null));
        assertThat(planned.get(3).changes()).containsExactly(new Change("limits.producer_byte_rate", null, "2.5"));
        assertThat(planned.get(4).notes()).containsExactly(KafkaQuotas.DEFAULT_NOTE);
        assertThat(planned.get(5).reason()).contains("too much");
        assertThat(adminCalls()).isEqualTo(1);
    }

    @Test
    void quotasNeedTheirPermissionsAndTheFeature() {
        when(quotas.call(eq(CLUSTER), any())).thenReturn(List.of());
        doThrow(new ConflictException(CoreProblems.STALE_PREVIEW, "This cluster is too old."))
                .when(features)
                .require(CLUSTER, ClusterFeatureIds.KAFKA_QUOTAS_MANAGE);
        QuotaEntry entry = quota("app", "producer_byte_rate", 1.0);

        assertThat(planQuotas(entry).getFirst())
                .extracting(Planned::state, Planned::reason)
                .containsExactly(SetState.BLOCKED, "This cluster is too old.");
        denied.add(KafkaModule.QUOTA_WRITE);
        assertThat(planQuotas(entry).getFirst()).satisfies(planned -> {
            assertThat(planned.reason()).isEqualTo("This cluster is too old.");
            assertThat(planned.missing()).contains(KafkaModule.QUOTA_WRITE);
        });
        denied.add(KafkaModule.QUOTA_READ);
        assertThat(planQuotas(entry).getFirst())
                .extracting(Planned::state, planned -> planned.changes().size())
                .containsExactly(SetState.UNKNOWN, 0);
        assertThat(validated).isEmpty();
    }

    @Test
    void aQuotaThatKafkaDoesNotHaveIsNamed() {
        List<String> fields = new ArrayList<>();
        KafkaQuotaSetKind kind = new KafkaQuotaSetKind(quotas, batches, access, features);
        kind.check(
                new QuotaEntry(Map.of("ip", "10.0.0.1", "user", "app"), Map.of("producer_byte_rate", 1.0)),
                (field, _) -> fields.add(field));
        kind.check(
                new QuotaEntry(Map.of("group", "a", "user", " "), Map.of("consumer_byte_rate", -1.0)),
                (field, _) -> fields.add(field));

        assertThat(fields)
                .containsExactlyInAnyOrder(
                        "entity",
                        "limits.producer_byte_rate",
                        "entity.group",
                        "entity.user",
                        "limits.consumer_byte_rate");

        fields.clear();
        kind.check(quota(null, "producer_byte_rate", 1.0), (field, _) -> fields.add(field));
        assertThat(fields).containsExactly("entity.user");
    }
}
