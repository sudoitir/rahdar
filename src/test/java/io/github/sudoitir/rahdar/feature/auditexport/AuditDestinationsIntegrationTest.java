package io.github.sudoitir.rahdar.feature.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.Request;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.Status;
import io.github.sudoitir.rahdar.feature.auditexport.wire.DestinationAddresses;
import io.github.sudoitir.rahdar.feature.auditexport.wire.SendException;
import io.github.sudoitir.rahdar.feature.auditexport.wire.Sender;
import io.github.sudoitir.rahdar.feature.auditexport.wire.Senders;
import io.github.sudoitir.rahdar.feature.auditexport.wire.WireEvent;
import io.github.sudoitir.rahdar.feature.auditexport.wire.WireEvent.Kind;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditDeliveryHealth;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.support.AuditChainFixture;
import io.github.sudoitir.rahdar.support.GateProbe;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.javacrumbs.shedlock.core.LockProvider;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Destinations over the real chain: what they get, in which order, and what happens to what they do not take. This context
 * and every other one that is cached run the real job, so the test holds the lease of each destination that is on.
 */
@ExtendWith(OutputCaptureExtension.class)
class AuditDestinationsIntegrationTest extends PostgresIntegrationTest {

    private static final String ACTION = "AUDIT_DESTINATION_TEST";
    private static final String OWNER = "this-test";
    private static final String TOKEN = "hec-token-that-nobody-sees";
    private static final String PATH = "path-token-that-nobody-sees";
    private static final String CONTENT = "name-that-is-in-a-record";

    private static final String KEY =
            "-----BEGIN PRIVATE" + " KEY-----\nc2VjcmV0\n-----END PRIVATE" + " KEY-----\n"; // the word secret

    private static final String CA = """
            -----BEGIN CERTIFICATE-----
            MIIBejCCASGgAwIBAgIUA30BWA6g+iavszT8XLr8GE7jpW4wCgYIKoZIzj0EAwIw
            EjEQMA4GA1UEAwwHdGVzdC1jYTAgFw0yNjEyMjQwNTI3MzNaGA8yMTI2MTEzMDA1
            MjczM1owEjEQMA4GA1UEAwwHdGVzdC1jYTBZMBMGByqGSM49AgEGCCqGSM49AwEH
            A0IABL9jKjKcu+yoOvXL9NmUaCHqBTlZF9w4srYvIoXeQiD8xcoSTGAIEsubdABX
            ArECwrJEDn3vmmavCjZxQDxYdlWjUzBRMB0GA1UdDgQWBBQiwLliFc2Q7uPB/jRJ
            5r1AP2aZBTAfBgNVHSMEGDAWgBQiwLliFc2Q7uPB/jRJ5r1AP2aZBTAPBgNVHRMB
            Af8EBTADAQH/MAoGCCqGSM49BAMCA0cAMEQCIQD6fQFkEl0GHwK7PDR4pdps6c3p
            tpKtugEqFiOHTr4sKAIfBv2cS3kDhs6CbM9wPm5nySW6brPYyNWxHKMc/6XQLg==
            -----END CERTIFICATE-----
            """;

    @Autowired
    AuditDestinations destinations;

    @Autowired
    DestinationStore store;

    @Autowired
    AuditDestinationSealedStore sealed;

    @Autowired
    AuditChain chain;

    @Autowired
    ChainStore chainStore;

    @Autowired
    ChainWriter writer;

    @Autowired
    ChainRetention retention;

    @Autowired
    AuditFollowers followers;

    @Autowired
    AuditDeliveryHealth health;

    @Autowired
    AuditService audit;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    LockProvider locks;

    @Autowired
    Clock clock;

    /** Takes everything except what {@link #refuses} is true for, and then nothing of the batch. */
    private final class Receiver implements Sender {

        final List<WireEvent> got = new ArrayList<>();
        final List<Integer> sizes = new ArrayList<>();
        Predicate<WireEvent> refuses = _ -> false;
        boolean blames = true;
        boolean gone;

        @Override
        public void send(List<WireEvent> batch) throws SendException {
            sizes.add(batch.size());
            if (gone) {
                throw SendException.timeout();
            }
            if (batch.stream().anyMatch(refuses)) {
                throw blames
                        ? SendException.contentRefused("The receiver answered 400.")
                        : SendException.refused("The receiver answered 503.");
            }
            got.addAll(batch);
        }

        @Override
        public void abort() {
            // Nothing is open.
        }

        @Override
        public void close() {
            // Nothing is open.
        }

        List<Long> numbers() {
            return got.stream().map(WireEvent::seq).toList();
        }
    }

    private final Receiver receiver = new Receiver();
    private AuditChainFixture fixture;
    private GateProbe user;
    private DestinationDelivery delivery;

    @BeforeEach
    void start() {
        fixture = new AuditChainFixture(jdbc, locks);
        user = new GateProbe(jdbc);
        user.signIn(AuditExportPermissions.FORWARD);
        DestinationSenders senders = mock(DestinationSenders.class);
        when(senders.open(any())).thenReturn(receiver);
        delivery = new DestinationDelivery(store, chainStore, followers, senders, transactionManager, clock);
    }

