package io.github.sudoitir.rahdar.feature.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings;
import io.github.sudoitir.rahdar.feature.messages.FilterGovernance;
import io.github.sudoitir.rahdar.feature.transfer.LogTransferService.Rule;
import io.github.sudoitir.rahdar.feature.transfer.LogTransferService.Targets;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunEntity;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunRepository;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.PartitionRule;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordId;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.Finding;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.FindingKind;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferExecuteRequest;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerRelay;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A copy on a log is refused before anything is read when it asks for what a log cannot do (ADR-0243). */
class LogTransferServiceTest {

    private final UUID source = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final FilterGovernance governance = mock(FilterGovernance.class);
    private final ClusterEnvironmentIndex clusters = mock(ClusterEnvironmentIndex.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final LogTransferService service = new LogTransferService(
            mock(TransferRunRepository.class),
            mock(LogCursors.class),
            mock(LogCopyRunner.class),
            access,
            kinds,
            clusters,
            extensions,
            messages,
            mock(BrokerRelay.class),
            mock(DeadLetterMappings.class),
            governance,
            mock(OperationGate.class),
            mock(OperatorHandoff.class),
            mock(ActorResolver.class),
            mock(SettingsService.class),
            mock(ReplicaRegistry.class),
            JsonMapper.builder().build(),
            mock(DeadLetterConventions.class));

    private LogTransferPreviewRequest request(TransferMode mode) {
        return new LogTransferPreviewRequest(
                LogPurpose.COPY,
                mode,
                "kafka.topic/orders",
                new LogSelection(List.of(new RecordId(0, 1)), null, null),
                target,
                "kafka.topic/orders-copy",
                true);
    }

    private TransferRunEntity previewedBy(String username) {
        String plan =
                "{\"purpose\":\"COPY\",\"source\":\"kafka.topic/orders\",\"keepPartitions\":true,\"unresolved\":0,\"wholeRange\":false,\"targets\":[],\"spans\":[]}";
        return TransferRunEntity.builder()
                .mode(TransferMode.COPY)
                .engine(TransferRunEntity.ENGINE_LOG)
                .purpose("COPY")
                .sourceClusterId(source)
                .targetClusterId(target)
                .selection(plan)
                .findings("[]")
                .planHash("hash")
                .username(username)
                .createdAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
    }

    @Test
    void aCallerWithoutUnmaskedReadCannotExecuteAnotherUsersPreviewedRun() {
        when(governance.clearAccess(source, "orders")).thenReturn(false);

        assertThatThrownBy(() -> service.execute(
                        source, previewedBy("alice"), new TransferExecuteRequest("hash", false, List.of(), null)))
                .isInstanceOfSatisfying(
                        TransferRefusedException.class,
                        e -> assertThat(e.getMessage()).contains("masked for you"));
    }

    @Test
    void aCallerWithoutUnmaskedReadCannotResumeARun() {
        TransferRunEntity run = previewedBy("alice");
        run.begin(TransferState.STOPPED, "alice", null, null, Instant.now());

        assertThatThrownBy(() -> service.resume(source, run)).isInstanceOf(TransferRefusedException.class);
    }

    @Test
    void aMoveIsRefusedAsAppendOnlyWithTheSystemsOwnReason() {
        when(messages.unavailableBecause(source, "messages.move")).thenReturn(Optional.of("A log is append-only."));

        assertThatThrownBy(() -> service.preview(source, request(TransferMode.MOVE)))
                .isInstanceOfSatisfying(ConflictException.class, e -> {
                    assertThat(e.type().slug()).isEqualTo("append-only");
                    assertThat(e.getMessage()).isEqualTo("A log is append-only.");
                });
    }

    @Test
    void aCopyBetweenDifferentSystemsIsRefused() {
        when(kinds.partitioned(source, "kafka.topic")).thenReturn(true);
        when(kinds.systemId(source)).thenReturn("kafka");
        when(kinds.systemId(target)).thenReturn("rabbitmq");

        assertThatThrownBy(() -> service.preview(source, request(TransferMode.COPY)))
                .isInstanceOfSatisfying(
                        ConflictException.class,
                        e -> assertThat(e.type().slug()).isEqualTo("different-system"));
        verify(access).requireVisible(target);
    }

    @Test
    void aTargetClusterTheCallerCannotSeeIsNotFoundAndIsNeverNamed() {
        when(kinds.partitioned(source, "kafka.topic")).thenReturn(true);
        doThrow(new NotFoundException("cluster", "hidden")).when(access).requireVisible(target);

        assertThatThrownBy(() -> service.preview(source, request(TransferMode.COPY)))
                .isInstanceOf(NotFoundException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(target.toString()));
    }

    private static SortedMap<Integer, Bounds> partitions(int count) {
        SortedMap<Integer, Bounds> bounds = new TreeMap<>();
        for (int i = 0; i < count; i++) {
            bounds.put(i, new Bounds(0, 10));
        }
        return bounds;
    }

    /** The partition rule for records of a three-partition topic going to every topic of {@code targets}. */
    private Rule ruleFor(Map<String, Integer> targets, List<Finding> findings) {
        LogBounds bounds = mock(LogBounds.class);
        when(extensions.require(target, LogBounds.class)).thenReturn(bounds);
        Set<ResourceId> topics = new LinkedHashSet<>();
        targets.forEach((name, count) -> {
            ResourceId topic = ResourceId.parse("kafka.topic/" + name);
            topics.add(topic);
            when(bounds.partitions(target, topic)).thenReturn(partitions(count));
        });
        return service.rule(
                partitions(3),
                target,
                request(TransferMode.COPY),
                new Targets(List.of(), 0, 0, topics, List.of()),
                findings);
    }

    @Test
    void partitionsAreKeptWhenEveryTargetHasAsManyAsTheSource() {
        List<Finding> findings = new ArrayList<>();

        assertThat(ruleFor(Map.of("orders", 3), findings).words()).isEqualTo("Keeps partitions: both topics have 3.");
        Rule several = ruleFor(Map.of("orders", 3, "payments", 3), findings);

        assertThat(several.rule()).isEqualTo(PartitionRule.KEEP);
        assertThat(several.words()).isEqualTo("Keeps partitions: all topics have 3.");
        assertThat(findings).isEmpty();
    }

    @Test
    void oneOfSeveralTargetsWithAnotherPartitionCountRefusesKeepingPartitionsAndIsNamed() {
        Map<String, Integer> targets = new LinkedHashMap<>();
        targets.put("orders", 3);
        targets.put("payments", 6);
        List<Finding> findings = new ArrayList<>();

        Rule rule = ruleFor(targets, findings);

        assertThat(rule.rule()).isEqualTo(PartitionRule.BY_KEY);
        assertThat(findings).singleElement().satisfies(finding -> {
            assertThat(finding.kind()).isEqualTo(FindingKind.REFUSE);
            assertThat(finding.words()).contains("payments has 6").doesNotContain("orders has");
        });
    }

    @Test
    void theSavedSummaryNamesTheSourceAndNeverADifferentTargetCluster() {
        when(clusters.labelOf(source)).thenReturn("prod-kafka");
        when(clusters.labelOf(target)).thenReturn("secret-kafka");

        String summary = service.summary(previewedBy("alice"));

        assertThat(summary)
                .contains("prod-kafka")
                .contains("another Kafka cluster")
                .doesNotContain("secret-kafka");
    }

    @Test
    void theSavedSummaryNamesTheClusterWhenSourceAndTargetAreOne() {
        when(clusters.labelOf(source)).thenReturn("prod-kafka");
        TransferRunEntity run = TransferRunEntity.builder()
                .mode(TransferMode.COPY)
                .engine(TransferRunEntity.ENGINE_LOG)
                .purpose("COPY")
                .sourceClusterId(source)
                .targetClusterId(source)
                .selection(
                        "{\"purpose\":\"COPY\",\"source\":\"kafka.topic/orders\",\"targetTopic\":\"kafka.topic/orders-copy\",\"keepPartitions\":true,\"unresolved\":0,\"wholeRange\":false,\"targets\":[],\"spans\":[]}")
                .findings("[]")
                .planHash("hash")
                .username("alice")
                .createdAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();

        assertThat(service.summary(run)).doesNotContain("another Kafka cluster").contains("on prod-kafka to topic");
    }
}
