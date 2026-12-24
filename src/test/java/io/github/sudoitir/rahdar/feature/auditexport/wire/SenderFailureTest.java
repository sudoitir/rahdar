package io.github.sudoitir.rahdar.feature.auditexport.wire;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.sudoitir.rahdar.feature.auditexport.wire.SendException.Reason;
import io.github.sudoitir.rahdar.feature.auditexport.wire.TlsReceiver.Identity;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What does not count as delivered, and that no failure says a secret, a record or what the receiver answered. */
class SenderFailureTest {

    private static final String SECRET = "the-secret-of-this-destination";
    private static final String CONTENT = "content-of-a-record";
    private static final String ANSWER = "words-of-the-receiver";

    private static final List<WireEvent> BATCH = List.of(new WireEvent(
            5, WireEvent.Kind.EVENT, Instant.EPOCH, "41", "{\"username\":\"" + CONTENT + "\"}", "a", "b"));

    @TempDir
    static Path dir;

    private static Identity identity;

    private final Senders senders = new Senders(WireFormatTest.ANY, Clock.systemUTC());

    @BeforeAll
    static void identity() throws Exception {
        identity = Identity.create(dir, "receiver", "dns:localhost");
    }

    private static SendException failure(Sender sender) {
        return failure(sender, Duration.ofSeconds(20));
    }

    private static SendException failure(Sender sender, Duration limit) {
        SendException e = catchThrowableOfType(SendException.class, () -> Senders.send(sender, BATCH, limit));
        assertThat(e).isNotNull().hasNoCause();
        assertThat(e.getSuppressed()).isEmpty();
        assertThat(e + " " + sender + " " + BATCH).doesNotContain(SECRET, CONTENT, ANSWER);
        return e;
    }

    private SendException webhookAnswered(String status, String body) throws Exception {
        try (TlsReceiver receiver = new TlsReceiver(identity, TlsReceiver.http(status, body))) {
            return failure(senders.webhook(receiver.uri("/"), SECRET, identity.pem()));
        }
    }

    @Test
    void aCertificateThatNobodyVouchesForGetsNothing() throws Exception {
        try (TlsReceiver receiver = new TlsReceiver(identity, TlsReceiver.http("200 OK", ""))) {
            assertThat(failure(senders.webhook(receiver.uri("/"), SECRET, null)).reason())
                    .isEqualTo(Reason.CERTIFICATE);
            assertThat(failure(senders.syslog("localhost", receiver.port(), 13, "audit@32473", null, null))
                            .reason())
                    .isEqualTo(Reason.CERTIFICATE);
            assertThat(receiver.received).isEmpty();
        }
    }

    @Test
    void aTrustedCertificateOfAnotherHostGetsNothing() throws Exception {
        Identity other = Identity.create(dir, "other", "dns:other.example");
        try (TlsReceiver receiver = new TlsReceiver(other, TlsReceiver.http("200 OK", ""))) {
            assertThat(failure(senders.webhook(receiver.uri("/"), SECRET, other.pem()))
                            .reason())
                    .isEqualTo(Reason.CERTIFICATE);
            assertThat(failure(senders.syslog("localhost", receiver.port(), 13, "audit@32473", null, other.pem()))
                            .reason())
                    .isEqualTo(Reason.CERTIFICATE);
            assertThat(receiver.received).isEmpty();
        }
    }