    @AfterEach
    void clear() {
        fixture.close();
        jdbc.update("DELETE FROM audit_event WHERE action = ? OR target_type = 'AUDIT_DESTINATION'", ACTION);
        SecurityContextHolder.clearContext();
    }

    private static Request splunk(String name, String url, String token) {
        return new Request(
                name,
                AuditDestinationKind.SPLUNK_HEC,
                false,
                AuditDestinationSettingsTest.at(url),
                token == null ? null : Map.of("token", token));
    }

    /** Off, because on it would be sent to by the job. */
    private UUID created() {
        UUID id = destinations
                .create(splunk("splunk", "https://10.1.2.3:8088", TOKEN))
                .destination()
                .id();
        // What it was added after is not for it, and is of no interest here.
        fixture.skipTheTrail();
        chainAll();
        long head = chainStore.state().headSeq();
        jdbc.update("UPDATE audit_destination SET cursor_seq = ? WHERE id = ?", head, id);
        return id;
    }

    private AuditEvent record() {
        return audit.begin(Actor.ofSystem(), ACTION, "TEST", CONTENT, null, null, Map.of("n", 1), false);
    }

    private void chainAll() {
        while (writer.appendBatch()) {
            // until all of it is chained
        }
    }

    /** Adds records and returns the numbers of all entries that wait for the destination. */
    private List<Long> waiting(UUID id, int records) {
        for (int i = 0; i < records; i++) {
            record();
        }
        chainAll();
        return chainStore.after(destination(id).cursor(), Long.MAX_VALUE, 10_000).stream()
                .map(ChainEntry::seq)
                .toList();
    }

    private AuditDestination destination(UUID id) {
        return store.find(id).orElseThrow();
    }

    private Status status(UUID id) {
        return destinations.get(id);
    }

    /** One run of this test's own sender. */
    private void run(UUID id) throws InterruptedException {
        jdbc.update(
                "UPDATE audit_destination SET lease_owner = ?, lease_until = now() + interval '1 hour', enabled = true"
                        + " WHERE id = ?",
                OWNER,
                id);
        try {
            delivery.send(id, OWNER);
        } finally {
            jdbc.update("UPDATE audit_destination SET enabled = false WHERE id = ?", id);
        }
    }

