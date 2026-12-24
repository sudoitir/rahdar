package io.github.sudoitir.rahdar.feature.auditexport.wire;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.sudoitir.rahdar.feature.auditexport.wire.TlsReceiver.Identity;
import io.github.sudoitir.rahdar.feature.auditexport.wire.TlsReceiver.Received;
import io.github.sudoitir.rahdar.feature.auditexport.wire.WireEvent.Kind;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;

/**
 * What arrives at a receiver, byte for byte, against files that were written from the description of each format and not by
 * this code. Receivers parse these messages, so the files are never made again from what is sent.
 */
class WireFormatTest {

    private static final String KEY = "k\u00e9y";

    private static final List<WireEvent> EVENTS = List.of(
            new WireEvent(
                    1,
                    Kind.GAP,
                    Instant.parse("2026-01-03T00:00:00Z"),
                    null,
                    "{\"count\":3,\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-02T00:00:00Z\"}",
                    "2056ed40316b1283dfd193eb6479cd5a8a52f4e6a0b6c7ca2d93fbc395f977f6",
                    "0".repeat(64)),
            new WireEvent(
                    2,
                    Kind.EVENT,
                    Instant.parse("2026-03-04T05:06:07.123456Z"),
                    "41",
                    "{\"action\":\"DELETE_QUEUE\",\"clusterName\":\"Z\u00fcrich \u20ac\",\"error\":\"Node \\\"b\\\" said no\",\"id\":41,\"username\":\"alice\"}",
                    "e4cab348cecf8b0b1288d6ba346eb8a6837c75c77c8a343ced8b69e62d2f74a4",
                    "2056ed40316b1283dfd193eb6479cd5a8a52f4e6a0b6c7ca2d93fbc395f977f6"),
            new WireEvent(
                    0,
                    Kind.GAP,
                    Instant.parse("2026-03-04T05:06:08Z"),
                    null,
                    "{\"from\":\"2026-03-04T05:06:07.120Z\",\"reason\":\"why\",\"replayed\":true,\"to\":\"2026-03-04T05:06:08Z\"}",
                    "a5f36c60dc4d17ca02b7e914df092343e0e42c8c941a0ce216d67c7edf6ab548",
                    ""));

    /** Lets the receivers of this test through, which are on this machine. */
    static final DestinationAddresses ANY = new DestinationAddresses() {
        @Override
        protected boolean refuses(InetAddress address) {
            return false;
        }
    };

    @TempDir
    static Path dir;

    private static Identity identity;

    private final Senders senders = new Senders(ANY, Clock.fixed(Instant.ofEpochSecond(1_791_886_530), ZoneOffset.UTC));

    @BeforeAll
    static void identity() throws Exception {
        identity = Identity.create(dir, "receiver", "dns:localhost");
    }

    private static byte[] golden(String file) throws IOException {
        return new ClassPathResource("auditexport/wire/" + file).getContentAsByteArray();
    }

    private static Received only(TlsReceiver receiver) {
        await().atMost(Duration.ofSeconds(10)).until(() -> receiver.received.size() == 1);
        return receiver.received.getFirst();
    }

    @Test
    void aWebhookGetsAJsonArrayThatIsSigned() throws Exception {
        try (TlsReceiver receiver = new TlsReceiver(identity, TlsReceiver.http("204 No Content", ""));
                Sender sender = senders.webhook(receiver.uri("/hooks/audit?team=a"), KEY, identity.pem())) {
            Senders.send(sender, EVENTS);

            Received request = only(receiver);
            assertThat(request.head()).startsWith("POST /hooks/audit?team=a HTTP/1.1\r\n");
            assertThat(request.body()).isEqualTo(golden("webhook.json"));
            assertThat(request.header("Content-Type")).isEqualTo("application/json");
            assertThat(request.header("X-Audit-Signature"))
                    .isEqualTo(new String(golden("webhook-signature.txt"), StandardCharsets.UTF_8));
            assertThat(request.header("X-Audit-Delivery")).isEqualTo("1-0");
        }
    }

