package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.messaging.BulkOutcome;
import io.github.sudoitir.openbroker.messaging.OutboundMessage;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.AddressSettingDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.DivertDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.SecuritySettingDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigService.Source;
import io.github.sudoitir.rahdar.feature.brokerconfig.PermissionType;
import io.github.sudoitir.rahdar.feature.brokerconfig.internal.persistence.BrokerConfigDeclarationEntity.ApplyMode;
import io.github.sudoitir.rahdar.feature.messages.MessageAction;
import io.github.sudoitir.rahdar.feature.messages.MessageService;
import io.github.sudoitir.rahdar.feature.messages.ProduceService;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.MessageActionRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.SendMessageRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceSide;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.PackedText;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.MessageKind;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder;
import io.github.sudoitir.rahdar.platform.broker.SendInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSecrets;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator.QueueLocation;
import io.github.sudoitir.rahdar.support.Unanswered;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/**
 * The declared configuration, a bridge's sign-in, a sent message and an action on messages behind the real gate: held they change nothing,
 * approved they run once as they were asked for, they are refused when what they act on moved, and neither a password
 * nor a message can be read in anything that is kept of them.
 */
class ConfigAndSendGatingIntegrationTest extends GatedAccessTestBase {

    private static final String DECLARE = "artemis.configuration.declare";
    /** Its accent is a code point of its own as well: joined to its letter it would be another password. */
    private static final String BRIDGE_HELD = "held bridge value e\u0301";

    private static final String IN_DOUBT = "The confirmation never came back: it may or may not be there.";
    /** The accent is a code point of its own, which the canonical form of a text would join to its letter. */
    private static final String BODY = "body-s3cret e\u0301";

    @Autowired
    BrokerConfigService config;

    @Autowired
    ClusterSecrets secrets;

    @Autowired
    MessageService messages;

    @Autowired
    OperationTypes types;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    BrokerNodeRepository nodes;

    @Autowired
    ProduceService produce;

    @MockitoBean
    RecordEncoder encoder;

    @MockitoSpyBean
    SystemExtensions extensions;

    @MockitoBean
    BrokerMessages broker;

    @MockitoBean
    QueueLocator locator;

    private UUID clusterId;
    private UUID nodeId;
    private Person requester;
    private Person approver;