    private static void assertProblem(ThrowingCallable call, ProblemType type) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ConflictException.class, e -> assertThat(e.type()).isEqualTo(type));
    }

    // ---- changes -------------------------------------------------------------------------------------

    @Test
    void addingOneTurnsTheChainOnWhichThenStaysOn() {
        UUID id = destinations
                .create(splunk("splunk", "https://10.1.2.3:8088", TOKEN))
                .destination()
                .id();

        assertThat(chainStore.state().running()).isTrue();
        assertThat(user.recorded()).containsExactly("audit-destination.create SUCCEEDED");
        user.signIn(AuditExportPermissions.CHAIN, AuditExportPermissions.FORWARD);
        assertProblem(() -> chain.stop(), AuditExportProblems.AUDIT_CHAIN_NEEDED);
        assertProblem(() -> chain.stateNow(), AuditExportProblems.AUDIT_CHAIN_NEEDED);

        destinations.delete(id);

        assertThat(followers.position(AuditDestinations.follower(id))).isEmpty();
        chain.stop();
        assertThat(chainStore.state().running()).isFalse();
    }

    @Test
    void nobodyDoesAnythingWithoutThePermission() {
        UUID id = created();
        user.signIn(AuditExportPermissions.CHAIN);

        for (ThrowingCallable call : List.<ThrowingCallable>of(
                () -> destinations.list(),
                () -> destinations.get(id),
                () -> destinations.create(splunk("other", "https://10.1.2.3", TOKEN)),
                () -> destinations.update(id, splunk("other", "https://10.1.2.3", TOKEN)),
                () -> destinations.delete(id),
                () -> destinations.skip(id, 1),
                () -> destinations.previewResend(id, Instant.EPOCH),
                () -> destinations.resend(id, Instant.EPOCH),
                () -> destinations.test(id))) {
            assertThatThrownBy(call).isInstanceOf(AccessDeniedException.class);
        }
    }

    @Test
    void secretsAreSealedAndNeitherThemNorThePathIsRecordedOrPrinted(CapturedOutput output) {
        Request request = new Request(
                "hook",
                AuditDestinationKind.WEBHOOK,
                false,
                AuditDestinationSettingsTest.at("https://10.1.2.3/" + PATH),
                Map.of("signingKey", TOKEN));

        AuditDestination created = destinations.create(request).destination();

        assertThat(created.credentialNames()).containsExactly("signingKey");
        assertThat(created.hasPath()).isTrue();
        assertThat(created.settings().url()).isEqualTo("https://10.1.2.3");
        assertThat(store.secrets(created.id())).isEqualTo(Map.of("signingKey", TOKEN, "urlPath", "/" + PATH));
        assertThat(jdbc.queryForObject(
                        "SELECT row_to_json(d)::text FROM audit_destination d WHERE id = ?",
                        String.class,
                        created.id()))
                .doesNotContain(TOKEN, PATH);
        assertThat(created + " " + request).doesNotContain(TOKEN, PATH);
        assertThat(jdbc.queryForList(
                        "SELECT row_to_json(e)::text FROM audit_event e WHERE target_type = 'AUDIT_DESTINATION'",
                        String.class))
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row).contains("10.1.2.3:443").doesNotContain(TOKEN, PATH));
        assertThat(jdbc.queryForList("SELECT row_to_json(o)::text FROM operation_run o", String.class))
                .allSatisfy(row -> assertThat(row).doesNotContain(TOKEN, PATH));
        assertThat(output.getAll()).doesNotContain(TOKEN, PATH);
        assertThat(sealed.countBelow(Integer.MAX_VALUE)).isPositive();
    }

    @Test
    void aStoredSecretDoesNotGoAlongToAnotherHostOrPort() {
        UUID id = created();

        for (String elsewhere : List.of("https://10.1.2.4:8088", "https://10.1.2.3:8089")) {
            assertThatThrownBy(() -> destinations.update(id, splunk("splunk", elsewhere, null)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("secrets: ");
        }
        destinations.update(id, splunk("renamed", "https://10.1.2.3:8088/", null));
        assertThat(store.secrets(id)).as("there was no path").isEqualTo(Map.of("token", TOKEN));

        destinations.update(id, splunk("renamed", "https://10.1.2.4:8088/", "another-token"));
        assertThat(store.secrets(id)).isEqualTo(Map.of("token", "another-token"));
        assertThat(destination(id).name()).isEqualTo("renamed");
    }

    /** Whoever sends read the destination a moment ago, and it was moved since. */
    @Test
    void aNewSecretIsNeverSentToTheAddressBefore() throws Exception {
        UUID id = created();
        AuditDestination before = destination(id);
        destinations.update(id, splunk("splunk", "https://10.1.2.4:8088", "another-token"));

        Senders wire = new Senders(new DestinationAddresses(), clock);
        DestinationSenders senders = new DestinationSenders(store, wire);
        assertThatThrownBy(() -> senders.open(before)).isInstanceOf(StalePreviewException.class);
        try (Sender sender = senders.open(destination(id))) {
            assertThat(sender).hasToString("SplunkHecSender[10.1.2.4]");
        }

        waiting(id, 1);
        DestinationSenders late = mock(DestinationSenders.class);
        when(late.open(any())).thenThrow(new StalePreviewException("changed"));
        delivery = new DestinationDelivery(store, chainStore, followers, late, transactionManager, clock);
        run(id);
        assertThat(status(id).delivery())
                .hasValueSatisfying(d -> assertThat(d.failures())
                        .as("it is no failure of the receiver")
                        .isZero());
    }

    @Test
    void thePathOfAnAddressIsKeptReplacedRemovedAndGivenAgainLikeASecret() {
        UUID id = created();
        String at = "https://10.1.2.3:8088";
        assertThatThrownBy(() -> destinations.update(id, splunk("splunk", at + "/" + PATH, null)))
                .as("another application can stand behind another path")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("secrets: ")
                .hasMessageNotContaining(PATH);
        destinations.update(id, splunk("splunk", at + "/" + PATH, TOKEN));
        assertThat(store.secrets(id)).containsEntry("urlPath", "/" + PATH);
        assertThatThrownBy(() -> destinations.update(id, splunk("splunk", at + "/" + PATH, null)))
                .as("nobody learns that it is the stored one")
                .hasMessageStartingWith("secrets: ");

        destinations.update(id, splunk("renamed", at, null));
        assertThat(store.secrets(id))
                .as("nothing was said about it")
                .containsEntry("urlPath", "/" + PATH)
                .containsEntry("token", TOKEN);

        assertThatThrownBy(() -> destinations.update(id, splunk("renamed", "https://10.1.2.4:8088", "another-token")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("settings.url: ")
                .hasMessageNotContaining(PATH);
        assertThatThrownBy(() -> destinations.update(id, splunk("renamed", "https://10.1.2.4:8088/other", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("secrets: ");

        assertThatThrownBy(() -> destinations.update(id, splunk("renamed", at + "/", null)))
                .hasMessageStartingWith("secrets: ");
        destinations.update(id, splunk("renamed", at + "/", TOKEN));
        assertThat(destination(id).hasPath()).isFalse();
        assertThat(store.secrets(id)).isEqualTo(Map.of("token", TOKEN));
    }

    @Test
    void noneIsAddedWhileAnOlderReleaseStillRuns() {
        UUID older = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, capabilities, id)"
                        + " VALUES (now(), now(), 'old-host', '2026.12.24', 'draining', '{legal-holds}', ?)",
                older);
        try {
            assertProblem(() -> created(), AuditExportProblems.AUDIT_DESTINATION_RELEASES_DIFFER);
            assertThat(chainStore.state().running()).isFalse();
        } finally {
            jdbc.update("DELETE FROM rahdar_replica WHERE id = ?", older);
        }
        created();
    }

    @Test
    void aSourceTypeThatIsLeftOutStaysAsItIs() {
        UUID id = created();
        assertThat(destination(id).settings().sourceType()).isEqualTo("rahdar:audit");
        jdbc.update(
                "UPDATE audit_destination SET settings = settings || '{\"sourceType\": \"custom:audit\"}' WHERE id = ?",
                id);

        destinations.update(id, splunk("renamed", "https://10.1.2.3:8088", null));

        assertThat(destination(id).name()).isEqualTo("renamed");
        assertThat(destination(id).settings().sourceType()).isEqualTo("custom:audit");
    }

    @Test
    void ofTwoWaysToSignInTheNewOneCounts() {
        AuditDestinationSettings withKey = new AuditDestinationSettings(
                null, null, null, null, null, "https://10.1.2.3:9200", "audit", null, null, null);
        AuditDestinationSettings withUser = new AuditDestinationSettings(
                null, null, null, null, null, "https://10.1.2.3:9200", "audit", "writer", null, null);
        UUID id = destinations
                .create(new Request("elastic", AuditDestinationKind.ELASTIC, false, withKey, Map.of("apiKey", TOKEN)))
                .destination()
                .id();

        assertThatThrownBy(() -> destinations.update(
                        id,
                        new Request(
                                "elastic",
                                AuditDestinationKind.ELASTIC,
                                false,
                                withUser,
                                Map.of("apiKey", TOKEN, "password", "pass"))))
                .isInstanceOf(IllegalArgumentException.class);
        destinations.update(
                id, new Request("elastic", AuditDestinationKind.ELASTIC, false, withUser, Map.of("password", "pass")));

        assertThat(store.secrets(id)).isEqualTo(Map.of("password", "pass"));
    }

    /** Another index is another place, although the address stays. */
    @Test
    void theRecordOfAChangeSaysAllThatChanged() {
        UUID id = destinations
                .create(new Request(
                        "elastic", AuditDestinationKind.ELASTIC, false, index("audit"), Map.of("apiKey", TOKEN)))
                .destination()
                .id();
        destinations.update(id, new Request("renamed", AuditDestinationKind.ELASTIC, false, index("elsewhere"), null));

        assertThat(jdbc.queryForMap("SELECT params ->> 'name' AS name, params ->> 'index' AS index,"
                        + " params -> 'before' ->> 'name' AS name_before, params -> 'before' ->> 'index' AS index_before,"
                        + " params ->> 'newSecrets' AS secrets"
                        + " FROM audit_event WHERE action = 'UPDATE_AUDIT_DESTINATION'"))
                .containsEntry("name", "renamed")
                .containsEntry("index", "elsewhere")
                .containsEntry("name_before", "elastic")
                .containsEntry("index_before", "audit")
                .containsEntry("secrets", null);
    }

    private static AuditDestinationSettings index(String index) {
        return new AuditDestinationSettings(
                null, null, null, null, null, "https://10.1.2.3:9200", index, null, null, null);
    }

    @Test
    void aPrivateKeyAmongTheCertificatesIsRefused() {
        AuditDestinationSettings settings = new AuditDestinationSettings(
                null, null, null, null, null, "https://10.1.2.3:8088", null, null, null, CA + KEY);

        assertThatThrownBy(() -> destinations.create(new Request(
                        "splunk", AuditDestinationKind.SPLUNK_HEC, false, settings, Map.of("token", TOKEN))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("settings.caPem: ")
                .hasMessageNotContaining("c2VjcmV0");
        assertThat(destinations.list()).isEmpty();
    }

    @Test
    void anAddressOfThisMachineATakenNameAndAMissingSecretAreRefused() {
        created();

        assertThatThrownBy(() -> destinations.create(splunk("other", "https://127.0.0.1:8088", TOKEN)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("settings: ");
        assertThatThrownBy(() -> destinations.create(splunk("other", "https://10.1.2.3:8088", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("secrets.token: ");
        assertProblem(
                () -> destinations.create(splunk("splunk", "https://10.1.2.3:8088", TOKEN)),
                AuditExportProblems.DUPLICATE_AUDIT_DESTINATION_NAME);
    }

    // ---- delivery ------------------------------------------------------------------------------------

    @Test
    void itGetsWhatIsRecordedFromThenOnInOrderAndOnce() throws Exception {
        record();
        UUID id = destinations
                .create(splunk("splunk", "https://10.1.2.3:8088", TOKEN))
                .destination()
                .id();
        chainAll();
        run(id);
        assertThat(receiver.got)
                .as("nothing that was written before")
                .noneMatch(e -> e.body().contains(ACTION));
        assertThat(destination(id).cursor()).isEqualTo(chainStore.state().headSeq());
        receiver.got.clear();

        List<Long> waiting = waiting(id, 3);
        run(id);

        assertThat(receiver.numbers()).containsExactlyElementsOf(waiting);
        assertThat(receiver.got.getFirst().hash()).isEqualTo(receiver.got.get(1).prevHash());
        assertThat(status(id).delivery()).hasValueSatisfying(d -> {
            assertThat(d.failures()).isZero();
            assertThat(d.deliveredAt()).isNotNull();
        });
    }

    @Test
    void whatWasNotAcceptedIsSentAgainAsAWhole(CapturedOutput output) throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 3);
        long before = destination(id).cursor();
        receiver.gone = true;
        run(id);

        assertThat(destination(id).cursor()).isEqualTo(before);
        assertThat(status(id).delivery()).hasValueSatisfying(d -> {
            assertThat(d.failures()).isEqualTo(1);
            assertThat(d.lastError()).startsWith("TIMEOUT entries ").doesNotContain(CONTENT);
        });
        assertThat(status(id).refusedEntry()).as("nobody refused anything").isNull();

        receiver.gone = false;
        run(id);

        assertThat(receiver.numbers()).containsExactlyElementsOf(waiting);
        assertThat(output.getAll()).doesNotContain(TOKEN, CONTENT);
    }

    @Test
    void anEntryItAlwaysRefusesIsFoundAndCanBeLeftOut() throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 5);
        long bad = waiting.get(2);
        receiver.refuses = e -> e.seq() == bad;
        run(id);
        assertThat(status(id).refusedEntry()).as("one of several").isNull();
        assertProblem(() -> destinations.skip(id, bad), AuditExportProblems.AUDIT_ENTRY_NOT_REFUSED);

        // The batches grow again after the first, so it can take a few runs until it is alone.
        for (int i = 0; i < 5 && status(id).refusedEntry() == null; i++) {
            run(id);
        }

        assertThat(receiver.numbers()).containsExactlyElementsOf(waiting.subList(0, 2));
        assertThat(status(id).refusedEntry()).isEqualTo(bad);
        assertProblem(() -> destinations.skip(id, bad + 1), AuditExportProblems.AUDIT_ENTRY_NOT_REFUSED);

        destinations.skip(id, bad);
        run(id);

        List<Long> expected = new ArrayList<>(waiting);
        expected.set(2, 0L);
        assertThat(receiver.numbers().subList(0, waiting.size())).containsExactlyElementsOf(expected);
        assertThat(receiver.got.get(2).kind()).isEqualTo(Kind.GAP);
        assertThat(receiver.got.get(2).body()).contains("Entry " + bad + " ").doesNotContain(CONTENT);
        assertThat(jdbc.queryForObject(
                        "SELECT params ->> 'entry' FROM audit_event WHERE action = 'SKIP_AUDIT_ENTRY'", String.class))
                .isEqualTo(Long.toString(bad));
        assertThat(user.recorded()).contains("audit-destination.skip SUCCEEDED");
        assertProblem(() -> destinations.skip(id, bad), AuditExportProblems.AUDIT_ENTRY_NOT_REFUSED);
    }

    /** The receiver it has now never saw that entry, so nobody may leave it out. */
    @Test
    void whatTheReceiverBeforeRefusedIsForgottenWhenItChanges() throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 1);
        receiver.refuses = _ -> true;
        run(id);
        run(id);
        assertThat(status(id).refusedEntry()).isEqualTo(waiting.getFirst());

        destinations.update(id, splunk("splunk", "https://10.1.2.4:8088", "another-token"));

        assertThat(status(id).refusedEntry()).isNull();
        assertProblem(() -> destinations.skip(id, waiting.getFirst()), AuditExportProblems.AUDIT_ENTRY_NOT_REFUSED);
        assertThat(status(id).delivery())
                .hasValueSatisfying(
                        d -> assertThat(d.failures()).as("still behind").isEqualTo(2));

        SecurityContext somebody = SecurityContextHolder.getContext();
        receiver.refuses = _ -> {
            // It is changed again while the one before answers.
            new DelegatingSecurityContextRunnable(
                            () -> destinations.update(id, splunk("splunk", "https://10.1.2.5:8088", "a-third-token")),
                            somebody)
                    .run();
            return true;
        };
        run(id);
        assertThat(status(id).refusedEntry()).isNull();
    }

    // ---- sending again ---------------------------------------------------------------------------------

    /** Delivers {@code records} records that are one day apart, the last one today, and returns their numbers. */
    private List<Long> delivered(UUID id, int records) throws InterruptedException {
        List<Long> numbers = waiting(id, records);
        run(id);
        receiver.got.clear();
        long last = numbers.getLast();
        jdbc.update("UPDATE audit_chain_entry SET ts = now() - make_interval(days => (? - seq)::int)", last);
        return numbers;
    }

    private static Instant daysAgo(int days) {
        return Instant.now().minusSeconds(days * 86_400L + 3600);
    }

    @Test
    void whatWasWrittenSinceATimeIsSentAgainWithItsNumbersAndThenItGoesOn() throws Exception {
        UUID id = created();
        List<Long> numbers = delivered(id, 5);
        Instant deliveredAt = status(id).delivery().orElseThrow().deliveredAt();
        AuditDestinations.Resend preview = destinations.previewResend(id, daysAgo(2));
        assertThat(preview.firstEntry()).isEqualTo(numbers.get(2));
        assertThat(preview.entries()).isEqualTo(3);
        assertThat(preview.complete()).isTrue();
        assertThat(destination(id).cursor()).as("a preview changes nothing").isEqualTo(numbers.getLast());

        Status after = destinations.resend(id, daysAgo(2));

        assertThat(after.destination().cursor()).isEqualTo(numbers.get(1));
        assertThat(after.delivery()).hasValueSatisfying(d -> {
            assertThat(d.deliveredAt()).as("nothing was delivered by that").isEqualTo(deliveredAt);
            assertThat(d.waitingSince()).isNotNull();
        });
        List<Long> all = waiting(id, 1);
        run(id);
        assertThat(receiver.numbers()).containsExactlyElementsOf(all).startsWith(numbers.get(2), numbers.get(3));
        assertThat(destination(id).cursor()).isEqualTo(chainStore.state().headSeq());
        assertThat(user.recorded()).contains("audit-destination.resend SUCCEEDED");
        assertThat(jdbc.queryForObject(
                        "SELECT outcome || ' ' || (params ->> 'entry') FROM audit_event WHERE action = 'RESEND_AUDIT_ENTRIES'",
                        String.class))
                .isEqualTo("SUCCESS " + numbers.get(2));
    }

    @Test
    void aBatchThatIsOnItsWayThenDoesNotMoveItOn() throws Exception {
        UUID id = created();
        List<Long> numbers = delivered(id, 4);
        List<Long> next = waiting(id, 2);
        SecurityContext somebody = SecurityContextHolder.getContext();
        receiver.refuses = e -> {
            // The first time the batch arrives, somebody asks for older ones.
            if (receiver.sizes.getLast() == next.size() && destination(id).cursor() == numbers.getLast()) {
                new DelegatingSecurityContextRunnable(() -> destinations.resend(id, daysAgo(1)), somebody).run();
            }
            return false;
        };

        run(id);
        assertThat(destination(id).cursor()).isEqualTo(numbers.get(1));
        receiver.got.clear();
        receiver.refuses = _ -> false;
        run(id);

        assertThat(receiver.numbers()).contains(numbers.get(2), numbers.get(3)).containsAll(next);
    }

    @Test
    void itOnlyGoesBackAndOnlyAsFarAsTheChain() throws Exception {
        UUID id = created();
        List<Long> numbers = delivered(id, 4);
        assertProblem(
                () -> destinations.resend(id, Instant.now().plusSeconds(3600)),
                AuditExportProblems.AUDIT_DESTINATION_NOTHING_TO_RESEND);
        jdbc.update("UPDATE audit_destination SET cursor_seq = ? WHERE id = ?", numbers.getFirst(), id);
        assertProblem(
                () -> destinations.resend(id, daysAgo(1)), AuditExportProblems.AUDIT_DESTINATION_NOTHING_TO_RESEND);
        jdbc.update("UPDATE audit_destination SET cursor_seq = ? WHERE id = ?", numbers.getLast(), id);

        jdbc.update("UPDATE audit_chain_entry SET ts = ts - interval '40 days' WHERE seq <= ?", numbers.get(1));
        retention.purgeBatch(daysAgo(30), 10_000);
        AuditDestinations.Resend preview = destinations.previewResend(id, daysAgo(60));

        assertThat(preview.firstEntry()).isEqualTo(numbers.get(2));
        assertThat(preview.complete()).as("older ones were removed").isFalse();
        assertThat(destinations.previewResend(id, daysAgo(0)).complete()).isTrue();
    }

    @Test
    void aPreviewIsNotCompleteWhenTheChainBeganLaterThanTheTrail() throws Exception {
        UUID id = created();
        delivered(id, 2);
        assertThat(chainStore.state().firstSeq())
                .as("nothing was removed from it")
                .isEqualTo(1);

        jdbc.update("UPDATE audit_chain SET purged_txid = 7, purged_seq = 7");
        assertThat(destinations.previewResend(id, Instant.EPOCH).complete()).isFalse();
        jdbc.update("UPDATE audit_chain SET purged_txid = 0, purged_seq = 0");
        assertThat(destinations.previewResend(id, Instant.EPOCH).complete()).isTrue();
    }

    /** What was wrong with it, or with its receiver, may be put right. */
    @Test
    void anEntryThatWasLeftOutIsSentAgainToo() throws Exception {
        UUID id = created();
        List<Long> numbers = delivered(id, 4);
        jdbc.update("UPDATE audit_destination SET skip_seq = ? WHERE id = ?", numbers.getFirst(), id);
        destinations.resend(id, daysAgo(1));
        assertThat(destination(id).skip()).as("not sent again").isEqualTo(numbers.getFirst());

        jdbc.update("UPDATE audit_destination SET skip_seq = ? WHERE id = ?", numbers.get(2), id);
        jdbc.update("UPDATE audit_destination SET cursor_seq = ? WHERE id = ?", numbers.getLast(), id);
        assertThat(destinations.previewResend(id, daysAgo(1)).firstEntry()).isEqualTo(numbers.get(2));
        destinations.resend(id, daysAgo(1));
        run(id);

        assertThat(receiver.numbers()).startsWith(numbers.get(2), numbers.get(3));
    }

    /** Without an index for the time, all entries before it are read. */
    @Test
    void lookingForATimeInALongChainMayTakeLongerThanOtherQuestions() {
        TransactionTemplate shared = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        String limit = shared.execute(_ -> {
            jdbc.execute("SET LOCAL statement_timeout = 1000");
            chainStore.firstSince(Instant.now());
            return jdbc.queryForObject("SHOW statement_timeout", String.class);
        });
        assertThat(limit).isEqualTo("10min");
    }

    /** A receiver that is not well, or does not know the credentials, refuses good entries, one by one too. */
    @Test
    void anEntryThatMetAnOutageCannotBeLeftOut() throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 2);
        receiver.refuses = _ -> true;
        receiver.blames = false;
        run(id);
        run(id);

        assertThat(status(id).delivery()).hasValueSatisfying(d -> {
            assertThat(d.failures()).isEqualTo(2);
            assertThat(d.lastError()).startsWith("REFUSED at entry " + waiting.getFirst() + ": ");
        });
        assertThat(status(id).refusedEntry()).isNull();
        assertProblem(() -> destinations.skip(id, waiting.getFirst()), AuditExportProblems.AUDIT_ENTRY_NOT_REFUSED);

        receiver.refuses = _ -> false;
        run(id);
        assertThat(receiver.numbers()).containsExactlyElementsOf(waiting);
    }

    @Test
    void onlyWhoHoldsTheLeaseMovesItAndAnotherTakesOverWithoutAGap() throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 2);
        jdbc.update("UPDATE audit_destination SET enabled = true, lease_owner = 'crashed',"
                + " lease_until = now() + interval '1 hour'");
        long from = destination(id).cursor();

        delivery.send(id, OWNER);
        assertThat(store.claim(id, OWNER)).isFalse();
        assertThat(store.renew(id, OWNER)).isFalse();
        assertThat(store.advance(id, OWNER, from, from + 1)).isFalse();
        assertThat(receiver.got).isEmpty();
        assertThat(destination(id).cursor()).isEqualTo(from);

        run(id); // as after the lease has ended
        assertThat(receiver.numbers()).containsExactlyElementsOf(waiting);
        assertThat(store.advance(id, "crashed", from, from + 1))
                .as("the one that comes back")
                .isFalse();
    }

    @Test
    void oneThatIsOffGetsNothingAndIsWaitedFor() throws Exception {
        UUID id = created();
        waiting(id, 1);
        jdbc.update("UPDATE audit_destination SET lease_owner = ?, lease_until = now() + interval '1 hour'", OWNER);

        delivery.send(id, OWNER);

        assertThat(receiver.got).isEmpty();
        assertThat(status(id).delivery())
                .hasValueSatisfying(d -> assertThat(d.waitingSince()).isNotNull());
        assertThat(health.receivers()).anyMatch(r -> "Audit destination splunk".equals(r.subject()));
    }

    // ---- retention -----------------------------------------------------------------------------------

    private void makeOld(String age) {
        jdbc.update("UPDATE audit_chain_entry SET ts = now() - ?::interval", age);
    }

    @Test
    void retentionWaitsForItAndTellsItWhatItRemovedInTheEnd() throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 3);
        Instant cutoff = Instant.now().minusSeconds(8 * 86_400);
        makeOld("20 days");

        retention.purgeBatch(cutoff, 10_000);
        assertThat(chainStore.state().firstSeq())
                .as("what it has not received stays")
                .isLessThanOrEqualTo(waiting.getFirst());

        makeOld("40 days");
        assertThat(retention.preview(cutoff).rows()).isPositive();
        retention.purgeBatch(cutoff, 10_000);
        assertThat(chainStore.state().firstSeq()).isEqualTo(waiting.getLast());
        assertThat(health.receivers())
                .filteredOn(r -> "Audit destination splunk".equals(r.subject()))
                .singleElement()
                .satisfies(r -> assertThat(r.behind()).isTrue());

        run(id);

        assertThat(receiver.numbers()).containsExactly(0L, waiting.getLast());
        assertThat(receiver.got.getFirst().kind()).isEqualTo(Kind.GAP);
        assertThat(followers.untold(AuditDestinations.follower(id))).isEmpty();
    }

    /** What the retention of a release does that has a chain and knows no destinations. */
    private void olderReleaseRemoves(long through) {
        jdbc.update("DELETE FROM audit_chain_entry WHERE seq <= ?", through);
        jdbc.update("UPDATE audit_chain SET first_seq = ?", through + 1);
    }

    private long notedLosses(UUID id) {
        Long noted = jdbc.queryForObject(
                "SELECT count(*) FROM audit_receiver_gap WHERE plugin_id = ? AND delivered_at IS NULL",
                Long.class,
                "feature:" + AuditDestinations.follower(id));
        return noted == null ? 0 : noted;
    }

    @Test
    void whatAnOlderReleaseRemovedIsNotedAndTold() throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 4);
        olderReleaseRemoves(waiting.get(1));
        receiver.gone = true;
        run(id);
        assertThat(notedLosses(id))
                .as("it is alerted on until the receiver knows")
                .isEqualTo(1);

        receiver.gone = false;
        run(id);
        run(id);

        assertThat(receiver.numbers()).containsExactly(0L, waiting.get(2), waiting.get(3));
        assertThat(receiver.got.getFirst().kind()).isEqualTo(Kind.GAP);
        assertThat(notedLosses(id)).isZero();
        assertThat(destination(id).cursor()).isEqualTo(chainStore.state().headSeq());
    }

    /** A replica that starts with the feature off removes its place in the trail, and what it was not told goes with it. */
    @Test
    void aLossWhoseNoteIsGoneIsToldAllTheSame() throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 3);
        makeOld("40 days");
        retention.purgeBatch(Instant.now().minusSeconds(8 * 86_400), 10_000);
        assertThat(notedLosses(id)).isEqualTo(1);
        followers.unfollow(AuditDestinations.follower(id));
        assertThat(notedLosses(id)).isZero();

        delivery.tick();
        run(id);

        assertThat(receiver.numbers()).containsExactly(0L, waiting.getLast());
        assertThat(receiver.got.getFirst().kind()).isEqualTo(Kind.GAP);
    }

    @Test
    void entriesFromBeforeItWasAddedAreNoLossWhenTheyGo() throws Exception {
        UUID id = destinations
                .create(splunk("splunk", "https://10.1.2.3:8088", TOKEN))
                .destination()
                .id();
        record();
        record();
        chainAll();
        jdbc.update("""
                UPDATE audit_receiver SET pos_txid = head.txid, pos_seq = head.seq
                FROM (SELECT pos_txid AS txid, pos_seq AS seq FROM audit_event e
                      ORDER BY e.pos_txid DESC, e.pos_seq DESC LIMIT 1) head
                WHERE plugin_id = ?""", "feature:" + AuditDestinations.follower(id));
        makeOld("40 days");
        long last = chainStore.state().headSeq();
        record();
        chainAll();

        retention.purgeBatch(Instant.now().minusSeconds(8 * 86_400), 10_000);
        assertThat(chainStore.state().firstSeq()).isEqualTo(last + 1);
        run(id);

        assertThat(receiver.got).isNotEmpty().noneMatch(e -> e.kind() == Kind.GAP);
        assertThat(receiver.numbers().getFirst()).isEqualTo(last + 1);
    }

    /** Entries are kept for 90 days, which is longer than somebody is waited for. */
    @Test
    void itSaysWhenTheOldestThatWaitsIsLost() throws Exception {
        UUID id = created();
        waiting(id, 1);
        run(id);
        assertThat(status(id).keptUntil()).isNull();

        waiting(id, 1);

        Status status = status(id);
        Instant written = status.delivery().orElseThrow().waitingSince();
        assertThat(status.waitingSince()).isEqualTo(written);
        assertThat(status.keptUntil()).isEqualTo(written.plus(Duration.ofDays(90)));
    }

    /** The trail can have a shorter retention than the chain. */
    @Test
    void itSaysSoWhenTheTrailHasLostTheRecordAlready() {
        UUID id = created();
        waiting(id, 2);
        Instant written = chainStore
                .after(destination(id).cursor(), Long.MAX_VALUE, 1)
                .getFirst()
                .ts();
        jdbc.update("DELETE FROM audit_event");

        Status status = status(id);

        assertThat(status.delivery().orElseThrow().waitingSince()).isNull();
        assertThat(status.waitingSince()).isEqualTo(written);
        assertThat(status.keptUntil()).isEqualTo(written.plus(Duration.ofDays(90)));
    }

    @Test
    void anOlderInstanceNotesAGapThatIsNoneAndNobodyIsToldOfIt() throws Exception {
        UUID id = created();
        List<Long> waiting = waiting(id, 2);
        jdbc.update(
                "INSERT INTO audit_receiver_gap (count, first_ts, last_ts, plugin_id) VALUES (2, now(), now(), ?)",
                "feature:" + AuditDestinations.follower(id));

        run(id);

        assertThat(receiver.numbers()).containsExactlyElementsOf(waiting);
        assertThat(followers.untold(AuditDestinations.follower(id))).isEmpty();
    }

    @Test
    void oneThatWasForgottenWhileTheFeatureWasOffIsWaitedForAgain() {
        UUID id = created();
        String follower = AuditDestinations.follower(id);
        followers.unfollow(follower);

        delivery.tick();

        assertThat(followers.position(follower)).isPresent();
        assertThat(health.receivers()).anyMatch(r -> "Audit destination splunk".equals(r.subject()));
    }

    // ---- the test ------------------------------------------------------------------------------------

    @Test
    void aTestThatDoesNotArriveIsRecordedWithItsReasonAlone() {
        UUID id = created();
        destinations.update(id, splunk("splunk", "https://10.1.2.3:8088/" + PATH, TOKEN));
        // An address that was allowed when it was saved.
        jdbc.update("UPDATE audit_destination SET settings = jsonb_set(settings, '{url}', '\"https://127.0.0.1:1\"')");

        AuditDestinations.TestResult result = destinations.test(id);

        assertThat(result.sent()).isFalse();
        assertThat(result.reason()).isEqualTo("ADDRESS");
        assertThat(result.message()).doesNotContain(PATH);
        assertThat(jdbc.queryForObject(
                        "SELECT outcome || ' ' || error FROM audit_event WHERE action = 'TEST_AUDIT_DESTINATION'",
                        String.class))
                .startsWith("FAILURE ADDRESS: ")
                .doesNotContain(TOKEN, PATH);
        assertThat(user.recorded()).as("it is not held").doesNotContain("audit-destination.test SUCCEEDED");
    }
}