    /** The source type is a setting, because searches there name it. */
    @ParameterizedTest
    @CsvSource({"rahdar:audit, splunk.txt", "custom:audit, splunk-custom.txt"})
    void splunkGetsOneEventForEachEntry(String sourceType, String file) throws Exception {
        try (TlsReceiver receiver =
                        new TlsReceiver(identity, TlsReceiver.http("200 OK", "{\"text\":\"Success\",\"code\":0}"));
                Sender sender = senders.splunk(receiver.uri("/"), "hec-token", sourceType, identity.pem())) {
            Senders.send(sender, EVENTS);

            Received request = only(receiver);
            assertThat(request.head()).startsWith("POST /services/collector/event HTTP/1.1\r\n");
            assertThat(request.body()).isEqualTo(golden(file));
            assertThat(request.header("Content-Type")).isEqualTo("application/json");
            assertThat(request.header("Authorization")).isEqualTo("Splunk hec-token");
        }
    }

    @Test
    void elasticsearchGetsABulkRequest() throws Exception {
        String accepted = TlsReceiver.http("200 OK", "{\"errors\":false,\"items\":[]}");
        try (TlsReceiver receiver = new TlsReceiver(identity, accepted);
                Sender sender =
                        senders.elasticWithApiKey(receiver.uri("/search"), "audit-logs", "api-key", identity.pem())) {
            Senders.send(sender, EVENTS);

            Received request = only(receiver);
            assertThat(request.head()).startsWith("POST /search/_bulk HTTP/1.1\r\n");
            assertThat(request.body()).isEqualTo(golden("elastic.ndjson"));
            assertThat(request.header("Content-Type")).isEqualTo("application/x-ndjson");
            assertThat(request.header("Authorization")).isEqualTo("ApiKey api-key");
        }
    }

    /** An answer that something with this id is there already counts as delivered. */
    @Test
    void twoChainsNeverUseOneIdForDifferentEntries() {
        WireEvent mine = EVENTS.get(1);
        WireEvent theirs = new WireEvent(2, mine.kind(), mine.ts(), "41", "{}", "another-hash", "");

        assertThat(theirs.id()).isNotEqualTo(mine.id());
    }

    @Test
    void elasticsearchAlsoTakesAUserAndAPassword() throws Exception {
        String accepted = TlsReceiver.http("200 OK", "{\"errors\":false,\"items\":[]}");
        try (TlsReceiver receiver = new TlsReceiver(identity, accepted);
                Sender sender = senders.elasticWithPassword(
                        receiver.uri(""), "audit-logs", "writer", "p\u00e4ss:word", identity.pem())) {
            Senders.send(sender, EVENTS);

            assertThat(only(receiver).header("Authorization"))
                    .isEqualTo("Basic "
                            + Base64.getEncoder()
                                    .encodeToString("writer:p\u00e4ss:word".getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void syslogGetsEachEntryFramedByItsLengthOverOneConnection() throws Exception {
        try (TlsReceiver receiver = new TlsReceiver(identity, null)) {
            try (Sender sender =
                    senders.syslog("localhost", receiver.port(), 13, "audit@32473", "host\u00a01", identity.pem())) {
                Senders.send(sender, EVENTS.subList(0, 2));
                Senders.send(sender, EVENTS.subList(2, 3));
            }

            assertThat(only(receiver).body()).isEqualTo(golden("syslog.bin"));
            assertThat(receiver.connections).hasValue(1);
        }
    }

    /** RFC 5424 has six decimals at most, and the clock of a machine can have nine. */
    @Test
    void syslogGetsATimeThatIsNotTooPrecise() throws Exception {
        WireEvent precise =
                new WireEvent(0, Kind.EVENT, Instant.parse("2026-03-04T05:06:07.123456789Z"), "test", "{}", "hash", "");
        try (TlsReceiver receiver = new TlsReceiver(identity, null)) {
            try (Sender sender =
                    senders.syslog("localhost", receiver.port(), 13, "audit@32473", null, identity.pem())) {
                Senders.send(sender, List.of(precise));
            }

            assertThat(new String(only(receiver).body(), StandardCharsets.UTF_8))
                    .contains(" <109>1 2026-03-04T05:06:07.123456Z - rahdar ");
        }
    }
}
