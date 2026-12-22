package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.ProduceService.Outcome;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceHeader;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProducePreviewView;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.ProduceSide;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.InvalidRecordException;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.Produced;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Encoded;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Encoding;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Side;
import io.github.sudoitir.rahdar.platform.broker.SchemaBindingLookup;
import io.github.sudoitir.rahdar.platform.broker.SendInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

/** A record is previewed, pinned to its etag, gated, sent and audited without its content (ADR-0240). */
class MessageServiceProduceTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final ResourceId TOPIC = ResourceId.of("kafka.topic", "orders");
    private static final String SECRET = "card-4111-secret";

    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final SystemExtensions extensions = mock(SystemExtensions.class);
    private final LogBounds logBounds = mock(LogBounds.class);
    private final RecordEncoder encoder = mock(RecordEncoder.class);
    private final SchemaBindingLookup bindings = mock(SchemaBindingLookup.class);
    private final BrokerMessages messages = mock(BrokerMessages.class);
    private final AuditService audit = mock(AuditService.class);
    private final OperationGate gate = mock(OperationGate.class);
    private final AuditEvent event = mock(AuditEvent.class);
    private int valueVersion = 4;
    private ProduceService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ActorResolver actors = mock(ActorResolver.class);
        when(actors.resolve()).thenReturn(mock(Actor.class));
        when(gate.run(any(), any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(1)).get());
        when(extensions.require(CLUSTER, LogBounds.class)).thenReturn(logBounds);
        when(logBounds.partitions(CLUSTER, TOPIC))
                .thenReturn(new TreeMap<>(Map.of(0, new LogBounds.Bounds(0, 10), 1, new LogBounds.Bounds(0, 20))));
        when(encoder.encode(eq(CLUSTER), eq("orders"), any(), any())).thenAnswer(call -> {
            Side side = call.getArgument(2);
            RecordEncoder.Input input = call.getArgument(3);
            if (input.encoding() == Encoding.NONE) {
                return new Encoded(null, Encoding.NONE, null, null, null, null, null, true);
            }
            if (input.encoding() == Encoding.REGISTRY) {
                return new Encoded(
                        (input.content() + "|v" + valueVersion).getBytes(StandardCharsets.UTF_8),
                        Encoding.REGISTRY,
                        "orders-" + side.field(),
                        valueVersion,
                        17,
                        "AVRO",
                        null,
                        true);
            }
            return new Encoded(
                    input.content().getBytes(StandardCharsets.UTF_8),
                    input.encoding(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    true);
        });
        when(audit.begin(any(), anyString(), anyString(), anyString(), any(), any(), any(), any(Boolean.class)))
                .thenReturn(event);
        service = new ProduceService(access, extensions, encoder, bindings, messages, audit, actors, gate);
    }

    private static ProduceSide text(String content) {
        return new ProduceSide("TEXT", content, null, null);
    }

    private static ProduceSide none() {
        return new ProduceSide("NONE", null, null, null);
    }

    private static ProduceRequest request(Integer partition, ProduceSide key, ProduceSide value, String etag) {
        return new ProduceRequest(partition, key, value, List.of(new ProduceHeader("tenant", "eu", "TEXT")), etag);
    }

    @Test
    void thePreviewSaysHowThePartitionIsChosenAndWritesNothing() {
        ProducePreviewView keyed = service.preview(CLUSTER, TOPIC, request(null, text("order-7"), text("v"), null));
        ProducePreviewView explicit = service.preview(CLUSTER, TOPIC, request(1, text("order-7"), text("v"), null));
        ProducePreviewView unkeyed = service.preview(CLUSTER, TOPIC, request(null, none(), text("v"), null));

        assertThat(keyed.partition().rule()).isEqualTo("KEY_HASH");
        assertThat(explicit.partition().rule()).isEqualTo("EXPLICIT");
        assertThat(explicit.partition().partition()).isEqualTo(1);
        assertThat(unkeyed.partition().rule()).isEqualTo("PRODUCER_CHOOSES");
        assertThat(keyed.partitions()).isEqualTo(2);
        assertThat(keyed.key().bytes()).isEqualTo(7);
        assertThat(keyed.headers()).isEqualTo(1);
        verify(messages, never()).produce(any(), any(), any(), any(), any(), any());
    }

    @Test
    void theEtagMovesWithTheSchemaVersionAndNotOtherwise() {
        ProduceRequest registry = request(null, none(), new ProduceSide("REGISTRY", "{\"id\":7}", null, null), null);

        String first = service.preview(CLUSTER, TOPIC, registry).etag();
        String same = service.preview(CLUSTER, TOPIC, registry).etag();
        valueVersion = 5;
        String moved = service.preview(CLUSTER, TOPIC, registry).etag();

        assertThat(same).isEqualTo(first);
        assertThat(moved).isNotEqualTo(first);
    }

    @Test
    void produceNeedsThePreviewsEtag() {
        assertThatThrownBy(() -> service.produce(CLUSTER, TOPIC, request(null, none(), text("v"), null)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(messages, never()).produce(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aStaleEtagIsRefusedAndNothingIsSent() {
        assertThatThrownBy(() -> service.produce(CLUSTER, TOPIC, request(null, none(), text("v"), "stale")))
                .isInstanceOf(StalePreviewException.class);

        verify(messages, never()).produce(any(), any(), any(), any(), any(), any());
        verify(audit).fail(eq(event), anyString());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aPreviewedRecordIsSentAndAuditedWithoutItsContent() {
        ProduceRequest request = request(null, text("order-7"), text(SECRET), null);
        String etag = service.preview(CLUSTER, TOPIC, request).etag();
        when(messages.produce(eq(CLUSTER), eq(TOPIC), any(), any(), any(), any()))
                .thenReturn(new Produced(1, 20L));

        Outcome outcome = service.produce(
                CLUSTER,
                TOPIC,
                new ProduceRequest(request.partition(), request.key(), request.value(), request.headers(), etag));

        assertThat(outcome).isEqualTo(new Outcome.Written(new Produced(1, 20L)));
        ArgumentCaptor<byte[]> key = ArgumentCaptor.forClass(byte[].class);
        ArgumentCaptor<byte[]> value = ArgumentCaptor.forClass(byte[].class);
        verify(messages).produce(eq(CLUSTER), eq(TOPIC), eq(null), key.capture(), value.capture(), any());
        assertThat(key.getValue()).isEqualTo("order-7".getBytes(StandardCharsets.UTF_8));
        assertThat(value.getValue()).isEqualTo(SECRET.getBytes(StandardCharsets.UTF_8));

        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass((Class) Map.class);
        verify(audit)
                .begin(
                        any(),
                        eq("PRODUCE_RECORD"),
                        eq("DESTINATION"),
                        eq("orders"),
                        eq(CLUSTER),
                        any(),
                        params.capture(),
                        eq(false));
        assertThat(params.getValue().toString())
                .doesNotContain(SECRET)
                .doesNotContain("order-7")
                .doesNotContain("sha256")
                .contains("bytes=" + SECRET.length());
        ArgumentCaptor<Object> detail = ArgumentCaptor.forClass(Object.class);
        verify(audit).finish(eq(event), eq(false), eq(1L), eq(null), detail.capture());
        Map<String, Object> recorded = (Map<String, Object>) detail.getValue();
        assertThat(recorded.get("before")).isEqualTo(Map.of(0, 10L, 1, 20L));
        assertThat(recorded.get("after")).isEqualTo(Map.of("partition", 1, "offset", 20L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anExplicitPartitionRecordsOnlyThatPartitionsEndBefore() {
        ProduceRequest request = request(1, none(), text("v"), null);
        String etag = service.preview(CLUSTER, TOPIC, request).etag();
        when(messages.produce(any(), any(), any(), any(), any(), any())).thenReturn(Produced.notReported());

        service.produce(CLUSTER, TOPIC, new ProduceRequest(1, request.key(), request.value(), request.headers(), etag));

        ArgumentCaptor<Object> detail = ArgumentCaptor.forClass(Object.class);
        verify(audit).finish(eq(event), eq(false), eq(1L), eq(null), detail.capture());
        Map<String, Object> recorded = (Map<String, Object>) detail.getValue();
        assertThat(recorded.get("before")).isEqualTo(Map.of(1, 20L));
        assertThat(recorded.get("after")).isEqualTo("not reported");
    }

    @Test
    void anUnconfirmedSendIsInDoubtAndRecordedAsSuch() {
        ProduceRequest request = request(null, none(), text("v"), null);
        String etag = service.preview(CLUSTER, TOPIC, request).etag();
        when(messages.produce(any(), any(), any(), any(), any(), any()))
                .thenThrow(new SendInDoubtException("unconfirmed", new RuntimeException()));

        Outcome outcome = service.produce(
                CLUSTER, TOPIC, new ProduceRequest(null, request.key(), request.value(), request.headers(), etag));

        assertThat(outcome).isEqualTo(new Outcome.InDoubt("unconfirmed"));
        verify(audit).inDoubt(event, "unconfirmed");
    }

    @Test
    void aRecordThatDoesNotFitIsRefusedNamingTheField() {
        assertThatThrownBy(() -> service.preview(CLUSTER, TOPIC, request(7, none(), text("v"), null)))
                .isInstanceOf(InvalidRecordException.class)
                .satisfies(e -> assertThat(((InvalidRecordException) e).field()).isEqualTo("partition"));
        assertThatThrownBy(() -> service.preview(
                        CLUSTER,
                        TOPIC,
                        new ProduceRequest(
                                null,
                                none(),
                                text("v"),
                                List.of(new ProduceHeader("openbroker.id", "x", "TEXT")),
                                null)))
                .isInstanceOf(InvalidRecordException.class)
                .satisfies(e -> assertThat(((InvalidRecordException) e).field()).isEqualTo("headers[0].name"));
        assertThatThrownBy(() -> service.preview(
                        CLUSTER,
                        TOPIC,
                        new ProduceRequest(
                                null, none(), text("v"), List.of(new ProduceHeader("blob", "!!", "BASE64")), null)))
                .isInstanceOf(InvalidRecordException.class)
                .satisfies(e -> assertThat(((InvalidRecordException) e).field()).isEqualTo("headers[0].value"));
    }

    @Test
    void aCallerWithoutThePermissionIsRefusedBeforeAnythingIsEncoded() {
        doThrow(new AccessDeniedException("no")).when(access).requireResource(any(), any(), anyString());

        assertThatThrownBy(() -> service.preview(CLUSTER, TOPIC, request(null, none(), text("v"), null)))
                .isInstanceOf(AccessDeniedException.class);
        verify(encoder, never()).encode(any(), any(), any(), any());
    }

    @Test
    void anApprovedProduceWhoseBindingMovedIsAuditedAndAnswersStale() {
        ProduceRequest request = request(null, none(), new ProduceSide("REGISTRY", "{\"id\":7}", null, null), null);
        String etag = service.preview(CLUSTER, TOPIC, request).etag();
        // The binding is gone by the time the approved request runs: the record can no longer be encoded.
        when(encoder.encode(eq(CLUSTER), eq("orders"), eq(Side.VALUE), any()))
                .thenThrow(new InvalidRecordException("value", "The value of orders has no schema binding."));

        assertThatThrownBy(() -> service.run(new ProduceService.ProduceParams(
                        CLUSTER, TOPIC.format(), null, request.key(), request.value(), request.headers(), etag)))
                .isInstanceOf(StalePreviewException.class)
                .hasMessageContaining("The value no longer fits")
                .hasMessageContaining("Preview again");

        verify(audit)
                .begin(
                        any(),
                        eq("PRODUCE_RECORD"),
                        eq("DESTINATION"),
                        eq("orders"),
                        eq(CLUSTER),
                        any(),
                        any(),
                        eq(false));
        verify(audit).fail(eq(event), anyString());
        verify(messages, never()).produce(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aCallerWithoutThePermissionIsRefusedBeforeTheEtagIsLookedAt() {
        doThrow(new AccessDeniedException("no")).when(access).requireResource(any(), any(), anyString());

        assertThatThrownBy(() -> service.produce(CLUSTER, TOPIC, request(null, none(), text("v"), null)))
                .isInstanceOf(AccessDeniedException.class);
        verify(encoder, never()).encode(any(), any(), any(), any());
    }

    @Test
    void aHeadersEncodingIsPartOfTheEtag() {
        ProduceRequest asText =
                new ProduceRequest(null, none(), text("v"), List.of(new ProduceHeader("h", "QUJD", "TEXT")), null);
        ProduceRequest asBase64 =
                new ProduceRequest(null, none(), text("v"), List.of(new ProduceHeader("h", "QUJD", "BASE64")), null);

        assertThat(service.preview(CLUSTER, TOPIC, asText).etag())
                .isNotEqualTo(service.preview(CLUSTER, TOPIC, asBase64).etag());
    }

    @Test
    void anEstimateOfARecordThatNoLongerEncodesIsAKeyNoPreviewCanEqualAndNeverHoldsContent() {
        ProduceRequest request = request(
                null, none(), new ProduceSide("REGISTRY", "{\"id\":7,\"card\":\"" + SECRET + "\"}", null, null), null);
        String previewed = service.preview(CLUSTER, TOPIC, request).etag();
        var params = new ProduceService.ProduceParams(
                CLUSTER, TOPIC.format(), null, request.key(), request.value(), request.headers(), previewed);
        assertThat(service.etagOf(params)).isEqualTo(previewed);

        when(encoder.encode(eq(CLUSTER), eq("orders"), eq(Side.VALUE), any()))
                .thenThrow(new InvalidRecordException("value", "The value of orders has no schema binding."));

        String now = service.etagOf(params);

        assertThat(now).startsWith("unencodable:").isNotEqualTo(previewed).doesNotContain(SECRET);
        assertThat(service.etagOf(params)).isEqualTo(now);
    }

    @Test
    void aRequestWhoseRecordNoLongerFitsIsRefusedStaleAndAuditedBeforeItIsHeld() {
        ProduceRequest request = request(null, none(), new ProduceSide("REGISTRY", "{\"id\":7}", null, null), null);
        String etag = service.preview(CLUSTER, TOPIC, request).etag();
        when(encoder.encode(eq(CLUSTER), eq("orders"), eq(Side.VALUE), any()))
                .thenThrow(new InvalidRecordException("value", "The value of orders has no schema binding."));

        assertThatThrownBy(() -> service.produce(
                        CLUSTER,
                        TOPIC,
                        new ProduceRequest(null, request.key(), request.value(), request.headers(), etag)))
                .isInstanceOf(StalePreviewException.class)
                .hasMessageContaining("Preview again");

        verify(audit)
                .begin(
                        any(),
                        eq("PRODUCE_RECORD"),
                        eq("DESTINATION"),
                        eq("orders"),
                        eq(CLUSTER),
                        any(),
                        any(),
                        eq(false));
        verify(audit).fail(eq(event), anyString());
        verify(gate, never()).run(any(), any());
    }

    @Test
    void noErrorOrAuditOutcomeOfAProduceCarriesTheRecordsContent() {
        ProduceRequest request =
                request(null, none(), new ProduceSide("REGISTRY", "{\"card\":\"" + SECRET + "\"}", null, null), null);
        String etag = service.preview(CLUSTER, TOPIC, request).etag();
        var params = new ProduceService.ProduceParams(
                CLUSTER, TOPIC.format(), null, request.key(), request.value(), request.headers(), etag);

        // The serde's own words carry the value: neither the refusal nor the audit outcome may repeat them.
        when(encoder.encode(eq(CLUSTER), eq("orders"), eq(Side.VALUE), any()))
                .thenThrow(new InvalidRecordException("value", "Bad field card: " + SECRET));
        assertThatThrownBy(() -> service.run(params))
                .isInstanceOf(StalePreviewException.class)
                .satisfies(
                        e -> assertThat(e.getMessage()).doesNotContain(SECRET).contains("value"));
        ArgumentCaptor<String> failed = ArgumentCaptor.forClass(String.class);
        verify(audit).fail(eq(event), failed.capture());
        assertThat(failed.getValue()).doesNotContain(SECRET);
    }

    @Test
    void aBrokerFailureIsAuditedByItsKindNotItsMessage() {
        ProduceRequest request = request(null, none(), text(SECRET), null);
        String etag = service.preview(CLUSTER, TOPIC, request).etag();
        when(messages.produce(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("rejected value " + SECRET));

        assertThatThrownBy(() -> service.produce(
                        CLUSTER,
                        TOPIC,
                        new ProduceRequest(null, request.key(), request.value(), request.headers(), etag)))
                .isInstanceOf(IllegalStateException.class);

        ArgumentCaptor<String> failed = ArgumentCaptor.forClass(String.class);
        verify(audit).fail(eq(event), failed.capture());
        assertThat(failed.getValue()).doesNotContain(SECRET).contains("IllegalStateException");
    }
}
