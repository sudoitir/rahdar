package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterDestination;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterDestinations;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlProblem;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.ListGaps;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The dead-letter view answers from the discovery cache and never reads the brokers' settings. */
class DlqServiceTest {

    private final UUID clusterId = UUID.randomUUID();
    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final ClusterDirectory nodes = mock(ClusterDirectory.class);
    private final DeadLetterCache cache = mock(DeadLetterCache.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final DeadLetterDestinations own = mock(DeadLetterDestinations.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final DeadLetterMappings mappings = mock(DeadLetterMappings.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final DestinationNames names = mock(DestinationNames.class);
    private final DeadLetterConventions conventions = mock(DeadLetterConventions.class);
    private final DeadLetterExclusions exclusions = mock(DeadLetterExclusions.class);
    private final DeadLetterProbes probes = mock(DeadLetterProbes.class);
    private final ResourceFilter everything = mock(ResourceFilter.class);
    private final ListGaps gaps = mock(ListGaps.class);
    private DlqService service;

    private static KindInfo kind(String id, ResourceClass resourceClass, String singular) {
        return new KindInfo(KindId.of(id), new KindName(singular, singular + "s"), resourceClass, null);
    }

    @BeforeEach
    void setUp() {
        service = new DlqService(
                snapshots,
                nodes,
                cache,
                kinds,
                mock(ClusterAccessGuard.class),
                permissions,
                mappings,
                extensions,
                names,
                conventions,
                exclusions,
                probes,
                gaps);
        when(everything.readable(any())).thenReturn(true);
        when(permissions.filter(eq(clusterId), any(ResourceType.class))).thenReturn(everything);
        when(nodes.nodes(clusterId)).thenReturn(List.of());
        when(snapshots.forCluster(clusterId)).thenReturn(List.of());
        KindInfo address = kind("artemis.address", ResourceClass.DESTINATION, "address");
        KindInfo queue = kind("artemis.queue", ResourceClass.SUBSCRIPTION, "queue");
        when(kinds.registered(clusterId)).thenReturn(List.of(address, queue));
    }

    @Test
    void theAddressesComeFromTheCacheAndNoSettingsAreReadFromABroker() {
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(
                        Map.of("custom.dla", "dead-letter"), Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isTrue();
        assertThat(view.destinations()).singleElement().satisfies(d -> {
            assertThat(d.name()).isEqualTo("custom.dla");
            assertThat(d.purpose()).isEqualTo("dead-letter");
            assertThat(d.kind()).isEqualTo("artemis.address");
        });
        verify(own, never()).defaults(any(), any());
        // Kinds come from what the replicas registered, never from a broker connection.
        verify(kinds, never()).catalogue(any());
    }

    @Test
    void aQueueListThatIsShortMakesTheDeadLettersShort() {
        ListGap refused = ListGap.missing("broker-1 does not let this account list its queues");
        when(gaps.of(clusterId, "SUBSCRIPTION", List.of())).thenReturn(List.of(refused));
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(
                        Map.of("custom.dla", "dead-letter"), Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));

        assertThat(service.view(clusterId).gaps()).containsExactly(refused);
    }

    @Test
    void aNodeThatWasNeverReadLeavesItsDeadLettersOut() {
        ClusterNode silent = mock(ClusterNode.class);
        when(silent.getName()).thenReturn("broker-2");
        when(silent.getActive()).thenReturn(null);
        when(silent.getManagementUrl()).thenReturn("http://broker-2");
        when(silent.getLastError()).thenReturn("refused");
        when(silent.getLastErrorKind()).thenReturn(BrokerConnectionException.Kind.UNREACHABLE);
        ClusterNode unmanaged = mock(ClusterNode.class);
        when(unmanaged.getName()).thenReturn("broker-3");
        when(unmanaged.getActive()).thenReturn(null);
        when(unmanaged.getUrlProblem()).thenReturn(ManagementUrlProblem.NO_PATTERN);
        when(nodes.nodes(clusterId)).thenReturn(List.of(silent, unmanaged));
        when(gaps.of(eq(clusterId), eq("SUBSCRIPTION"), any())).thenAnswer(call -> call.getArgument(2));
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(
                        Map.of("custom.dla", "dead-letter"), Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));

        assertThat(service.view(clusterId).gaps())
                .containsExactly(
                        ListGap.missing("broker-3 has no management address. Its queues are missing."),
                        ListGap.missing("broker-2 did not answer. Its queues are missing."));
    }

    @Test
    void settingsThatWereNeverReadAreUnavailableAndNothingIsInferredFromNames() {
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(
                        Map.of(), null, "No node answers.", DeadLetterCache.Kept.DESTINATIONS));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isFalse();
        assertThat(view.destinations()).isEmpty();
        verify(own, never()).defaults(any(), any());
    }

    @Test
    void aSystemWithoutDeadLetterDestinationsHasNothingToShow() {
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.NOWHERE));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isFalse();
        assertThat(view.destinations()).isEmpty();
        verifyNoInteractions(own);
    }

    @Test
    void anOperatorMappingIsListedWithItsSourceAndAnUnmappedBrokerDeclarationIsNot() {
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(
                        Map.of("declared.dlt", "dead-letter"), Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));
        DeadLetterMappingEntity mapping = new DeadLetterMappingEntity(
                clusterId, "artemis.address/mapped.dlt", List.of("artemis.address/orders"), "operator");
        when(mappings.entities(clusterId)).thenReturn(List.of(mapping));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.destinations())
                .extracting(d -> d.name() + ":" + d.source() + ":" + d.origins())
                .containsExactlyInAnyOrder("declared.dlt:broker:[]", "mapped.dlt:operator:[artemis.address/orders]");
    }

    @Test
    void aQueueDeadLetterDestinationIsListedAsTheSubscriptionItIsWithItsDepth() {
        when(kinds.registered(clusterId))
                .thenReturn(List.of(
                        kind("activemq.topic", ResourceClass.DESTINATION, "topic"),
                        kind("activemq.queue", ResourceClass.SUBSCRIPTION, "queue")));
        when(own.resourceClass()).thenReturn(ResourceClass.SUBSCRIPTION);
        when(extensions.forCluster(clusterId, DeadLetterDestinations.class)).thenReturn(Optional.of(own));
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(
                        Map.of("ActiveMQ.DLQ", "dead-letter"), Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));
        UUID node = UUID.randomUUID();
        when(snapshots.forCluster(clusterId))
                .thenReturn(List.of(new QueueSnapshot(
                        clusterId,
                        node,
                        "ActiveMQ.DLQ",
                        null,
                        null,
                        true,
                        false,
                        Instant.now(),
                        2L,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        "activemq.queue",
                        Map.of())));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.destinations()).singleElement().satisfies(d -> {
            assertThat(d.id()).isEqualTo("activemq.queue/ActiveMQ.DLQ");
            assertThat(d.kind()).isEqualTo("activemq.queue");
            assertThat(d.depth()).isEqualTo(2L);
            assertThat(d.subscriptions()).singleElement().satisfies(s -> {
                assertThat(s.id()).isEqualTo("activemq.queue/ActiveMQ.DLQ");
                assertThat(s.destination()).isNull();
                assertThat(s.totalDepth()).isEqualTo(2L);
            });
        });
    }

    // ---- a log system (Kafka): declarations, mappings and naming rules in one list (ADR-0273) --------------------

    private static final String TOPIC = "kafka.topic/";

    private void kafka() {
        when(kinds.registered(clusterId)).thenReturn(List.of(kind("kafka.topic", ResourceClass.DESTINATION, "topic")));
        when(extensions.forCluster(clusterId, DeadLetterTopics.class))
                .thenReturn(Optional.of(mock(DeadLetterTopics.class)));
        when(kinds.partitioned(any(), any())).thenReturn(false);
        when(names.status(clusterId)).thenReturn(new DestinationNames.Status(Instant.now(), null));
        when(cache.of(clusterId))
                .thenReturn(
                        new DeadLetterCache.Entry(Map.of(), Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));
    }

    private static DeadLetterConventions.Match match(String name, String pattern, String origin) {
        DeadLetterConventions.Rule rule =
                new DeadLetterConventions.Rule("builtin:x", pattern, true, true, "Common", null, null, null, 1);
        return new DeadLetterConventions.Match("kafka.topic", name, rule, "orders", origin);
    }

    private DeadLetterMappingEntity mapped(String name, String... origins) {
        return new DeadLetterMappingEntity(clusterId, TOPIC + name, List.of(origins), "bob");
    }

    private void declared(String... topics) {
        Map<String, String> declared = new LinkedHashMap<>();
        for (String t : topics) {
            declared.put(t, "dead-letter");
        }
        when(cache.of(clusterId))
                .thenReturn(
                        new DeadLetterCache.Entry(declared, Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));
    }

    private void matches(DeadLetterConventions.Match... found) {
        when(conventions.matches(eq(clusterId), any())).thenReturn(List.of(found));
    }

    private String describe(DeadLetterView view) {
        return view.destinations().stream()
                .map(d -> d.name() + ":" + d.source())
                .collect(Collectors.joining(","));
    }

    @Test
    void theThreeSourcesAreMergedBrokerThenMappedThenRuleMatchedWithTheirEvidence() {
        kafka();
        declared("decl.dlt");
        when(mappings.entities(clusterId)).thenReturn(List.of(mapped("map.dlt", TOPIC + "orders")));
        matches(match("orders.dlq", "{origin}.dlq", TOPIC + "orders"));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isTrue();
        assertThat(describe(view)).isEqualTo("decl.dlt:broker,map.dlt:operator,orders.dlq:convention");
        DeadLetterDestination rule = view.destinations().get(2);
        assertThat(rule.evidence()).isEqualTo("name");
        assertThat(rule.rule()).isEqualTo("{origin}.dlq");
        assertThat(rule.nameOrigin()).isEqualTo(TOPIC + "orders");
        assertThat(rule.origins()).isEmpty();
        assertThat(rule.id()).isEqualTo(TOPIC + "orders.dlq");
        assertThat(rule.purpose()).isEqualTo("dead-letter");
        assertThat(view.destinations().get(0).evidence()).isNull();
        assertThat(view.destinations().get(1).origins()).containsExactly(TOPIC + "orders");
    }

    @Test
    void aMappingWinsOverARuleMatchAndOverABrokerDeclaration() {
        kafka();
        declared("decl.dlt");
        when(mappings.entities(clusterId)).thenReturn(List.of(mapped("decl.dlt"), mapped("orders.dlq")));
        matches(match("orders.dlq", "{origin}.dlq", null));

        DeadLetterView view = service.view(clusterId);

        assertThat(describe(view)).isEqualTo("decl.dlt:operator,orders.dlq:operator");
    }

    @Test
    void aDeclarationWinsOverARuleMatchOfTheSameTopic() {
        kafka();
        declared("orders.dlq");
        matches(match("orders.dlq", "{origin}.dlq", null));

        assertThat(describe(service.view(clusterId))).isEqualTo("orders.dlq:broker");
    }

    @Test
    void anExclusionHidesABrokerRowAndARuleRowButNotAMappedTopic() {
        kafka();
        declared("decl.dlt");
        when(exclusions.excluded(clusterId))
                .thenReturn(Set.of(TOPIC + "decl.dlt", TOPIC + "orders.dlq", TOPIC + "map.dlt"));
        when(mappings.entities(clusterId)).thenReturn(List.of(mapped("map.dlt")));
        matches(match("orders.dlq", "{origin}.dlq", null), match("kept.dlq", "{origin}.dlq", null));

        DeadLetterView view = service.view(clusterId);

        assertThat(describe(view)).isEqualTo("map.dlt:operator,kept.dlq:convention");
        assertThat(view.naming().excluded()).isEqualTo(3);
    }

    @Test
    void aRuleMatchTheCallerMayNotReadIsLeftOut() {
        kafka();
        matches(match("secret.dlq", "{origin}.dlq", null), match("open.dlq", "{origin}.dlq", null));
        when(everything.readable("secret.dlq")).thenReturn(false);

        assertThat(describe(service.view(clusterId))).isEqualTo("open.dlq:convention");
    }

    @Test
    void whenTheNamesWereNeverListedNoRuleIsMatchedAndTheFailureIsReported() {
        kafka();
        declared("decl.dlt");
        when(names.status(clusterId)).thenReturn(new DestinationNames.Status(null, "Kafka is down."));

        DeadLetterView view = service.view(clusterId);

        assertThat(describe(view)).isEqualTo("decl.dlt:broker");
        assertThat(view.settingsAvailable()).isTrue();
        assertThat(view.naming().topicNamesListed()).isFalse();
        assertThat(view.naming().topicNamesFailure()).isEqualTo("Kafka is down.");
        verify(conventions, never()).matches(any(), any());
    }

    @Test
    void nothingEverReadOrListedOrMappedIsUnavailableAndStillCarriesTheNamingFacts() {
        kafka();
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(Map.of(), null, "No answer.", DeadLetterCache.Kept.DESTINATIONS));
        when(names.status(clusterId)).thenReturn(new DestinationNames.Status(null, null));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isFalse();
        assertThat(view.destinations()).isEmpty();
        assertThat(view.naming().topicNamesListed()).isFalse();
    }

    @Test
    void listedNamesAloneMakeTheViewAvailableWhenTheSettingsWereNeverRead() {
        kafka();
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(Map.of(), null, null, DeadLetterCache.Kept.DESTINATIONS));
        matches(match("orders.dlq", "{origin}.dlq", null));

        DeadLetterView view = service.view(clusterId);

        assertThat(view.settingsAvailable()).isTrue();
        assertThat(describe(view)).isEqualTo("orders.dlq:convention");
    }

    @Test
    void aProbeThatFoundOriginsMakesTheRowHeaderEvidenceWithThoseOriginsAsIds() {
        kafka();
        matches(match("orders.dlt", "{origin}.dlt", TOPIC + "orders"));
        when(probes.of(clusterId))
                .thenReturn(Map.of(
                        TOPIC + "orders.dlt",
                        new DeadLetterProbes.Row(Instant.now(), Map.of(), List.of("orders", "billing"), true)));

        DeadLetterDestination row = service.view(clusterId).destinations().getFirst();

        assertThat(row.evidence()).isEqualTo("headers");
        assertThat(row.origins()).containsExactly(TOPIC + "orders", TOPIC + "billing");
    }

    @Test
    void aProbeThatFoundNothingLeavesTheEvidenceAsTheName() {
        kafka();
        matches(match("orders.dlt", "{origin}.dlt", null));
        when(probes.of(clusterId))
                .thenReturn(Map.of(
                        TOPIC + "orders.dlt", new DeadLetterProbes.Row(Instant.now(), Map.of(), List.of(), false)));

        assertThat(service.view(clusterId).destinations().getFirst().evidence()).isEqualTo("name");
    }

    @Test
    void theNamingSummaryCountsTheEnabledRules() {
        kafka();
        when(conventions.effective(clusterId))
                .thenReturn(List.of(
                        new DeadLetterConventions.Rule("a", "{origin}.a", true, true, "Common", null, null, null, 1),
                        new DeadLetterConventions.Rule("b", "{origin}.b", true, false, "Common", null, null, null, 1)));

        assertThat(service.view(clusterId).naming().enabledRules()).isEqualTo(1);
    }

    @Test
    void aSystemWithoutLogsHasNoNamingSummary() {
        when(cache.of(clusterId))
                .thenReturn(new DeadLetterCache.Entry(
                        Map.of("custom.dla", "dead-letter"), Instant.now(), null, DeadLetterCache.Kept.DESTINATIONS));

        assertThat(service.view(clusterId).naming()).isNull();
        verify(conventions, never()).matches(any(), any());
    }
}
