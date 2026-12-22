package io.github.sudoitir.rahdar.feature.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.feature.resources.QuietMarkService.QuietMarkParams;
import io.github.sudoitir.rahdar.feature.resources.QuietMarkService.Said;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkRequest;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.InvalidResourceIdException;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarkChanges;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks.Mark;
import io.github.sudoitir.rahdar.support.NoApprovalGate;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** An operator's mark on one Kafka group: who may make it, what is recorded of it, and who is told. */
class QuietMarkServiceTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String KIND = "kafka.group-topic";
    private static final String PATH = "auditors/orders";
    private static final String ID = KIND + "/" + PATH;

    private final QuietMarks marks = mock(QuietMarks.class);
    private final QueueSnapshots snapshots = mock(QueueSnapshots.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final AuditService audit = mock(AuditService.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private final OperationGate gate = NoApprovalGate.operationGate();
    private final QuietMarkChanges announcements = mock(QuietMarkChanges.class);
    private final QuietMarkService service = new QuietMarkService(
            marks,
            snapshots,
            mock(ClusterDirectory.class),
            kinds,
            access,
            actors,
            audit,
            gate,
            new AuditedChange(audit, new TransactionTemplate(mock(PlatformTransactionManager.class))),
            announcements);

    @BeforeEach
    void aGroupTheClusterHas() {
        when(actors.resolve()).thenReturn(new Actor("alice", null, null, null));
        when(kinds.registered(CLUSTER))
                .thenReturn(List.of(
                        new KindInfo(
                                KindId.of(KIND), new KindName("Group", "Groups"), ResourceClass.SUBSCRIPTION, null),
                        new KindInfo(
                                KindId.of("kafka.topic"),
                                new KindName("Topic", "Topics"),
                                ResourceClass.DESTINATION,
                                null)));
        when(snapshots.named(any(), eq(List.of(PATH)))).thenReturn(List.of(mock(QueueSnapshot.class)));
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(event);
        when(marks.put(any(), any(), anyLong(), any(), any()))
                .thenAnswer(c -> new Mark(c.getArgument(2), c.getArgument(3), c.getArgument(4), Instant.now()));
        when(marks.putFirst(any(), any(), anyLong(), any(), any()))
                .thenAnswer(c ->
                        Optional.of(new Mark(c.getArgument(2), c.getArgument(3), c.getArgument(4), Instant.now())));
    }

    private void has(Mark mark) {
        when(marks.of(CLUSTER)).thenReturn(Map.of(PATH, mark));
        when(marks.locked(CLUSTER, PATH)).thenReturn(Optional.of(mark));
    }

    private static Mark mark(long quietUpTo, String note) {
        return new Mark(quietUpTo, note, "bob", Instant.EPOCH);
    }

    private void verifyNothingWritten() {
        verify(marks, never()).put(any(), any(), anyLong(), any(), any());
        verify(marks, never()).putFirst(any(), any(), anyLong(), any(), any());
        verify(marks, never()).remove(any(), any());
    }

    private void verifyAudited(String action, Said before, Said after) {
        Map<String, Object> params = new HashMap<>();
        params.put("subscription", ID);
        params.put("before", before);
        params.put("after", after);
        verify(audit)
                .begin(
                        any(),
                        eq(action),
                        eq("SUBSCRIPTION"),
                        eq("auditors"),
                        eq(CLUSTER),
                        any(),
                        eq(params),
                        eq(false));
        verify(audit).succeed(event, 1);
    }

    @Test
    void markingIsForWhoMayUpdateTheGroupIsAuditedWithBeforeAndAfterAndToldToEveryReplica() {
        has(mark(10, null));

        var view = service.mark(CLUSTER, KIND, PATH, new QuietMarkRequest(50_000L, "  Kept for the auditors "));

        assertThat(view.quietUpTo()).isEqualTo(50_000);
        assertThat(view.note()).isEqualTo("Kept for the auditors");
        assertThat(view.by()).isEqualTo("alice");
        verify(access)
                .requireResource(
                        CLUSTER, ResourceRef.subscription("auditors"), ResourcePermissions.SUBSCRIPTION_UPDATE);
        verifyAudited(QuietMarkService.MARK, new Said(10, null), new Said(50_000, "Kept for the auditors"));
        verify(announcements).announce(CLUSTER);
    }

    @Test
    void unmarkingIsAuditedAndNeedsAMarkButNoSubscription() {
        assertThatThrownBy(() -> service.unmark(CLUSTER, KIND, PATH)).isInstanceOf(NotFoundException.class);
        when(snapshots.named(any(), any())).thenReturn(List.of());
        has(mark(10, "old"));

        service.unmark(CLUSTER, KIND, PATH);

        verify(marks).remove(CLUSTER, PATH);
        verifyAudited(QuietMarkService.UNMARK, new Said(10, "old"), null);
        verify(announcements).announce(CLUSTER);
    }

    @Test
    void whoMayNotUpdateTheGroupChangesNothingAndLeavesNoRecord() {
        doThrow(new AccessDeniedException("no")).when(access).requireResource(any(), any(), any());
        has(mark(10, null));

        assertThatThrownBy(() -> service.mark(CLUSTER, KIND, PATH, new QuietMarkRequest(5L, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.unmark(CLUSTER, KIND, PATH)).isInstanceOf(AccessDeniedException.class);
        QuietMarkParams asked = new QuietMarkParams(CLUSTER, ID, null, new Said(5, null));
        assertThatThrownBy(() -> service.effectOf(asked)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.replay(asked)).isInstanceOf(AccessDeniedException.class);

        verifyNothingWritten();
        verify(gate, never()).run(any(), any());
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void theSameMarkAgainChangesNothingAndAsksNobody() {
        has(mark(50, "why"));

        assertThat(service.mark(CLUSTER, KIND, PATH, new QuietMarkRequest(50L, "why"))
                        .by())
                .isEqualTo("bob");

        verify(gate, never()).run(any(), any());
        verifyNothingWritten();
    }

    @Test
    void onlyASubscriptionTheClusterHasIsMarked() {
        QuietMarkRequest request = new QuietMarkRequest(5L, null);

        assertThatThrownBy(() -> service.mark(CLUSTER, KIND, "nobody/orders", request))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.mark(CLUSTER, "kafka.topic", "orders", request))
                .isInstanceOf(InvalidResourceIdException.class);
        verifyNothingWritten();
    }

    @Test
    void aMarkThatChangedSinceItWasSeenIsNotOverwritten() {
        QuietMarkParams asked = service.planMark(CLUSTER, KIND, PATH, new QuietMarkRequest(5L, null));
        String then = service.effectOf(asked).etag();
        has(mark(10, null));

        assertThat(service.effectOf(asked).etag()).isNotEqualTo(then);
        assertThatThrownBy(() -> service.replay(asked)).isInstanceOf(StalePreviewException.class);
        verifyNothingWritten();
        verify(announcements, never()).announce(any());
    }

    @Test
    void aFirstMarkThatSomebodyElseMadeInTheSameMomentIsNotReplaced() {
        when(marks.putFirst(any(), any(), anyLong(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.mark(CLUSTER, KIND, PATH, new QuietMarkRequest(5L, null)))
                .isInstanceOf(StalePreviewException.class);

        verify(marks, never()).put(any(), any(), anyLong(), any(), any());
        verify(audit).fail(eq(event), any());
        verify(announcements, never()).announce(any());
    }

    @Test
    void anApproverReadsWhatMayWaitBeforeAndAfter() {
        ClusterEnvironmentIndex clusters = mock(ClusterEnvironmentIndex.class);
        when(clusters.labelOf(CLUSTER)).thenReturn("prod-eu");
        GatedOperation<QuietMarkParams> operation =
                new SubscriptionGatedOperations().quietMarkOperation(service, clusters);
        QuietMarkParams change =
                new QuietMarkParams(CLUSTER, ID, new Said(10, null), new Said(50_000, "Kept for the auditors"));
        QuietMarkParams removal = new QuietMarkParams(CLUSTER, ID, new Said(10, null), null);

        assertThat(operation.summary(change))
                .isEqualTo("Expect no consumers on subscription auditors/orders on prod-eu");
        assertThat(operation.display(change))
                .contains(
                        new DisplayRow("May wait without consumers", "10 messages", "50,000 messages"),
                        new DisplayRow("Note", null, "Kept for the auditors"));
        assertThat(operation.summary(removal)).isEqualTo("Remove the mark of subscription auditors/orders on prod-eu");
        assertThat(operation.summary(new QuietMarkParams(CLUSTER, ID, null, new Said(0, null))))
                .isEqualTo("Expect consumers on subscription auditors/orders on prod-eu");
        assertThat(operation.traits(change)).containsExactly(Trait.SETTINGS);
        assertThat(JsonMapper.builder().build().readValue(CanonicalJson.write(removal), QuietMarkParams.class))
                .isEqualTo(removal);
    }
}
