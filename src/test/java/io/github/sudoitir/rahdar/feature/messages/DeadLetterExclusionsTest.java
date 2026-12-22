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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterExclusions.DeadLetterExclusionParams;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity.Key;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionRepository;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingRepository;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterExclusion;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterExclusionRequest;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.support.NoApprovalGate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Topics an operator keeps out of the dead-letter list: audited, idempotent, never together with a mapping (ADR-0273). */
class DeadLetterExclusionsTest {

    private static final String TOPIC = "kafka.topic/audit.deadletter";

    private final UUID cluster = UUID.randomUUID();
    private final DeadLetterExclusionRepository repository = mock(DeadLetterExclusionRepository.class);
    private final DeadLetterMappingRepository mappings = mock(DeadLetterMappingRepository.class);
    private final DeadLetterConventions conventions = mock(DeadLetterConventions.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final AuditService audit = mock(AuditService.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final ResourceFilter readable = mock(ResourceFilter.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final OperationGate gate = NoApprovalGate.operationGate();
    private final DeadLetterExclusions exclusions = new DeadLetterExclusions(
            repository,
            mappings,
            conventions,
            access,
            actors,
            audit,
            kinds,
            permissions,
            gate,
            new AuditedChange(audit, new TransactionTemplate(mock(PlatformTransactionManager.class))));

    {
        when(actors.resolve()).thenReturn(new Actor("alice", null, null, UUID.randomUUID(), null));
        when(kinds.partitioned(any(), any())).thenReturn(true);
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(event);
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(permissions.filter(cluster, ResourceType.DESTINATION)).thenReturn(readable);
        when(readable.readable(any())).thenReturn(true);
    }

    @Test
    void excludingATopicIsAuditedSavedAndReportedWithItsAuthor() {
        DeadLetterExclusion saved = exclusions.exclude(cluster, new DeadLetterExclusionRequest(TOPIC));

        assertThat(saved.topic()).isEqualTo(TOPIC);
        assertThat(saved.name()).isEqualTo("audit.deadletter");
        assertThat(saved.createdBy()).isEqualTo("alice");
        verify(access).requireResource(eq(cluster), any(), eq(MessagePermissions.DEAD_LETTER_MANAGE));
        verify(audit)
                .begin(
                        any(),
                        eq(DeadLetterExclusions.EXCLUDE),
                        eq("DESTINATION"),
                        eq("audit.deadletter"),
                        eq(cluster),
                        any(),
                        eq(Map.of("topic", TOPIC)),
                        eq(false));
        verify(audit).succeed(event, 1);
    }

    @Test
    void excludingAnExcludedTopicReturnsTheRowAndAuditsNothing() {
        when(repository.findById(new Key(cluster, TOPIC)))
                .thenReturn(Optional.of(new DeadLetterExclusionEntity(cluster, TOPIC, "bob")));

        DeadLetterExclusion same = exclusions.exclude(cluster, new DeadLetterExclusionRequest(TOPIC));

        assertThat(same.createdBy()).isEqualTo("bob");
        verify(repository, never()).save(any());
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void aMappedTopicCannotBeExcluded() {
        when(mappings.findByClusterIdAndDeadLetter(cluster, TOPIC))
                .thenReturn(Optional.of(new DeadLetterMappingEntity(cluster, TOPIC, List.of(), "bob")));

        ConflictException e = (ConflictException)
                catchThrowable(() -> exclusions.exclude(cluster, new DeadLetterExclusionRequest(TOPIC)));

        assertThat(e.type()).isEqualTo(MessagesProblems.DEAD_LETTER_TOPIC_MAPPED);
        verify(repository, never()).save(any());
    }

    @Test
    void aCallerWhoMayNotManageThatTopicExcludesNothing() {
        doThrow(new AccessDeniedException("no")).when(access).requireResource(eq(cluster), any(), any());

        assertThatThrownBy(() -> exclusions.exclude(cluster, new DeadLetterExclusionRequest(TOPIC)))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).save(any());
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void whatIsNotATopicIdOrNotALogIsRefusedOnTheTopicField() {
        DeadLetterMappingException id = (DeadLetterMappingException)
                catchThrowable(() -> exclusions.exclude(cluster, new DeadLetterExclusionRequest("nonsense")));
        assertThat(id.type()).isEqualTo(MessagesProblems.UNKNOWN_TOPIC);
        assertThat(id.field()).isEqualTo("topic");

        when(kinds.partitioned(cluster, "kafka.group")).thenReturn(false);
        DeadLetterMappingException kind = (DeadLetterMappingException)
                catchThrowable(() -> exclusions.exclude(cluster, new DeadLetterExclusionRequest("kafka.group/g")));
        assertThat(kind.type()).isEqualTo(MessagesProblems.NOT_A_LOG);
        assertThat(kind.field()).isEqualTo("topic");
    }

    @Test
    void includingATopicAgainIsAuditedAndDeletesTheRow() {
        DeadLetterExclusionEntity row = new DeadLetterExclusionEntity(cluster, TOPIC, "bob");
        when(repository.findById(new Key(cluster, TOPIC))).thenReturn(Optional.of(row));

        exclusions.include(cluster, TOPIC);

        verify(repository).delete(row);
        verify(audit)
                .begin(
                        any(),
                        eq(DeadLetterExclusions.INCLUDE),
                        eq("DESTINATION"),
                        eq("audit.deadletter"),
                        eq(cluster),
                        any(),
                        eq(Map.of("topic", TOPIC)),
                        eq(false));
        verify(audit).succeed(event, 1);
    }

    @Test
    void includingATopicThatIsNotExcludedIsNotFoundAndAuditsNothing() {
        assertThatThrownBy(() -> exclusions.include(cluster, TOPIC)).isInstanceOf(NotFoundException.class);

        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void theListHoldsOnlyWhatTheCallerMayReadByName() {
        when(repository.findByCluster(cluster))
                .thenReturn(List.of(
                        new DeadLetterExclusionEntity(cluster, "kafka.topic/b", "bob"),
                        new DeadLetterExclusionEntity(cluster, "kafka.topic/secret", "bob"),
                        new DeadLetterExclusionEntity(cluster, "kafka.topic/a", "bob")));
        when(readable.readable("secret")).thenReturn(false);

        assertThat(exclusions.list(cluster))
                .extracting(DeadLetterExclusion::name)
                .containsExactly("a", "b");
        verify(access).requireVisible(cluster);
    }

    @Test
    void theExcludedIdsAreForTheViewAndTheProbe() {
        when(repository.findByCluster(cluster))
                .thenReturn(List.of(new DeadLetterExclusionEntity(cluster, TOPIC, "bob")));
        when(repository.countByCluster(cluster)).thenReturn(1L);

        assertThat(exclusions.excluded(cluster)).containsExactly(TOPIC);
        assertThat(exclusions.count(cluster)).isEqualTo(1);
    }

    @Test
    void anExclusionPassesTheGateOnceAndOneThatChangesNothingDoesNot() {
        exclusions.exclude(cluster, new DeadLetterExclusionRequest(TOPIC));
        verify(gate, times(1)).run(any(), any());

        when(repository.findById(new Key(cluster, TOPIC)))
                .thenReturn(Optional.of(new DeadLetterExclusionEntity(cluster, TOPIC, "bob")));
        exclusions.exclude(cluster, new DeadLetterExclusionRequest(TOPIC));
        verify(gate, times(1)).run(any(), any());
    }

    @Test
    void aTopicMappedSinceTheRequestIsADifferentStateAndIsNotExcluded() {
        DeadLetterExclusionParams asked = exclusions.planExclude(cluster, TOPIC);
        String before = exclusions.stateNow(asked);
        when(mappings.findByClusterIdAndDeadLetter(cluster, TOPIC))
                .thenReturn(Optional.of(new DeadLetterMappingEntity(cluster, TOPIC, List.of(), "bob")));

        assertThat(exclusions.stateNow(asked)).isNotEqualTo(before);
        assertThatThrownBy(() -> exclusions.replay(asked)).isInstanceOf(ConflictException.class);
        verify(repository, never()).save(any());
        verify(audit).fail(event, "That topic is mapped by an operator. Remove the mapping first.");
    }

    @Test
    void theStateAndTheReplayAreForWhoManagesTheTopic() {
        DeadLetterExclusionParams asked = exclusions.planExclude(cluster, TOPIC);
        doThrow(new AccessDeniedException("no")).when(access).requireResource(eq(cluster), any(), any());

        assertThatThrownBy(() -> exclusions.stateNow(asked)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> exclusions.replay(asked)).isInstanceOf(AccessDeniedException.class);
        verify(gate, never()).run(any(), any());
    }
}
