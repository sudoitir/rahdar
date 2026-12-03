package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.kafka.schema.EncodeOptions;
import io.github.sudoitir.openbroker.kafka.schema.Encoded;
import io.github.sudoitir.openbroker.kafka.schema.SchemaCatalog;
import io.github.sudoitir.openbroker.kafka.schema.SchemaType;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.InvalidRecordException;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Encoding;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Input;
import io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Side;
import io.github.sudoitir.rahdar.platform.broker.SchemaBindingLookup;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Each side of a record in each encoding, and the registry one that writes against a schema and never registers. */
class KafkaRecordEncoderTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final SchemaCatalog catalog = mock(SchemaCatalog.class);
    private final SchemaBindingLookup bindings = mock(SchemaBindingLookup.class);
    private KafkaRecordEncoder encoder;

    @BeforeEach
    void setUp() {
        ClusterConnection connection = mock(ClusterConnection.class);
        when(connection.unwrap(SchemaCatalog.class)).thenReturn(Optional.of(catalog));
        BrokerGateway gateway = mock(BrokerGateway.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(bindings.serde(CLUSTER, "orders", "value")).thenReturn("avro");
        encoder = new KafkaRecordEncoder(gateway, bindings);
    }

    private io.github.sudoitir.rahdar.platform.broker.RecordEncoder.Encoded run(
            Side side, Encoding encoding, String content) {
        return encoder.encode(CLUSTER, "orders", side, new Input(encoding, content, null, null));
    }

    @Test
    void noneIsNoBytesAtAll() {
        var none = run(Side.KEY, Encoding.NONE, null);

        assertThat(none.bytes()).isNull();
        assertThat(none.size()).isZero();
    }

    @Test
    void textIsItsUtf8Bytes() {
        assertThat(run(Side.KEY, Encoding.TEXT, "héllo").bytes()).isEqualTo("héllo".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void jsonMustParseAndIsWrittenAsTyped() {
        assertThat(run(Side.VALUE, Encoding.JSON, "{\"a\":1}").bytes())
                .isEqualTo("{\"a\":1}".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> run(Side.VALUE, Encoding.JSON, "{\"a\":"))
                .isInstanceOf(InvalidRecordException.class)
                .satisfies(e -> assertThat(((InvalidRecordException) e).field()).isEqualTo("value"));
    }

    @Test
    void base64IsDecodedOrRefusedNamingTheSide() {
        assertThat(run(Side.KEY, Encoding.BASE64, "//4B").bytes()).containsExactly(0xff, 0xfe, 0x01);
        assertThatThrownBy(() -> run(Side.KEY, Encoding.BASE64, "not base64!"))
                .isInstanceOf(InvalidRecordException.class)
                .hasMessageNotContaining("not base64!");
    }

    @Test
    void theRegistryEncodesAgainstTheBoundSerdeAndSubject() {
        when(catalog.encode(eq("avro"), eq("orders-value"), any(), any()))
                .thenReturn(new Encoded(
                        new byte[] {0, 0, 0, 0, 17, 1},
                        17,
                        "orders-value",
                        4,
                        SchemaType.AVRO,
                        Optional.empty(),
                        true));

        var encoded =
                encoder.encode(CLUSTER, "orders", Side.VALUE, new Input(Encoding.REGISTRY, "{\"id\":7}", 4, null));

        assertThat(encoded.schemaId()).isEqualTo(17);
        assertThat(encoded.subject()).isEqualTo("orders-value");
        assertThat(encoded.version()).isEqualTo(4);
        assertThat(encoded.type()).isEqualTo("AVRO");
        assertThat(encoded.validated()).isTrue();
        verify(catalog)
                .encode(
                        eq("avro"),
                        eq("orders-value"),
                        eq(new EncodeOptions(OptionalInt.of(4), Optional.empty())),
                        eq(Map.of("id", 7)));
    }

    @Test
    void aSideWithNoBindingCannotUseTheRegistry() {
        assertThatThrownBy(() -> run(Side.KEY, Encoding.REGISTRY, "{}"))
                .isInstanceOf(InvalidRecordException.class)
                .satisfies(e -> assertThat(((InvalidRecordException) e).field()).isEqualTo("key"));
        verify(catalog, never()).encode(any(), any(), any(), any());
    }

    @Test
    void aRecordThatDoesNotFitIsRefusedWithTheDriversFieldPath() {
        BrokerException misfit = mock(BrokerException.class);
        when(misfit.status()).thenReturn(Status.INVALID_ARGUMENT);
        when(misfit.getMessage()).thenReturn("The record does not fit the schema at customer.email.");
        when(catalog.encode(any(), any(), any(), any())).thenThrow(misfit);

        assertThatThrownBy(() -> run(Side.VALUE, Encoding.REGISTRY, "{\"customer\":{\"email\":\"s3cret\"}}"))
                .isInstanceOf(InvalidRecordException.class)
                .hasMessageContaining("value")
                .hasMessageNotContaining("customer.email")
                .hasMessageNotContaining("s3cret");
    }

    @Test
    void aSubjectOrVersionTheRegistryDoesNotHaveIsNotFound() {
        BrokerException gone = mock(BrokerException.class);
        when(gone.status()).thenReturn(Status.NOT_FOUND);
        when(catalog.encode(any(), any(), any(), any())).thenThrow(gone);

        assertThatThrownBy(() ->
                        encoder.encode(CLUSTER, "orders", Side.VALUE, new Input(Encoding.REGISTRY, "{}", 9, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("orders-value version 9");
    }
}
