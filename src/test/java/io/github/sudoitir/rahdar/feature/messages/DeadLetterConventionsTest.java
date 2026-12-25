package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.DeadLetterRuleParams;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.NameOrigin;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.Rule;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.RuleChange;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity.Key;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionRepository;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingRepository;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterRuleEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterRuleRepository;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRule;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRulePreview;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames.Name;
import io.github.sudoitir.rahdar.support.NoApprovalGate;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The naming rules: the twelve built-ins, the grammar, matching, the origin from the name and the rule store (ADR-0273). */
class DeadLetterConventionsTest {

    private final UUID cluster = UUID.randomUUID();
    private final DeadLetterRuleRepository rules = mock(DeadLetterRuleRepository.class);
    private final DeadLetterMappingRepository mappings = mock(DeadLetterMappingRepository.class);
    private final DeadLetterExclusionRepository exclusions = mock(DeadLetterExclusionRepository.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final AuditService audit = mock(AuditService.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final DestinationNames names = mock(DestinationNames.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final DeadLetterCache deadLetters = mock(DeadLetterCache.class);
    private final ResourceFilter readable = mock(ResourceFilter.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final OperationGate gate = NoApprovalGate.operationGate();
    private final DeadLetterConventions conventions = new DeadLetterConventions(
            rules,
            mappings,
            exclusions,
            access,
            actors,
            audit,
            kinds,
            extensions,
            names,
            permissions,
            deadLetters,
            gate,
            new AuditedChange(audit, new TransactionTemplate(mock(PlatformTransactionManager.class))));

    private final List<DeadLetterRuleEntity> stored = new ArrayList<>();

    {
        when(actors.resolve()).thenReturn(new Actor("alice", null, null, UUID.randomUUID(), null));
        when(kinds.partitioned(any(), any())).thenReturn(true);
        when(extensions.forCluster(cluster, DeadLetterTopics.class))
                .thenReturn(Optional.of(mock(DeadLetterTopics.class)));
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(event);
        when(rules.findByClusterIdOrderByCreatedAtAsc(cluster)).thenReturn(stored);
        when(rules.save(any())).thenAnswer(call -> {
            DeadLetterRuleEntity row = call.getArgument(0);
            if (row.getId() == null) {
                ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
            }
            return row;
        });
        when(permissions.filter(cluster, ResourceType.DESTINATION)).thenReturn(readable);
        when(readable.readable(any())).thenReturn(true);
        when(deadLetters.of(cluster))
                .thenReturn(new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.DESTINATIONS));
        when(names.status(cluster)).thenReturn(new DestinationNames.Status(Instant.now(), null));
    }

    private DeadLetterRuleEntity custom(String pattern) {
        DeadLetterRuleEntity row = DeadLetterRuleEntity.custom(cluster, pattern, "bob");
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    private Name topic(String name) {
        return new Name(cluster, "kafka.topic", "topic", name);
    }

    private void named(String... topics) {
        when(names.ofCluster(cluster))
                .thenReturn(Arrays.stream(topics).map(this::topic).toList());
    }

    private List<DeadLetterConventions.Match> matched(String... topics) {
        return conventions.matches(
                cluster, Arrays.stream(topics).map(this::topic).toList());
    }

    private static String message(Throwable e) {
        assertThat(e).isInstanceOf(DeadLetterMappingException.class);
        DeadLetterMappingException refused = (DeadLetterMappingException) e;
        assertThat(refused.type()).isEqualTo(MessagesProblems.INVALID_DEAD_LETTER_RULE);
        assertThat(refused.field()).isEqualTo("pattern");
        return refused.getMessage();
    }

    @ParameterizedTest
    @CsvSource({
        "orders.dlq,orders.dlqx,{origin}.dlq",
        "orders-dlq,orders.dlq-x,{origin}-dlq",
        "orders_dlq,orders-dlq_x,{origin}_dlq",
        "dlq.orders,xdlq.orders,dlq.{origin}",
        "dlq-orders,dlq_orders,dlq-{origin}",
        "orders.dlt,orders.dlt.x,{origin}.dlt",
        "orders-dlt,orders-dltx,{origin}-dlt",
        "orders_dlt,orders_dlx,{origin}_dlt",
        "orders.deadletter,orders.dead.letter,{origin}.deadletter",
        "orders-dead-letter,orders-dead_letter,{origin}-dead-letter",
        "orders.dead-letter,orders.deadletters,{origin}.dead-letter",
        "error.orders.billing,error.orders,error.{origin}.{group}"
    })
    void everyBuiltInRuleMatchesItsNameAndNotANearMissWithTheOriginFound(
            String positive, String negative, String pattern) {
        List<DeadLetterConventions.Match> found = matched(positive, negative, "orders");

        assertThat(found).hasSize(1);
        assertThat(found.getFirst().name()).isEqualTo(positive);
        assertThat(found.getFirst().rule().pattern()).isEqualTo(pattern);
        assertThat(found.getFirst().rule().builtin()).isTrue();
        assertThat(found.getFirst().topic()).isEqualTo("kafka.topic/" + positive);
    }

    @Test
    void theOriginIsTheTopicTheNameGivesWhenItExistsAndUnknownWhenItDoesNot() {
        assertThat(matched("orders.dlq", "orders").getFirst().origin()).isEqualTo("kafka.topic/orders");
        assertThat(matched("ghost.dlq").getFirst().origin()).isNull();
        assertThat(matched("ghost.dlq").getFirst().originName()).isEqualTo("ghost");
    }

    @Test
    void anOriginIsFoundByExactNameThenBySingleCaseInsensitiveMatchAndNeverWhenAmbiguous() {
        assertThat(matched("ORDERS.DLQ", "orders").getFirst().origin()).isEqualTo("kafka.topic/orders");
        assertThat(matched("Orders.dlq", "Orders", "orders").getFirst().origin())
                .isEqualTo("kafka.topic/Orders");
        assertThat(matched("ORDERS.dlq", "Orders", "orders").getFirst().origin())
                .isNull();
    }

    @Test
    void theGroupPlaceholderIsMatchedAndIgnoredAndTheOriginKeepsItsDots() {
        List<DeadLetterConventions.Match> found = matched("error.orders.v2.billing", "orders.v2");

        assertThat(found).hasSize(1);
        assertThat(found.getFirst().originName()).isEqualTo("orders.v2");
        assertThat(found.getFirst().origin()).isEqualTo("kafka.topic/orders.v2");
    }

    @Test
    void kafkasInternalTopicsAreNeverCandidatesAndNeitherIsAKindThatIsNotALog() {
        assertThat(matched("__consumer_offsets.dlq", "__x-dlq")).isEmpty();
        when(kinds.partitioned(cluster, "kafka.group")).thenReturn(false);

        assertThat(conventions.matches(cluster, List.of(new Name(cluster, "kafka.group", "group", "orders.dlq"))))
                .isEmpty();
    }

    @Test
    void theFirstEnabledRuleThatMatchesWinsAndNamesTheRow() {
        List<DeadLetterConventions.Match> found = matched("dlq.orders.dlq");

        assertThat(found).singleElement().satisfies(m -> {
            assertThat(m.rule().pattern()).isEqualTo("{origin}.dlq");
            assertThat(m.originName()).isEqualTo("dlq.orders");
        });
    }

    @Test
    void aSwitchedOffBuiltInMatchesNothingAndTheNextRuleCanTakeTheName() {
        stored.add(DeadLetterRuleEntity.override(cluster, "origin.dlq", false, "bob"));

        assertThat(matched("orders.dlq")).isEmpty();
        assertThat(matched("dlq.orders.dlq"))
                .singleElement()
                .satisfies(m -> assertThat(m.rule().pattern()).isEqualTo("dlq.{origin}"));
    }

    @Test
    void aCustomRuleMatchesAfterTheBuiltInsAndAnOffRuleDoesNot() {
        DeadLetterRuleEntity custom = custom("{origin}.failed");
        stored.add(custom);

        assertThat(matched("orders.failed")).singleElement().satisfies(m -> {
            assertThat(m.rule().pattern()).isEqualTo("{origin}.failed");
            assertThat(m.rule().builtin()).isFalse();
        });

        custom.enabled(false);
        assertThat(matched("orders.failed")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{origin}{group}.x|Put at least one character between {origin} and {group}.",
                "{group}{origin}.x|Put at least one character between {origin} and {group}.",
                ".dlq|Use {origin} once, where the original topic's name goes.",
                "{origin}.{origin}.dlq|Use {origin} once, where the original topic's name goes.",
                "{origin}.{group}.{group}|Use {group} at most once.",
                "{origin}|Add the characters that make it a dead-letter topic's name, such as .dlq.",
                "{origin}.dl q|Use only letters, digits, dots, hyphens, underscores, {origin} and {group}.",
                "(.*)+{origin}|Use only letters, digits, dots, hyphens, underscores, {origin} and {group}.",
                "{Origin}.dlq|Use only letters, digits, dots, hyphens, underscores, {origin} and {group}."
            })
    void everyGrammarMessageIsRaisedOnThePatternField(String pattern, String expected) {
        assertThat(message(catchThrowable(() -> DeadLetterConventions.validate(pattern))))
                .isEqualTo(expected);
    }

    @Test
    void aPatternOf121CharactersIsRefusedAndOneOf120IsKept() {
        String body = "a".repeat(120 - "{origin}".length());

        DeadLetterConventions.validate("{origin}" + body);
        assertThat(message(catchThrowable(() -> DeadLetterConventions.validate("{origin}" + body + "a"))))
                .isEqualTo("Keep the pattern to 120 characters.");
    }

    @Test
    void aLongCandidateIsMatchedWithoutBacktrackingTrouble() {
        List<Name> long10k = List.of(
                topic("a".repeat(10_000)),
                topic("error." + ".".repeat(10_000)),
                topic("error." + "a.".repeat(5_000)),
                topic("a.".repeat(5_000) + "dl"));

        long start = System.nanoTime();
        conventions.matches(cluster, long10k);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(50));
    }

    // ---- a re-drive's origin from the name --------------------------------

    @Test
    void aMatchedTopicWhoseOriginExistsGivesItsOriginAndThePattern() {
        named("orders", "orders.dlq");

        assertThat(conventions.nameOrigin(cluster, "kafka.topic/orders.dlq"))
                .contains(new NameOrigin("kafka.topic/orders", "{origin}.dlq"));
    }

    @Test
    void noNameOriginWhenTheTopicIsMappedExcludedUnmatchedOrItsOriginIsMissing() {
        named("orders", "orders.dlq", "ghost.dlq", "plain");
        assertThat(conventions.nameOrigin(cluster, "kafka.topic/plain")).isEmpty();
        assertThat(conventions.nameOrigin(cluster, "kafka.topic/ghost.dlq")).isEmpty();
        assertThat(conventions.nameOrigin(cluster, "not a topic id")).isEmpty();

        when(exclusions.existsById(new Key(cluster, "kafka.topic/orders.dlq"))).thenReturn(true);
        assertThat(conventions.nameOrigin(cluster, "kafka.topic/orders.dlq")).isEmpty();

        when(exclusions.existsById(new Key(cluster, "kafka.topic/orders.dlq"))).thenReturn(false);
        when(mappings.findByClusterIdAndDeadLetter(cluster, "kafka.topic/orders.dlq"))
                .thenReturn(
                        Optional.of(new DeadLetterMappingEntity(cluster, "kafka.topic/orders.dlq", List.of(), "bob")));
        assertThat(conventions.nameOrigin(cluster, "kafka.topic/orders.dlq")).isEmpty();
    }

    // ---- the store ---------------------------------------------------------

    @Test
    void theListHasTheBuiltInsInOrderThenTheClustersOwnWithTheTopicsEachClaims() {
        stored.add(custom("{origin}.failed"));
        stored.add(DeadLetterRuleEntity.override(cluster, "origin.dlt", false, "bob"));
        named("orders", "orders.dlq", "orders-dlq", "orders.failed", "hidden.dlq");
        when(readable.readable("hidden.dlq")).thenReturn(false);

        List<DeadLetterRule> listed = conventions.list(cluster);

        assertThat(listed).hasSize(13);
        assertThat(listed.getFirst().id()).isEqualTo("builtin:origin.dlq");
        assertThat(listed.getFirst().matches()).isEqualTo(1);
        assertThat(listed.getFirst().convention()).isEqualTo("Common");
        assertThat(listed.get(1).matches()).isEqualTo(1);
        assertThat(listed.get(5).enabled()).isFalse();
        assertThat(listed.get(11).convention()).isEqualTo("Spring Cloud Stream");
        assertThat(listed.getLast().pattern()).isEqualTo("{origin}.failed");
        assertThat(listed.getLast().builtin()).isFalse();
        assertThat(listed.getLast().createdBy()).isEqualTo("bob");
        assertThat(listed.getLast().matches()).isEqualTo(1);
        verify(access).requireVisible(cluster);
    }

    @Test
    void theMatchCountIsNullWhenTheTopicNamesWereNeverListed() {
        when(names.status(cluster)).thenReturn(new DestinationNames.Status(null, null));

        assertThat(conventions.list(cluster))
                .allSatisfy(r -> assertThat(r.matches()).isNull());
    }

    @Test
    void addingARuleIsAuditedBeforeItIsSavedAndComesBackSwitchedOn() {
        DeadLetterRule added = conventions.add(cluster, "{origin}.failed");

        assertThat(added.pattern()).isEqualTo("{origin}.failed");
        assertThat(added.enabled()).isTrue();
        assertThat(added.builtin()).isFalse();
        assertThat(added.createdBy()).isEqualTo("alice");
        verify(access).requireClusterOrForbid(cluster, MessagePermissions.DEAD_LETTER_MANAGE);
        verify(audit)
                .begin(
                        any(),
                        eq(DeadLetterConventions.RULE_SET),
                        any(),
                        eq("{origin}.failed"),
                        eq(cluster),
                        any(),
                        eq(Map.of("change", "add", "pattern", "{origin}.failed")),
                        eq(false));
        verify(audit).succeed(event, 1);
    }

    @Test
    void aFailedSaveIsAuditedAsFailed() {
        doThrow(new IllegalStateException("db")).when(rules).save(any());

        assertThatThrownBy(() -> conventions.add(cluster, "{origin}.failed")).isInstanceOf(IllegalStateException.class);

        verify(audit).fail(event, "IllegalStateException");
    }

    @Test
    void aCallerWhoMayNotManageAddsNothingAndLeavesNoAuditRow() {
        doThrow(new ResourceForbiddenException(
                        MessagePermissions.DEAD_LETTER_MANAGE, "cluster", cluster.toString(), "no"))
                .when(access)
                .requireClusterOrForbid(cluster, MessagePermissions.DEAD_LETTER_MANAGE);

        assertThatThrownBy(() -> conventions.add(cluster, "{origin}.failed"))
                .isInstanceOf(ResourceForbiddenException.class);

        verify(rules, never()).save(any());
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void aDuplicateOfABuiltInOrOfAnEarlierRuleIsAConflictIgnoringCase() {
        stored.add(custom("{origin}.failed"));

        ConflictException builtIn = (ConflictException) catchThrowable(() -> conventions.add(cluster, "{origin}.DLQ"));
        ConflictException custom =
                (ConflictException) catchThrowable(() -> conventions.add(cluster, "{origin}.FAILED"));

        assertThat(builtIn.type()).isEqualTo(MessagesProblems.INVALID_DEAD_LETTER_RULE);
        assertThat(builtIn.getMessage()).isEqualTo("That rule already exists.");
        assertThat(custom.getMessage()).isEqualTo("That rule already exists.");
        verify(rules, never()).save(any());
    }

    @Test
    void theFiftyFirstRuleOfAClusterIsAConflict() {
        for (int i = 0; i < 50; i++) {
            stored.add(custom("{origin}.f" + i));
        }

        ConflictException e = (ConflictException) catchThrowable(() -> conventions.add(cluster, "{origin}.more"));

        assertThat(e.getMessage()).isEqualTo("A cluster keeps at most 50 rules of its own. Remove one first.");
        verify(rules, never()).save(any());
    }

    @Test
    void switchingABuiltInOffStoresAnOverrideAndSwitchingItToTheStateItHasDoesNothing() {
        DeadLetterRule same = conventions.switchRule(cluster, "builtin:origin.dlq", true);
        assertThat(same.enabled()).isTrue();
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());

        DeadLetterRule off = conventions.switchRule(cluster, "builtin:origin.dlq", false);

        assertThat(off.enabled()).isFalse();
        verify(rules).save(any(DeadLetterRuleEntity.class));
        verify(audit)
                .begin(
                        any(),
                        eq(DeadLetterConventions.RULE_SET),
                        any(),
                        any(),
                        eq(cluster),
                        any(),
                        eq(Map.of("change", "disable", "ruleId", "builtin:origin.dlq", "pattern", "{origin}.dlq")),
                        eq(false));
        verify(audit).succeed(event, 1);
    }

    @Test
    void switchingACustomRuleChangesItsRow() {
        DeadLetterRuleEntity custom = custom("{origin}.failed");
        stored.add(custom);
        UUID id = UUID.randomUUID();
        ReflectionTestUtils.setField(custom, "id", id);
        when(rules.findWithLockById(id)).thenReturn(Optional.of(custom));

        DeadLetterRule off = conventions.switchRule(cluster, id.toString(), false);

        assertThat(off.enabled()).isFalse();
        assertThat(custom.isEnabled()).isFalse();
        verify(rules).save(custom);
    }

    @Test
    void anUnknownRuleIsNotFoundWhetherItSwitchesOrIsRemoved() {
        assertThatThrownBy(() -> conventions.switchRule(cluster, "builtin:nope", false))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> conventions.remove(cluster, UUID.randomUUID().toString()))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> conventions.remove(cluster, "garbage")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aBuiltInCannotBeRemovedButACustomRuleCanAndItIsAudited() {
        ConflictException e =
                (ConflictException) catchThrowable(() -> conventions.remove(cluster, "builtin:origin.dlq"));
        assertThat(e.getMessage()).isEqualTo("A built-in rule can be switched off, not removed.");
        assertThat(e.type()).isEqualTo(MessagesProblems.INVALID_DEAD_LETTER_RULE);

        DeadLetterRuleEntity custom = custom("{origin}.failed");
        UUID id = UUID.randomUUID();
        ReflectionTestUtils.setField(custom, "id", id);
        stored.add(custom);

        when(rules.findWithLockById(id)).thenReturn(Optional.of(custom));

        conventions.remove(cluster, id.toString());

        verify(rules).delete(custom);
        verify(audit).succeed(event, 1);
    }

    @Test
    void aClusterWhoseSystemHasNoDeadLetterTopicsAnswersUnavailableOnSystem() {
        UUID artemis = UUID.randomUUID();
        when(extensions.forCluster(artemis, DeadLetterTopics.class)).thenReturn(Optional.empty());

        ConflictException e = (ConflictException) catchThrowable(() -> conventions.list(artemis));
        assertThat(e.type()).isEqualTo(BrokerProblems.UNAVAILABLE_ON_SYSTEM);
        assertThatThrownBy(() -> conventions.add(artemis, "{origin}.failed")).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> conventions.preview(artemis, "{origin}.failed"))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void aPreviewListsTheTopicsThePatternMatchesThatTheCallerMayReadAndSaysHowEachIsListed() {
        named(
                "orders",
                "orders.failed",
                "billing.failed",
                "secret.failed",
                "plain",
                "old.failed",
                "mine.failed",
                "x.failed");
        when(readable.readable("secret.failed")).thenReturn(false);
        when(exclusions.findByCluster(cluster))
                .thenReturn(List.of(new DeadLetterExclusionEntity(cluster, "kafka.topic/old.failed", "bob")));
        when(mappings.findByClusterIdOrderByDeadLetterAsc(cluster))
                .thenReturn(List.of(new DeadLetterMappingEntity(cluster, "kafka.topic/mine.failed", List.of(), "bob")));
        when(deadLetters.of(cluster))
                .thenReturn(new DeadLetterCache.Entry(
                        Map.of("x.failed", "dead-letter"), null, null, DeadLetterCache.Kept.DESTINATIONS));

        DeadLetterRulePreview preview = conventions.preview(cluster, "{origin}.failed");

        assertThat(preview.total()).isEqualTo(5);
        assertThat(preview.matches())
                .extracting(m -> m.name())
                .containsExactly("billing.failed", "mine.failed", "old.failed", "orders.failed", "x.failed");
        assertThat(preview.matches())
                .extracting(m -> m.listedAs())
                .containsExactly(null, "operator", "excluded", null, "broker");
        assertThat(preview.matches().get(3).origin()).isEqualTo("kafka.topic/orders");
        assertThat(preview.matches().getFirst().origin()).isNull();
    }

    @Test
    void aPreviewShowsAtMostTwentyAndCountsEveryMatch() {
        String[] many = new String[30];
        for (int i = 0; i < many.length; i++) {
            many[i] = "t" + i + ".failed";
        }
        named(many);

        DeadLetterRulePreview preview = conventions.preview(cluster, "{origin}.failed");

        assertThat(preview.total()).isEqualTo(30);
        assertThat(preview.matches()).hasSize(20);
    }

    @Test
    void aPreviewOfAnInvalidPatternIsRefusedOnThePatternField() {
        assertThat(message(catchThrowable(() -> conventions.preview(cluster, "nonsense"))))
                .isEqualTo("Use {origin} once, where the original topic's name goes.");
    }

    @Test
    void theEnabledCountIsBuiltInsPlusOwnRulesSwitchedOn() {
        stored.add(DeadLetterRuleEntity.override(cluster, "origin.dlq", false, "bob"));
        stored.add(custom("{origin}.failed"));

        List<Rule> all = conventions.effective(cluster);

        assertThat(DeadLetterConventions.enabled(all)).isEqualTo(12);
    }

    @Test
    void aRulePassesTheGateOnceAndOneAlreadyInThatStateDoesNot() {
        conventions.switchRule(cluster, "builtin:origin.dlq", true);
        verify(gate, never()).run(any(), any());

        conventions.switchRule(cluster, "builtin:origin.dlq", false);

        ArgumentCaptor<Operation> operation = ArgumentCaptor.forClass(Operation.class);
        verify(gate).run(operation.capture(), any());
        assertThat(operation.getValue().params())
                .isEqualTo(new DeadLetterRuleParams(cluster, RuleChange.DISABLE, "builtin:origin.dlq", "{origin}.dlq"));
    }

    @Test
    void aRuleAddedOrRemovedSinceTheRequestIsADifferentStateAndIsRefusedWhenItRuns() {
        DeadLetterRuleParams add = conventions.planAdd(cluster, "{origin}.failed");
        assertThat(conventions.stateNow(add)).isEqualTo("absent");
        DeadLetterRuleEntity row = custom("{origin}.failed");
        stored.add(row);
        assertThat(conventions.stateNow(add)).isEqualTo("on");
        assertThatThrownBy(() -> conventions.replay(add)).isInstanceOf(ConflictException.class);

        DeadLetterRuleParams remove =
                conventions.planRemove(cluster, row.getId().toString());
        stored.clear();
        assertThat(conventions.stateNow(remove)).isEqualTo("absent");
        assertThatThrownBy(() -> conventions.replay(remove)).isInstanceOf(NotFoundException.class);

        verify(rules, never()).save(any());
        verify(rules, never()).delete(any());
    }

    @Test
    void theApproverReadsHowManyTopicsARuleMatchesOrThatItIsNotKnown() {
        named("orders", "orders.failed");
        DeadLetterRuleParams add = conventions.planAdd(cluster, "{origin}.failed");
        assertThat(conventions.matchesNow(add)).contains("matches 1 topics");

        when(names.status(cluster)).thenReturn(new DestinationNames.Status(null, null));
        assertThat(conventions.matchesNow(add)).contains("not known");
    }

    @Test
    void theStateAndTheReplayAreForWhoManagesTheRules() {
        DeadLetterRuleParams add = conventions.planAdd(cluster, "{origin}.failed");
        doThrow(new ResourceForbiddenException(
                        MessagePermissions.DEAD_LETTER_MANAGE, "cluster", cluster.toString(), "no"))
                .when(access)
                .requireClusterOrForbid(cluster, MessagePermissions.DEAD_LETTER_MANAGE);

        assertThatThrownBy(() -> conventions.stateNow(add)).isInstanceOf(ResourceForbiddenException.class);
        assertThatThrownBy(() -> conventions.replay(add)).isInstanceOf(ResourceForbiddenException.class);
        verify(gate, never()).run(any(), any());
    }
}
