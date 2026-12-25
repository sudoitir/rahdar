package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.kafka.quota.ClientQuota;
import io.github.sudoitir.openbroker.kafka.quota.ClientQuotas;
import io.github.sudoitir.openbroker.kafka.quota.EffectiveQuotaChange;
import io.github.sudoitir.openbroker.kafka.quota.QuotaEntity;
import io.github.sudoitir.openbroker.kafka.quota.QuotaEntity.Part;
import io.github.sudoitir.openbroker.kafka.quota.QuotaEntityType;
import io.github.sudoitir.openbroker.kafka.quota.QuotaPreview;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.operation.Estimate;
import io.github.sudoitir.openbroker.operation.EtagBasis;
import io.github.sudoitir.openbroker.operation.Precondition;
import io.github.sudoitir.openbroker.operation.PreconditionEnforcement;
import io.github.sudoitir.openbroker.operation.Preview;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.internal.AuditRowWriter;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.WayBack;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.support.Unanswered;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaChanges.QuotaChangeParams;
import io.github.sudoitir.rahdar.system.kafka.mcp.KafkaMcpAccessTools;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.EntityPart;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaPreviewView;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

/** A quota preview writes nothing, a release re-checks its etag, and a default's reach is never guessed. */
class KafkaQuotaChangesTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final QuotaEntity APP = QuotaEntity.of(Part.named(QuotaEntityType.USER, "app"));
    private static final QuotaEntity ALL_USERS = QuotaEntity.of(Part.defaultOf(QuotaEntityType.USER));
    private static final List<EntityPart> APP_PARTS = List.of(new EntityPart("user", "app"));
    private static final String LIMIT = "producer_byte_rate";

    private final ClientQuotas driver = mock(ClientQuotas.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final AuditService audit = mock(AuditService.class);
    private final KafkaQuotas quotas;
    private final WayBack wayBack = mock(WayBack.class);
    private final KafkaQuotaChanges changes;

    KafkaQuotaChangesTest() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.unwrap(ClientQuotas.class)).thenReturn(Optional.of(driver));
        when(driver.capability()).thenReturn(Assessment.available("served"));
        when(driver.list(any())).thenReturn(List.of(new ClientQuota(APP, Map.of(LIMIT, 2_097_152.0))));
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(mock(AuditEvent.class));
        quotas = new KafkaQuotas(gateway, access);
        changes = new KafkaQuotaChanges(quotas, mock(OperationGate.class), audit, mock(ActorResolver.class), wayBack);
    }

    private static QuotaPreview preview(QuotaEntity entity, Count count, String etag, boolean lowers) {
        Preview preview = new Preview(
                List.of(),
                Set.of(),
                new Estimate(count, "entity"),
                etag,
                EtagBasis.CONFIGURATION,
                PreconditionEnforcement.CHECKED_BEFORE);
        return new QuotaPreview(
                preview,
                List.of(new EffectiveQuotaChange(
                        entity, LIMIT, Optional.of(2_097_152.0), Optional.of(524_288.0), Optional.of(entity))),
                List.of(),
                true,
                lowers);
    }

    private static QuotaChangeRequest lower(String etag) {
        return new QuotaChangeRequest(APP_PARTS, Map.of(LIMIT, 524_288.0), List.of(), etag);
    }

    private static QuotaChangeParams held(String etag) {
        return new QuotaChangeParams(
                CLUSTER, APP_PARTS, Map.of(LIMIT, 524_288.0), List.of(), Map.of(LIMIT, 2_097_152.0), etag, true);
    }

    /** A held request is bound to the canonical form of its parameters, which has no floating-point numbers. */
    @Test
    void aQuotaChangeCanBeHeldForApproval() {
        QuotaChangeParams asked = new QuotaChangeParams(
                CLUSTER,
                APP_PARTS,
                Map.of("request_percentage", 12.5),
                List.of(),
                Map.of(LIMIT, 2_097_152.0),
                "e1",
                true);

        String canonical = CanonicalJson.write(asked);
        QuotaChangeParams read = JsonMapper.builder().build().readValue(canonical, QuotaChangeParams.class);

        assertThat(read).isEqualTo(asked);
        assertThat(CanonicalJson.write(read)).isEqualTo(canonical);
    }

    @Test
    void aPreviewAsksTheBrokerToValidateAndWritesNothing() {
        when(driver.preview(any(), any())).thenReturn(preview(APP, Count.exact(1), "e1", true));

        QuotaPreviewView view = quotas.preview(CLUSTER, lower(null));

        assertThat(view.etag()).isEqualTo("e1");
        assertThat(view.affectedCount()).isEqualTo(1L);
        assertThat(view.lowers()).isTrue();
        assertThat(view.changes()).singleElement().satisfies(row -> {
            assertThat(row.before()).isEqualTo(2_097_152.0);
            assertThat(row.after()).isEqualTo(524_288.0);
        });
        assertThat(view.words()).anyMatch(w -> w.contains("producer byte rate goes from 2 MiB/s to 512 KiB/s"));
        verify(driver, never()).apply(any(), any(), any());
    }

    @Test
    void removingALimitSaysWhatTheEntityFallsBackToNotThatItIsUnthrottled() {
        QuotaEntity defaultUsers = QuotaEntity.of(Part.defaultOf(QuotaEntityType.USER));
        Preview preview = preview(APP, Count.exact(1), "e1", false).preview();
        when(driver.preview(any(), any()))
                .thenReturn(new QuotaPreview(
                        preview,
                        List.of(new EffectiveQuotaChange(
                                APP,
                                LIMIT,
                                Optional.of(2_097_152.0),
                                Optional.of(10_485_760.0),
                                Optional.of(defaultUsers))),
                        List.of(),
                        true,
                        false));

        QuotaPreviewView view =
                quotas.preview(CLUSTER, new QuotaChangeRequest(APP_PARTS, Map.of(), List.of(LIMIT), null));

        assertThat(view.words())
                .anyMatch(w ->
                        w.contains("falls back to default user") && w.contains("10 MiB/s") && w.contains("2 MiB/s"))
                .noneMatch(w -> w.contains("unthrottled"));
    }

    @Test
    void removingTheOnlyLimitSaysTheEntityIsUnthrottledByIt() {
        QuotaPreview refused = preview(APP, Count.exact(1), "e1", false);
        when(driver.preview(any(), any()))
                .thenReturn(new QuotaPreview(
                        refused.preview(),
                        List.of(new EffectiveQuotaChange(
                                APP, LIMIT, Optional.of(2_097_152.0), Optional.empty(), Optional.empty())),
                        List.of(),
                        true,
                        true));

        QuotaPreviewView view =
                quotas.preview(CLUSTER, new QuotaChangeRequest(APP_PARTS, Map.of(), List.of(LIMIT), null));

        assertThat(view.words()).anyMatch(w -> w.contains("unthrottled"));
    }

    @Test
    void aDefaultQuotaPreviewGivesNoCountAndSaysWhy() {
        when(driver.preview(any(), any()))
                .thenReturn(preview(ALL_USERS, Count.unavailable("A default's reach cannot be listed."), "e1", false));

        QuotaPreviewView view = quotas.preview(
                CLUSTER,
                new QuotaChangeRequest(List.of(new EntityPart("user", null)), Map.of(LIMIT, 1.0), List.of(), null));

        assertThat(view.affectedCount()).isNull();
        assertThat(view.affectedNote()).contains("everyone without a quota of its own");
        assertThat(view.words()).noneMatch(w -> w.contains("cannot be listed"));
    }

    @Test
    void aQuotaWhoseReachIsNotKnownIsEstimatedAsZeroAndNotAsOne() {
        when(driver.preview(any(), any()))
                .thenReturn(preview(ALL_USERS, Count.unavailable("A default's reach cannot be listed."), "e1", false));

        assertThat(changes.estimate(new QuotaChangeParams(
                                CLUSTER,
                                List.of(new EntityPart("user", null)),
                                Map.of(LIMIT, 1.0),
                                List.of(),
                                Map.of(),
                                "e1",
                                true))
                        .count())
                .isZero();
    }

    @Test
    void aRoleThatMayOnlyReadIsRefusedTheBeforeAnyBrokerCall() {
        doThrow(new SecurityException("quota:write"))
                .when(access)
                .requireClusterOrForbid(CLUSTER, KafkaModule.QUOTA_WRITE);

        assertThatThrownBy(() -> quotas.preview(CLUSTER, lower(null))).isInstanceOf(SecurityException.class);

        verifyNoInteractions(driver);
    }

    @Test
    void aReaderCannotApplyAQuotaChange() {
        doThrow(new AccessDeniedException("quota:write"))
                .when(access)
                .requireClusterOrForbid(CLUSTER, KafkaModule.QUOTA_WRITE);

        assertThatThrownBy(() -> changes.apply(CLUSTER, lower("e1"))).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(driver);
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void aReleaseAfterTheGrantIsGoneIsRefusedAndNothingIsCalled() {
        doThrow(new AccessDeniedException("quota:write"))
                .when(access)
                .requireClusterOrForbid(CLUSTER, KafkaModule.QUOTA_WRITE);

        assertThatThrownBy(() -> changes.replay(held("approved"))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> changes.estimate(held("approved"))).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(driver);
    }

    @Test
    void theMcpToolRefusesARealRunForAReader() {
        doThrow(new AccessDeniedException("quota:write"))
                .when(access)
                .requireClusterOrForbid(CLUSTER, KafkaModule.QUOTA_WRITE);
        KafkaMcpAccessTools tools =
                new KafkaMcpAccessTools(mock(KafkaAcls.class), mock(KafkaAclChanges.class), quotas, changes);

        McpSchema.CallToolResult result = tools.kafkaSetQuota(
                CLUSTER.toString(),
                "[{\"type\":\"user\",\"name\":\"app\"}]",
                "{\"producer_byte_rate\":1}",
                null,
                "e1",
                false,
                "user app");

        assertThat(result.isError()).isTrue();
        assertThat(result.content().toString()).contains("lacks the permission");
        verifyNoInteractions(driver);
    }

    @Test
    void aListNeedsTheReadPermissionOnly() {
        assertThat(quotas.list(CLUSTER, null, null).data()).singleElement().satisfies(item -> {
            assertThat(item.label()).isEqualTo("user app");
            assertThat(item.limits()).containsEntry(LIMIT, 2_097_152.0);
        });

        verify(access).requireClusterOrForbid(CLUSTER, KafkaModule.QUOTA_READ);
    }

    @Test
    void aReleasedChangeWhoseQuotasMovedOnIsRefusedAndNothingIsApplied() {
        when(driver.preview(any(), any())).thenReturn(preview(APP, Count.exact(1), "moved-on", true));

        assertThatThrownBy(() -> changes.replay(held("approved"))).isInstanceOf(KafkaStaleException.class);

        verify(driver, never()).apply(any(), any(), any());
        verify(audit, never()).begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void aReleasedChangeIsAppliedWithItsEtagAndAuditedWithBeforeAndAfter() {
        when(driver.preview(any(), any())).thenReturn(preview(APP, Count.exact(1), "approved", true));
        when(driver.apply(eq(APP), any(), any())).thenReturn(new ClientQuota(APP, Map.of(LIMIT, 524_288.0)));

        changes.replay(held("approved"));

        verify(driver).apply(eq(APP), any(), eq(Precondition.ifMatch("approved")));
        verify(audit).finish(any(), eq(false), eq(1L), any(), any());
    }

    @Test
    void aRefusalLeadsWithPlainWordsInTheSameUnitsAsTheTables() {
        QuotaPreview refused = preview(APP, Count.exact(1), "e1", true);
        when(driver.preview(any(), any()))
                .thenReturn(new QuotaPreview(
                        refused.preview(),
                        refused.affected(),
                        List.of(
                                "producer_byte_rate: the broker refused 524288 bytes per second: the entity is being deleted"),
                        false,
                        true));

        assertThatThrownBy(() -> changes.apply(CLUSTER, lower("e1")))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessage("The Kafka cluster refused a producer byte rate of 512 KiB/s for user app: "
                        + "the entity is being deleted");
    }

    @Test
    void aRefusalAtApplyIsInTheSameWordsAndNeverTheRawCause() {
        when(driver.preview(any(), any())).thenReturn(preview(APP, Count.exact(1), "approved", true));
        when(driver.apply(any(), any(), any()))
                .thenThrow(new IllegalArgumentException(
                        "The entity is being deleted",
                        new BrokerException(
                                Status.INVALID_ARGUMENT,
                                ErrorInfo.of(ErrorReasons.INVALID_ARGUMENT),
                                Dispatch.REJECTED,
                                null,
                                "The entity is being deleted")));

        assertThatThrownBy(() -> changes.replay(held("approved")))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessage("The Kafka cluster refused a producer byte rate of 512 KiB/s for user app: "
                        + "The entity is being deleted");
    }

    @Test
    void aSecretInWhatTheBrokerSaidIsNotInTheRefusal() {
        QuotaPreview refused = preview(APP, Count.exact(1), "e1", true);
        when(driver.preview(any(), any()))
                .thenReturn(new QuotaPreview(
                        refused.preview(), refused.affected(), List.of("denied for password=hunter2"), false, true));

        assertThatThrownBy(() -> changes.apply(CLUSTER, lower("e1")))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void aSecretInWhatTheBrokerSaidAtApplyNeverReachesTheAuditRow() {
        AuditRowWriter writer = mock(AuditRowWriter.class);
        KafkaQuotaChanges viaRealAudit = new KafkaQuotaChanges(
                quotas,
                mock(OperationGate.class),
                RealAudit.over(writer),
                mock(ActorResolver.class),
                mock(WayBack.class));
        when(driver.preview(any(), any())).thenReturn(preview(APP, Count.exact(1), "approved", true));
        when(driver.apply(any(), any(), any())).thenThrow(new IllegalStateException("denied: password=hunter2"));

        assertThatThrownBy(() -> viaRealAudit.replay(held("approved"))).isInstanceOf(IllegalStateException.class);

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(writer).fail(eq(RealAudit.ID), error.capture());
        assertThat(error.getValue()).doesNotContain("hunter2");
    }

    @Test
    void removingALimitIsRefusedInWordsToo() {
        QuotaPreview refused = preview(APP, Count.exact(1), "e1", false);
        when(driver.preview(any(), any()))
                .thenReturn(
                        new QuotaPreview(refused.preview(), refused.affected(), List.of("not allowed"), false, false));

        assertThatThrownBy(
                        () -> changes.apply(CLUSTER, new QuotaChangeRequest(APP_PARTS, Map.of(), List.of(LIMIT), "e1")))
                .hasMessage("The Kafka cluster refused removing the producer byte rate for user app: not allowed");
    }

    @Test
    void aChangeTheBrokerRefusesIsAProblemAndIsNotApplied() {
        QuotaPreview refused = preview(APP, Count.exact(1), "e1", true);
        when(driver.preview(any(), any()))
                .thenReturn(new QuotaPreview(
                        refused.preview(),
                        refused.affected(),
                        List.of("producer_byte_rate is not valid"),
                        false,
                        true));

        assertThatThrownBy(() -> changes.apply(CLUSTER, lower("e1")))
                .isInstanceOf(KafkaProblemException.class)
                .hasMessageContaining("not valid");

        verify(driver, never()).apply(any(), any(), any());
    }

    @Test
    void aChangeNeedsAPreviewFirstAndASetOrARemove() {
        when(driver.preview(any(), any())).thenReturn(preview(APP, Count.exact(1), "e1", true));

        assertThatThrownBy(() -> changes.apply(CLUSTER, lower(null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Preview first");
        assertThatThrownBy(() -> quotas.preview(CLUSTER, new QuotaChangeRequest(APP_PARTS, Map.of(), List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one limit");
        assertThatThrownBy(() -> quotas.preview(
                        CLUSTER, new QuotaChangeRequest(APP_PARTS, Map.of(LIMIT, 1.0), List.of(LIMIT), null)))
                .hasMessageContaining("not both");
    }

    @Test
    void aClusterWhoseQuotaApisAreUnavailableIsAProblemNotAnError() {
        when(driver.capability())
                .thenReturn(Assessment.unavailable("The broker serves no DescribeClientQuotas.", Optional.empty()));

        assertThatThrownBy(() -> quotas.list(CLUSTER, null, null)).hasMessageContaining("DescribeClientQuotas");
    }

    @Test
    void aChangeTheClusterDidNotConfirmIsInDoubt() {
        when(driver.preview(any(), any())).thenReturn(preview(APP, Count.exact(1), "approved", true));
        when(driver.apply(any(), any(), any())).thenThrow(Unanswered.timeout(Dispatch.IN_DOUBT));

        assertThatThrownBy(() -> changes.replay(held("approved"))).hasMessageContaining(Unanswered.ADVICE);

        verify(audit).inDoubt(any(), contains(Unanswered.WORDS));
        verify(audit, never()).fail(any(), any());
    }

    @Test
    void aChangeThatNeverLeftIsFailed() {
        when(driver.preview(any(), any())).thenReturn(preview(APP, Count.exact(1), "approved", true));
        when(driver.apply(any(), any(), any())).thenThrow(Unanswered.timeout(Dispatch.NOT_SENT));

        assertThatThrownBy(() -> changes.replay(held("approved"))).isInstanceOf(RuntimeException.class);

        verify(audit).fail(any(), any());
        verify(audit, never()).inDoubt(any(), any());
    }
}