    @Test
    void aRedirectIsRefusedAndNotFollowed() throws Exception {
        try (TlsReceiver target = new TlsReceiver(identity, TlsReceiver.http("200 OK", ""));
                TlsReceiver receiver = new TlsReceiver(
                        identity,
                        "HTTP/1.1 307 Temporary Redirect\r\nLocation: " + target.uri("/")
                                + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")) {
            SendException e = failure(senders.splunk(receiver.uri("/"), SECRET, "rahdar:audit", identity.pem()));

            assertThat(e.reason()).isEqualTo(Reason.REFUSED);
            assertThat(e).hasMessageContaining("307");
            assertThat(target.connections).hasValue(0);
        }
    }

    @Test
    void anAnswerThatIsNoSuccessIsRefusedByItsStatusAlone() throws Exception {
        for (String status : List.of("400 Bad Request", "401 Unauthorized", "413 Too Large", "503 Unavailable")) {
            SendException e = webhookAnswered(status, ANSWER);

            assertThat(e.reason()).isEqualTo(Reason.REFUSED);
            assertThat(e).hasMessageContaining(status.substring(0, 3));
        }
    }

    @Test
    void anAnswerIsReadUpToALimit() throws Exception {
        SendException e = webhookAnswered("200 OK", "x".repeat(HttpPost.MAX_ANSWER + 1));

        assertThat(e.reason()).isEqualTo(Reason.REFUSED);
    }

    @Test
    void splunkHasToSayThatItTookTheEvents() throws Exception {
        for (String answer : List.of("{\"text\":\"" + ANSWER + "\",\"code\":6}", "{}", ANSWER)) {
            try (TlsReceiver receiver = new TlsReceiver(identity, TlsReceiver.http("200 OK", answer))) {
                assertThat(failure(senders.splunk(receiver.uri("/"), SECRET, "rahdar:audit", identity.pem()))
                                .reason())
                        .isEqualTo(Reason.REFUSED);
            }
        }
    }

    /** Splunk warns in the code of a success when its queue is nearly full. Sent again, the events would be there twice. */
    @Test
    void splunkMayWarnAndHaveTakenTheEvents() throws Exception {
        for (int code : new int[] {24, 25}) {
            String answer = TlsReceiver.http("200 OK", "{\"text\":\"" + ANSWER + "\",\"code\":" + code + "}");
            try (TlsReceiver receiver = new TlsReceiver(identity, answer);
                    Sender sender = senders.splunk(receiver.uri("/"), SECRET, "rahdar:audit", identity.pem())) {
                assertThatCode(() -> Senders.send(sender, BATCH)).doesNotThrowAnyException();
            }
        }
    }

    private static String bulk(int status) {
        return TlsReceiver.http(
                "200 OK",
                "{\"errors\":true,\"items\":[{\"create\":{\"status\":" + status + ",\"error\":\"" + ANSWER + "\"}}]}");
    }

    @Test
    void elasticsearchRefusesByEntryAndOneThatIsThereAlreadyIsDelivered() throws Exception {
        try (TlsReceiver receiver = new TlsReceiver(identity, bulk(400))) {
            SendException e = failure(senders.elasticWithApiKey(receiver.uri("/"), "audit", SECRET, identity.pem()));
            assertThat(e.reason()).isEqualTo(Reason.REFUSED);
            assertThat(e).hasMessageContaining("400");
        }
        try (TlsReceiver receiver = new TlsReceiver(identity, TlsReceiver.http("200 OK", ANSWER))) {
            assertThat(failure(senders.elasticWithPassword(
                                    receiver.uri("/"), "audit", "writer", SECRET, identity.pem()))
                            .reason())
                    .isEqualTo(Reason.REFUSED);
        }
        try (TlsReceiver receiver = new TlsReceiver(identity, bulk(409))) {
            Sender sender = senders.elasticWithApiKey(receiver.uri("/"), "audit", SECRET, identity.pem());
            assertThatCode(() -> Senders.send(sender, BATCH)).doesNotThrowAnyException();
        }
    }

    @Test
    void aBatchIsGivenUpInTimeWhateverTheReceiverDoes() throws Exception {
        try (TlsReceiver receiver = new TlsReceiver(identity, TlsReceiver.SILENT)) {
            SendException e =
                    failure(senders.webhook(receiver.uri("/"), SECRET, identity.pem()), Duration.ofSeconds(2));

            assertThat(e.reason()).isEqualTo(Reason.TIMEOUT);
        }
    }

    @Test
    void nobodyThereIsAFailureOfTheConnection() throws Exception {
        URI gone;
        try (TlsReceiver receiver = new TlsReceiver(identity, null)) {
            gone = receiver.uri("/");
        }

        assertThat(failure(senders.webhook(gone, SECRET, identity.pem())).reason())
                .isEqualTo(Reason.CONNECTION);
    }

    /** The name is fine and what it stands for is not, which is only seen when it is connected to. */
    @Test
    void anAddressThatIsNotAllowedIsNeverConnectedTo() throws Exception {
        Senders real = new Senders(new DestinationAddresses(), Clock.systemUTC());
        try (TlsReceiver receiver = new TlsReceiver(identity, TlsReceiver.http("200 OK", ""))) {
            for (Sender sender : List.of(
                    real.webhook(receiver.uri("/"), SECRET, identity.pem()),
                    real.splunk(receiver.uri("/"), SECRET, "rahdar:audit", identity.pem()),
                    real.elasticWithApiKey(receiver.uri("/"), "audit", SECRET, identity.pem()),
                    real.syslog("localhost", receiver.port(), 13, "audit@32473", null, identity.pem()),
                    real.syslog("::ffff:127.0.0.1", receiver.port(), 13, "audit@32473", null, identity.pem()))) {
                assertThat(failure(sender).reason()).isEqualTo(Reason.ADDRESS);
                assertThat(failure(sender).reason()).as("tried again").isEqualTo(Reason.ADDRESS);
            }
            assertThat(receiver.connections).hasValue(0);
        }
    }
}