    @BeforeEach
    void cluster() {
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "held-" + UUID.randomUUID(), null, null))
                .getId();
        BrokerNodeEntity node = BrokerNodeEntity.fromSeed(
                clusterId, "a", "PRIMARY", UUID.randomUUID().toString());
        node.attachSeedUrl("http://a:8161/console/jolokia");
        nodeId = nodes.save(node).getId();
        bound("orders.addr");
        requester = newUser("*");
        approver = newUser(GateTestKit.APPROVER_PERMISSION, "cluster:read");
        approversAre(approver);
    }

    @AfterEach
    void removeCluster() {
        clusters.deleteById(clusterId);
    }

    private void bound(String address) {
        when(locator.locate(clusterId, "orders"))
                .thenReturn(List.of(new QueueLocation(nodeId, "orders", address, "ANYCAST", 0L)));
    }

    private static BrokerConfigDocument document(double multiplier) {
        return new BrokerConfigDocument(
                1,
                List.of(),
                List.of(new AddressSettingDecl("orders.#", Map.of("redeliveryMultiplier", multiplier))),
                List.of(),
                List.of(),
                List.of());
    }

    private void save(double multiplier) {
        config.save(clusterId, document(multiplier), null, "a reason", Source.EDIT);
    }

    private int revision() {
        return config.current(clusterId)
                .map(BrokerConfigService.CurrentRevision::revision)
                .orElse(0);
    }

    /** Everything kept of the changes to this cluster that somebody can read. */
    private String kept() {
        return jdbc.queryForList(
                        "SELECT to_jsonb(h)::text FROM held_operation h WHERE cluster_id = ?", String.class, clusterId)
                + jdbc.queryForList(
                                "SELECT to_jsonb(o)::text FROM operation_run o WHERE cluster_id = ?",
                                String.class,
                                clusterId)
                        .toString()
                + jdbc.queryForList(
                        "SELECT to_jsonb(a)::text FROM audit_event a WHERE cluster_id = ?", String.class, clusterId)
                + provider.requests;
    }

    private List<String> runs() {
        return jdbc.queryForList(
                "SELECT type || ' ' || state FROM operation_run WHERE cluster_id = ? ORDER BY id",
                String.class,
                clusterId);
    }

    // ---- the declaration ---------------------------------------------------------

    @Test
    void aHeldSaveChangesNothingUntilItIsApprovedAndThenSavesExactlyWhatWasAsked() {
        arm();
        UUID held = hold(requester, () -> save(2.5));
        assertThat(revision()).isZero();
        assertTraits(DECLARE, Trait.SETTINGS);
        assertThat(lastRequest(DECLARE).display().toString())
                .contains("redeliveryMultiplier 2.5")
                .contains("a reason");

        approve(approver, held);
        awaitState(held, HeldState.SUCCEEDED);

        assertThat(revision()).isEqualTo(1);
        assertThat(config.current(clusterId).orElseThrow().document()).isEqualTo(document(2.5));
        assertThat(runs()).containsExactly(DECLARE + " SUCCEEDED");
    }

    @Test
    void aHeldSaveThatChangesWhoMayDoWhatIsAccessControlAndItsDocumentIsNotShown() {
        arm();
        BrokerConfigDocument document = new BrokerConfigDocument(
                1,
                List.of(),
                List.of(),
                List.of(new SecuritySettingDecl("orders.#", Map.of(PermissionType.SEND, Set.of("apps")))),
                List.of(new DivertDecl(
                        "copy", "orders", "audit", null, false, null, "com.acme.Sign", Map.of("key", "div-s3cret"))),
                List.of());

        UUID held = hold(requester, () -> config.save(clusterId, document, null, null, Source.EDIT));

        assertTraits(DECLARE, Trait.SETTINGS, Trait.ACCESS_CONTROL);
        String packed = PackedText.pack(JsonMapper.builder().build().writeValueAsString(document));
        assertThat(kept()).doesNotContain("div-s3cret").doesNotContain(packed.substring(20, 60));
        assertThat(lastRequest(DECLARE).params()).contains("\"document\":\"[redacted]\"");
        approve(approver, held);
        awaitState(held, HeldState.SUCCEEDED);
        assertThat(config.current(clusterId).orElseThrow().document()).isEqualTo(document);
    }

    @Test
    void aHeldSaveIsRefusedOnceAnotherRevisionWasSaved() {
        arm();
        UUID held = hold(requester, () -> save(2.5));
        UUID other = hold(requester, () -> save(3.5));
        approve(approver, other);
        awaitState(other, HeldState.SUCCEEDED);

        approve(approver, held);
        awaitState(held, HeldState.REFUSED);

        assertThat(config.current(clusterId).orElseThrow().document()).isEqualTo(document(3.5));
        assertThat(runs()).containsExactly(DECLARE + " SUCCEEDED");
    }

    @Test
    void whoMayNotEditTheDeclarationIsRefusedBeforeTheGate() {
        arm();
        signIn(newUser("cluster:read"));

        assertThatThrownBy(() -> save(2.5)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> config.configure(clusterId, ApplyMode.CONFIG_MANAGED, true, List.of()))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> config.forgetBridgeCredential(clusterId, "dc2"))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> config.setBridgeCredential(clusterId, "dc2", null, "x"))
                .isInstanceOf(RuntimeException.class);

        assertThat(provider.requests).isEmpty();
        assertThat(revision()).isZero();
    }

    @Test
    void aHeldChangeOfTheModeIsRefusedOnceTheModeChanged() {
        signIn(requester);
        save(2.5);
        arm();
        UUID held =
                hold(requester, () -> config.configure(clusterId, ApplyMode.CONFIG_MANAGED, true, List.of("tmp.#")));
        UUID other = hold(requester, () -> config.configure(clusterId, ApplyMode.RAHDAR_MANAGED, true, List.of()));
        assertThat(lastRequest("artemis.configuration.set-mode").display().toString())
                .contains("Undeclared items", "not reported", "reported");
        approve(approver, other);
        awaitState(other, HeldState.SUCCEEDED);

        approve(approver, held);
        awaitState(held, HeldState.REFUSED);

        signIn(requester);
        assertThat(config.get(clusterId).applyMode()).isEqualTo(ApplyMode.RAHDAR_MANAGED);
        assertThat(config.get(clusterId).reportUndeclared()).isTrue();
    }

    @Test
    void anExclusionInAnotherUnicodeFormIsNotAChangeOfTheMode() {
        signIn(requester);
        save(2.5);
        config.configure(clusterId, ApplyMode.RAHDAR_MANAGED, true, List.of("cafe\u0301.#"));
        arm();
        UUID held = hold(requester, () -> config.configure(clusterId, ApplyMode.CONFIG_MANAGED, true, List.of()));

        approve(approver, held);
        awaitState(held, HeldState.SUCCEEDED);

        signIn(requester);
        assertThat(config.get(clusterId).applyMode()).isEqualTo(ApplyMode.CONFIG_MANAGED);
    }

    // ---- a bridge's sign-in --------------------------------------------------------

    @Test
    void theSameSignInAskedForTwiceIsOneRequest() {
        arm();
        UUID held = hold(requester, () -> config.setBridgeCredential(clusterId, "dc2", "bridge", BRIDGE_HELD));

        assertThat(hold(requester, () -> config.setBridgeCredential(clusterId, "dc2", "bridge", BRIDGE_HELD)))
                .isEqualTo(held);
        assertThat(hold(requester, () -> config.setBridgeCredential(clusterId, "dc2", "bridge", "another")))
                .isNotEqualTo(held);
    }

    @Test
    void aHeldSignInIsStoredWhenApprovedAndItsPasswordIsNowhereToBeRead() {
        arm();
        UUID held = hold(requester, () -> config.setBridgeCredential(clusterId, "dc2", "bridge", BRIDGE_HELD));
        assertThat(secrets.resolve(clusterId, "dc2")).isEmpty();
        assertThat(kept()).contains("dc2").doesNotContain(BRIDGE_HELD);

        approve(approver, held);
        awaitState(held, HeldState.SUCCEEDED);

        assertThat(secrets.resolve(clusterId, "dc2").orElseThrow().password()).isEqualTo(BRIDGE_HELD);
        assertThat(kept()).doesNotContain(BRIDGE_HELD);
        assertThat(runs()).containsExactly("artemis.bridge-credential.set SUCCEEDED");
    }

    @Test
    void aSignInStoredAgainIsNotTheOneThatWasToBeForgotten() {
        signIn(requester);
        config.setBridgeCredential(clusterId, "dc2", "bridge", "one");
        arm();
        UUID held = hold(requester, () -> config.forgetBridgeCredential(clusterId, "dc2"));
        assertTraits("artemis.bridge-credential.forget", Trait.SETTINGS, Trait.DESTRUCTIVE);
        secrets.store(clusterId, "dc2", "bridge", "one");

        approve(approver, held);
        awaitState(held, HeldState.REFUSED);

        assertThat(secrets.resolve(clusterId, "dc2")).isPresent();
    }

    // ---- a message -----------------------------------------------------------------

    /** The request, its requester's inbox and the operation all say that nobody can tell. */
    private void assertInDoubt(UUID held, String type) {
        awaitState(held, HeldState.OUTCOME_UNKNOWN);
        assertThat(runs()).containsExactly(type + " OUTCOME_UNKNOWN");
        assertThat(jdbc.queryForObject(
                        "SELECT title || ' ' || body FROM inbox_item WHERE recipient_id = ? AND dedupe_key = ?",
                        String.class,
                        requester.id(),
                        "held-outcome:" + held))
                .startsWith("Outcome unknown: ")
                .contains("may or may not");
        assertThat(jdbc.queryForObject("SELECT outcome_detail FROM held_operation WHERE id = ?", String.class, held))
                .contains("may or may not");
    }

    @Test
    void anApprovedMessageWhoseConfirmationNeverCameIsNotReportedAsSent() {
        when(broker.sendTo(any(), any(), any(), any())).thenThrow(new SendInDoubtException(IN_DOUBT, null));
        arm();
        UUID held = hold(requester, this::send);

        approve(approver, held);

        assertInDoubt(held, "message.send");
        verify(broker).sendTo(any(), any(), any(), any());
    }

    @Test
    void anApprovedRecordWhoseConfirmationNeverCameIsNotReportedAsProduced() {
        ResourceId topic = ResourceId.of("kafka.topic", "orders");
        LogBounds bounds = mock(LogBounds.class);
        when(bounds.partitions(clusterId, topic)).thenReturn(new TreeMap<>(Map.of(0, new LogBounds.Bounds(0, 1))));
        doReturn(bounds).when(extensions).require(clusterId, LogBounds.class);
        when(encoder.encode(eq(clusterId), any(), any(), any()))
                .thenReturn(new RecordEncoder.Encoded(
                        "v".getBytes(StandardCharsets.UTF_8),
                        RecordEncoder.Encoding.TEXT,
                        null,
                        null,
                        null,
                        null,
                        null,
                        true));
        when(broker.produce(any(), any(), any(), any(), any(), any()))
                .thenThrow(new SendInDoubtException(IN_DOUBT, null));
        ProduceSide side = new ProduceSide("TEXT", "v", null, null);
        signIn(requester);
        String etag = produce.preview(clusterId, topic, new ProduceRequest(0, side, side, List.of(), null))
                .etag();
        arm();
        UUID held = hold(
                requester, () -> produce.produce(clusterId, topic, new ProduceRequest(0, side, side, List.of(), etag)));

        approve(approver, held);

        assertInDoubt(held, "message.produce");
        verify(broker).produce(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aLargeMessageIsSentHeldOrNot() {
        String large = "x".repeat(200_000);
        Runnable send = () -> messages.send(
                clusterId, "orders", null, new SendMessageRequest(MessageKind.TEXT, true, large, null, null), false);
        signIn(requester);
        send.run();
        arm();
        UUID held = hold(requester, send);

        approve(approver, held);
        awaitState(held, HeldState.SUCCEEDED);

        verify(broker, times(2)).sendTo(any(), any(), any(), any());
    }

    private void send() {
        messages.send(
                clusterId,
                "orders",
                null,
                new SendMessageRequest(
                        MessageKind.TEXT,
                        true,
                        BODY,
                        Map.of("correlationId", "corr-s3cret"),
                        Map.of("rate", 0.5, "tenant", "prop-s3cret")),
                false);
    }

    private void assertNothingOfTheMessageIsKept() {
        assertThat(kept())
                .contains("\"SEND_MESSAGE\"", "orders")
                .doesNotContain("body-s3cret")
                .doesNotContain("corr-s3cret")
                .doesNotContain("prop-s3cret");
    }

    @Test
    void aHeldMessageIsSentOnceExactlyAsItWasWrittenAndNothingOfItIsKept() {
        arm();
        UUID held = hold(requester, this::send);
        verify(broker, never()).sendTo(any(), any(), any(), any());

        approve(approver, held);
        awaitState(held, HeldState.SUCCEEDED);

        ArgumentCaptor<OutboundMessage> sent = ArgumentCaptor.forClass(OutboundMessage.class);
        verify(broker).sendTo(eq(clusterId), eq(nodeId), eq(ResourceRef.destination("orders.addr")), sent.capture());
        assertThat(new String(sent.getValue().body().bytes().orElseThrow().toByteArray(), StandardCharsets.UTF_8))
                .isEqualTo(BODY);
        assertThat(sent.getValue().headers().correlationId()).contains("corr-s3cret");
        assertThat(sent.getValue().properties()).hasSize(2);
        assertThat(runs()).containsExactly("message.send SUCCEEDED");
        assertNothingOfTheMessageIsKept();
    }

    // ---- an action on messages that does not reach them all --------------------------

    private static final BrokerConnectionException DOWN =
            new BrokerConnectionException(BrokerConnectionException.Kind.UNREACHABLE, "The broker is down.");

    private UUID heldAction(MessageAction action, List<String> ids) {
        when(broker.identity(any(), any(UUID.class), any())).thenReturn("orders@a");
        arm();
        return hold(
                requester,
                () -> messages.execute(
                        clusterId, "orders", null, action, new MessageActionRequest(ids, null, null), false, false));
    }

    private Map<String, Object> outcomeOf(UUID held) {
        return jdbc.queryForMap(
                "SELECT h.outcome_detail, r.state, r.affected_count FROM held_operation h"
                        + " JOIN operation_run r ON r.id = h.id WHERE h.id = ?",
                held);
    }

    private static List<String> firstIds(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(String::valueOf).toList();
    }

    @Test
    void anApprovedRetryThatReachedNoMessageHasFailedAlsoWhenOneOfThemWasLeftOutFirst() {
        when(broker.countBy(any(), any(), any(), any())).thenReturn(Map.of("orders.in", 1L));
        when(broker.ids(any(), any(), any(), any())).thenReturn(Set.of("1"));
        when(broker.byIds(any(), any(), any(), any(), any())).thenThrow(DOWN);
        UUID held = heldAction(MessageAction.RETRY, List.of("1", "2"));

        approve(approver, held);
        awaitState(held, HeldState.FAILED);

        assertThat(outcomeOf(held))
                .containsEntry("state", "FAILED")
                .extractingByKey("outcome_detail")
                .asString()
                .startsWith("0 of 2 done, 2 not done: The broker is down.");
    }

    @Test
    void anApprovedDeleteThatStoppedPartWayHasNotSucceededAndItsRunIsPartial() {
        when(broker.byIds(any(), any(), any(), any(), any()))
                .thenReturn(BulkOutcome.of(50))
                .thenThrow(DOWN);
        UUID held = heldAction(MessageAction.DELETE, firstIds(60));

        approve(approver, held);
        awaitState(held, HeldState.FAILED);

        assertThat(outcomeOf(held))
                .containsEntry("state", "PARTIAL")
                .containsEntry("affected_count", 50L)
                .containsEntry("outcome_detail", "50 of 60 done, 10 not done: The broker is down.");
    }

    @Test
    void anApprovedDeleteThatWasNotAllConfirmedEndsAsUnknown() {
        when(broker.byIds(any(), any(), any(), any(), any()))
                .thenReturn(BulkOutcome.of(50))
                .thenThrow(Unanswered.change());
        UUID held = heldAction(MessageAction.DELETE, firstIds(120));

        approve(approver, held);
        awaitState(held, HeldState.OUTCOME_UNKNOWN);

        assertThat(outcomeOf(held))
                .containsEntry("state", "OUTCOME_UNKNOWN")
                .extractingByKey("outcome_detail")
                .asString()
                .startsWith("50 of 120 done, 50 not confirmed, 20 not done");
    }

    @Test
    void aHeldMessageIsRefusedOnceItsQueueIsBoundElsewhere() {
        arm();
        UUID held = hold(requester, this::send);
        bound("other.addr");

        approve(approver, held);
        awaitState(held, HeldState.REFUSED);

        verify(broker, never()).sendTo(any(), any(), any(), any());
    }

    @Test
    void whatTheBrokerSaysOfAMessageItRefusedIsNotKept() {
        when(broker.sendTo(any(), any(), any(), any()))
                .thenThrow(new BrokerConnectionException(
                        BrokerConnectionException.Kind.NOT_AUTHORIZED, "cannot send 'body-s3cret'"));
        arm();
        UUID held = hold(requester, this::send);

        approve(approver, held);
        awaitState(held, HeldState.FAILED);

        assertThat(runs()).containsExactly("message.send FAILED");
        assertNothingOfTheMessageIsKept();
    }

    @Test
    void aFailureOfAnyOtherKindIsNotKeptInTheOperationEither() {
        when(broker.sendTo(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("cannot convert 'body-s3cret'"));
        signIn(requester);

        assertThatThrownBy(this::send).isInstanceOf(IllegalStateException.class).hasMessageContaining("body-s3cret");

        assertThat(runs()).containsExactly("message.send FAILED");
        assertNothingOfTheMessageIsKept();
    }

    // ---- by type -------------------------------------------------------------------

    private void run(String type, Map<String, Object> input) {
        types.run(type, input, types.preview(type, input).etag());
    }

    @Test
    void theDeclarationItsModeAndAForgottenSignInRunByTheirType() {
        signIn(requester);
        String id = clusterId.toString();
        config.setBridgeCredential(clusterId, "dc2", "bridge", "one");

        run(
                DECLARE,
                Map.of(
                        "clusterId",
                        id,
                        "xml",
                        "<core xmlns=\"urn:activemq:core\"><address-settings><address-setting match=\"orders.#\">"
                                + "<max-delivery-attempts>7</max-delivery-attempts></address-setting>"
                                + "</address-settings></core>"));
        run(
                "artemis.configuration.set-mode",
                Map.of("clusterId", id, "applyMode", "CONFIG_MANAGED", "reportUndeclared", true));
        run("artemis.bridge-credential.forget", Map.of("clusterId", id, "ref", "dc2"));

        assertThat(revision()).isEqualTo(1);
        assertThat(config.get(clusterId).applyMode()).isEqualTo(ApplyMode.CONFIG_MANAGED);
        assertThat(secrets.resolve(clusterId, "dc2")).isEmpty();
        assertThatThrownBy(
                        () -> types.preview("artemis.bridge-credential.forget", Map.of("clusterId", id, "ref", "dc2")))
                .isInstanceOf(NotFoundException.class);
        for (String unpublished : List.of("message.send", "artemis.bridge-credential.set")) {
            assertThatThrownBy(() -> types.preview(unpublished, Map.of("clusterId", id)))
                    .isInstanceOf(NotFoundException.class);
        }
    }
}
