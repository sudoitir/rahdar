package io.github.sudoitir.rahdar.system.rabbitmq;

import static io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqFixtures.ETAG;
import static io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqFixtures.change;
import static io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqFixtures.preview;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.operation.OperationResult;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.support.Unanswered;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.AccessRuleClear;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.ExchangeCreate;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.NamespaceCreate;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.NamespaceDelete;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.QueueCreate;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.RouteDelete;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqOps.Verb;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.CreatedView;
import io.github.sudoitir.rahdar.system.rabbitmq.web.RabbitMqViews.RabbitMqChangeResult;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** A change is previewed, refused when its etag moved, held by the gate, audited and run under the etag. */
class RabbitMqChangesTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String VHOST =
            ResourceId.of(RabbitMqIds.VHOST, "orders").format();

    private final AuditService audit = mock(AuditService.class);
    private final RabbitMqOps ops = mock(RabbitMqOps.class);
    private final OperationGate gate = mock(OperationGate.class);
    private final RabbitMqChanges changes =
            new RabbitMqChanges(ops, gate, audit, mock(ActorResolver.class), mock(ApplicationEventPublisher.class));

    RabbitMqChangesTest() {
        when(audit.begin(any(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(mock(AuditEvent.class));
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
    }

    @Test
    void aChangeRunsUnderThePreviewsEtagAndRecordsWhatChanged() {
        when(ops.preview(eq(CLUSTER), any(), eq(Verb.DELETE), any()))
                .thenReturn(preview(ETAG, 12, change(RabbitMqIds.DESCRIPTION, "old", null)));
        when(ops.execute(eq(CLUSTER), any(), eq(Verb.DELETE), any(), eq(ETAG))).thenReturn(OperationResult.done());

        RabbitMqChangeResult result = changes.apply(new NamespaceDelete(CLUSTER, VHOST, Map.of(), ETAG));

        assertThat(result.id()).isEqualTo(VHOST);
        assertThat(result.identityBasis()).isEqualTo("CONFIGURATION");
        assertThat(result.changes()).hasSize(1);
        assertThat(result.changes().getFirst().before()).isEqualTo("old");
        assertThat(result.changes().getFirst().after()).isNull();
        verify(audit)
                .begin(
                        any(),
                        eq("DELETE_NAMESPACE"),
                        eq("NAMESPACE"),
                        eq("orders"),
                        eq(CLUSTER),
                        isNull(),
                        any(),
                        eq(false));
        verify(audit).finish(any(), eq(false), anyLong(), isNull(), any());
    }

    @Test
    void aChangeWhoseEtagIsNotThePreviewsNeverReachesTheGate() {
        when(ops.preview(eq(CLUSTER), any(), any(), any())).thenReturn(preview("etag-2", 0));

        var namespaceCreate = new NamespaceCreate(CLUSTER, VHOST, Map.of(), ETAG);
        assertThatThrownBy(() -> changes.apply(namespaceCreate)).isInstanceOf(StalePreviewException.class);
        var namespaceCreate2 = new NamespaceCreate(CLUSTER, VHOST, Map.of(), null);
        assertThatThrownBy(() -> changes.apply(namespaceCreate2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Preview first");

        verify(gate, never()).run(any(), any());
    }

    @Test
    void everyKindOfChangeIsHandedToTheGate() {
        when(ops.preview(eq(CLUSTER), any(), any(), any())).thenReturn(preview(ETAG, 0));
        when(ops.execute(eq(CLUSTER), any(), any(), any(), any())).thenReturn(OperationResult.done());
        String policy = ResourceId.of(RabbitMqIds.POLICY, "/", "ha").format();
        String binding = ResourceId.of(RabbitMqIds.BINDING, "/", "x", "q", "k").format();
        String permission = ResourceId.of(RabbitMqIds.PERMISSION, "/", "app").format();

        List<RabbitMqChanges.Change> all = List.of(
                new NamespaceCreate(CLUSTER, VHOST, Map.of(), ETAG),
                new RabbitMqChanges.NamespaceUpdate(CLUSTER, VHOST, Map.of(), ETAG),
                new NamespaceDelete(CLUSTER, VHOST, Map.of(), ETAG),
                new RabbitMqChanges.RouteCreate(CLUSTER, binding, Map.of(), ETAG),
                new RouteDelete(CLUSTER, binding, Map.of(), ETAG),
                new RabbitMqChanges.PolicySet(CLUSTER, policy, Map.of(), ETAG),
                new RabbitMqChanges.PolicyClear(CLUSTER, policy, Map.of(), ETAG),
                new RabbitMqChanges.AccessRuleSet(CLUSTER, permission, Map.of(), ETAG),
                new AccessRuleClear(CLUSTER, permission, Map.of(), ETAG));

        all.forEach(changes::apply);

        verify(gate, times(9)).run(any(), any());
        assertThat(all).extracting(c -> c.type().gateType()).doesNotHaveDuplicates();
    }

    @Test
    void theGatesEstimateNamesWhatIsDoneAndWhatTheEtagDoesNotTellApart() {
        when(ops.preview(eq(CLUSTER), any(), eq(Verb.DELETE), any())).thenReturn(preview(ETAG, 0));

        Effect effect = changes.estimate(new RouteDelete(
                CLUSTER, ResourceId.of(RabbitMqIds.SHOVEL, "/", "s").format(), Map.of(), ETAG));

        assertThat(effect.etag()).isEqualTo(ETAG);
        assertThat(effect.detail())
                .startsWith("Delete shovel / / s.")
                .contains("RabbitMQ does not tell a recreated resource apart");
    }

    @Test
    void whatAShovelWasDefinedWithIsShownWithoutItsPasswords() {
        String definition = "{\"src-uri\":\"amqp://app:s3cret@old:5672/%2f\",\"src-queue\":\"orders\","
                + "\"dest-uri\":[\"amqps://app:0ther@new\"]}";
        when(ops.preview(eq(CLUSTER), any(), any(), any()))
                .thenReturn(preview(ETAG, 0, change("shovel.definition", definition, null)));
        when(ops.execute(eq(CLUSTER), any(), any(), any(), any())).thenReturn(OperationResult.done());

        RabbitMqChangeResult result = changes.apply(new RouteDelete(
                CLUSTER, ResourceId.of(RabbitMqIds.SHOVEL, "/", "s").format(), Map.of(), ETAG));

        assertThat(result.changes().getFirst().before())
                .contains("orders", "old:5672", "new")
                .doesNotContain("s3cret", "0ther");
        assertThat(RabbitMqOps.view(
                                preview(ETAG, 0, change("shovel.definition", definition, null)),
                                Verb.DELETE,
                                "",
                                List.of())
                        .toString())
                .doesNotContain("s3cret", "0ther");
    }

    @Test
    void aCreateCarriesThePreviewsEtagWhenItIsSent() {
        ResourceId queue = ResourceId.of(RabbitMqIds.CLASSIC_QUEUE, "/", "q");
        when(ops.preview(eq(CLUSTER), eq(queue), eq(Verb.CREATE), any())).thenReturn(preview(ETAG, 0));
        when(ops.execute(eq(CLUSTER), eq(queue), eq(Verb.CREATE), any(), eq(ETAG)))
                .thenReturn(OperationResult.done());

        CreatedView created = changes.create(new QueueCreate(CLUSTER, queue.format(), Map.of(), ETAG));
        changes.create(new QueueCreate(CLUSTER, queue.format(), Map.of(), null));

        assertThat(created.id()).isEqualTo(queue.format());
        verify(ops).execute(CLUSTER, queue, Verb.CREATE, Map.of(), null);
        verify(gate, times(2)).run(any(), any());
        var stale = new QueueCreate(CLUSTER, queue.format(), Map.of(), "stale");
        assertThatThrownBy(() -> changes.create(stale)).isInstanceOf(StalePreviewException.class);
        verify(gate, times(2)).run(any(), any());
    }

    @Test
    void aCreateIsGatedOnceAndRecordedAsTheResourceItMakes() {
        String exchange = ResourceId.of(RabbitMqIds.EXCHANGE, "/", "events").format();
        when(ops.execute(eq(CLUSTER), any(), eq(Verb.CREATE), any(), isNull())).thenReturn(OperationResult.done());

        changes.create(new ExchangeCreate(CLUSTER, exchange, Map.of(), null));

        verify(gate).run(any(), any());
        verify(audit)
                .begin(
                        any(),
                        eq("CREATE_DESTINATION"),
                        eq("DESTINATION"),
                        eq("events"),
                        eq(CLUSTER),
                        isNull(),
                        any(),
                        eq(false));
        verify(audit).finish(any(), eq(false), eq(1L), isNull(), any());
    }

    @Test
    void aCreateIsKeyedToWhatTheBrokerHas() {
        var change = new QueueCreate(
                CLUSTER, ResourceId.of(RabbitMqIds.QUORUM_QUEUE, "/", "q").format(), Map.of(), null);
        when(ops.preview(eq(CLUSTER), any(), eq(Verb.CREATE), any()))
                .thenReturn(preview(ETAG, 0), preview("somebody created it", 0));

        assertThat(changes.estimate(change).etag()).isEqualTo(ETAG);
        assertThat(changes.estimate(change).etag()).isNotEqualTo(ETAG);
        assertThat(RabbitMqChanges.summary(change)).isEqualTo("Create quorum queue / / q.");
    }

    @Test
    void theNounOfAResourceIsInPlainWords() {
        assertThat(RabbitMqChanges.noun(ResourceId.of(RabbitMqIds.VHOST, "v"))).isEqualTo("virtual host");
        assertThat(RabbitMqChanges.noun(ResourceId.of(RabbitMqIds.EXCHANGE_BINDING, "v", "a", "b", "k")))
                .isEqualTo("exchange binding");
        assertThat(RabbitMqChanges.noun(ResourceId.of(RabbitMqIds.TOPIC_PERMISSION, "v", "u", "e")))
                .isEqualTo("topic permission");
        assertThat(RabbitMqChanges.noun(ResourceId.of(RabbitMqIds.POLICY, "v", "p")))
                .isEqualTo("policy");
    }

    @Test
    void aDeleteTheBrokerDidNotConfirmIsInDoubtAndSaysToCheck() {
        when(ops.preview(eq(CLUSTER), any(), eq(Verb.DELETE), any())).thenReturn(preview(ETAG, 0));
        when(ops.execute(eq(CLUSTER), any(), eq(Verb.DELETE), any(), eq(ETAG))).thenThrow(Unanswered.change());

        var delete = new NamespaceDelete(CLUSTER, VHOST, Map.of(), ETAG);
        assertThatThrownBy(() -> changes.apply(delete)).hasMessageContaining(Unanswered.ADVICE);

        verify(audit).inDoubt(any(), contains(Unanswered.WORDS));
        verify(audit, never()).fail(any(), any());
    }

    @Test
    void aCreateTheBrokerDidNotConfirmIsInDoubt() {
        String exchange = ResourceId.of(RabbitMqIds.EXCHANGE, "/", "events").format();
        when(ops.execute(eq(CLUSTER), any(), eq(Verb.CREATE), any(), isNull())).thenThrow(Unanswered.change());

        var create = new ExchangeCreate(CLUSTER, exchange, Map.of(), null);
        assertThatThrownBy(() -> changes.create(create)).hasMessageContaining(Unanswered.ADVICE);

        verify(audit).inDoubt(any(), contains(Unanswered.WORDS));
        verify(audit, never()).fail(any(), any());
    }

    @Test
    void aCreateThatNeverLeftOrWasRefusedIsFailed() {
        String exchange = ResourceId.of(RabbitMqIds.EXCHANGE, "/", "events").format();
        when(ops.execute(eq(CLUSTER), any(), eq(Verb.CREATE), any(), isNull()))
                .thenThrow(Unanswered.notSent(), new IllegalArgumentException("inequivalent arg"));

        var create = new ExchangeCreate(CLUSTER, exchange, Map.of(), null);
        assertThatThrownBy(() -> changes.create(create)).hasMessage(Unanswered.WORDS);
        assertThatThrownBy(() -> changes.create(create)).hasMessage("inequivalent arg");

        verify(audit).fail(any(), eq(Unanswered.WORDS));
        verify(audit).fail(any(), eq("inequivalent arg"));
        verify(audit, never()).inDoubt(any(), any());
    }
}
