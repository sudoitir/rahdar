package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ConnectionReport;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.ErrorInfo;
import io.github.sudoitir.openbroker.ErrorReasons;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.NodeOutcome;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.access.AccessSnapshot;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.kafka.KafkaOptions;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.CoreConnectionSettings;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.Checked;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.Resolved;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaCredentials;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaOAuth;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.KafkaConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ConnectionCheck;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KafkaConnectionDetail;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The Kafka connection is checked as a whole, and a check names every node and each failure's cause. */
class KafkaRegistrarTest {

    private final BrokerGateway gateway = mock(BrokerGateway.class);
    private final KafkaConnectionRepository connections = mock(KafkaConnectionRepository.class);
    private final ConnectionSettingsSource settings = mock(ConnectionSettingsSource.class);
    private final KafkaRegistrySecrets registrySecrets = mock(KafkaRegistrySecrets.class);
    private final KafkaConnectSecrets connectSecrets = mock(KafkaConnectSecrets.class);
    private final KafkaOAuthSecrets oauthSecrets = mock(KafkaOAuthSecrets.class);
    private final KafkaOAuthTokens tokens = mock(KafkaOAuthTokens.class);
    private boolean accepts;
    private final KafkaRegistrar registrar = new KafkaRegistrar(
            gateway,
            BrokerDrivers.load(),
            connections,
            settings,
            host -> accepts,
            registrySecrets,
            connectSecrets,
            oauthSecrets,
            tokens);

    private static KafkaConnection plaintext(String... servers) {
        return new KafkaConnection(
                KafkaModule.SYSTEM, List.of(servers), KafkaOptions.PLAINTEXT, null, null, null, null);
    }

    private static KafkaConnection sasl(String mechanism, KafkaCredentials credentials) {
        return new KafkaConnection(
                KafkaModule.SYSTEM, List.of("k1:9092"), KafkaOptions.SASL_SSL, mechanism, credentials, null, null);
    }

    // ---- bootstrap servers ----------------------------------------------------------------------------------

    @Test
    void everyTokenOfTheFieldIsKeptWithTheDefaultPort() {
        assertThat(KafkaRegistrar.parse(List.of("k1:9092, k2\nk3:9093", "k1:9092")))
                .containsExactly("k1:9092", "k2:9092", "k3:9093");
    }

    @Test
    void aSchemeOrAnAccountIsRefused() {
        assertThatThrownBy(() -> KafkaRegistrar.parse(List.of("kafka://k1:9092")))
                .hasMessageContaining("without a scheme or an account");
        assertThatThrownBy(() -> KafkaRegistrar.parse(List.of("user:pw@k1:9092")))
                .hasMessageContaining("without a scheme or an account");
        assertThatThrownBy(() -> KafkaRegistrar.parse(List.of("ops:example@k1:9092")))
                .hasMessageContaining("k1:9092")
                .hasMessageNotContaining("example");
        assertThatThrownBy(() -> KafkaRegistrar.parse(List.of("k1:notaport"))).hasMessageContaining("port");
    }

    // ---- security settings ----------------------------------------------------------------------------------

    @Test
    void aMechanismIsRequiredExactlyForSasl() {
        assertThatThrownBy(() -> KafkaRegistrar.validated(sasl(null, null)))
                .hasMessageContaining("saslMechanism is required");
        KafkaConnection stray = new KafkaConnection(
                KafkaModule.SYSTEM, List.of("k1"), KafkaOptions.SSL, KafkaOptions.PLAIN, null, null, null);
        assertThatThrownBy(() -> KafkaRegistrar.validated(stray)).hasMessageContaining("only for SASL");
    }

    @Test
    void credentialsMustMatchTheMechanismAndNameTheMissingMember() {
        assertThatThrownBy(() ->
                        KafkaRegistrar.validated(sasl(KafkaOptions.PLAIN, new KafkaCredentials(null, "pw", null))))
                .hasMessageContaining("credentials.username");
        assertThatThrownBy(() -> KafkaRegistrar.validated(
                        sasl(KafkaOptions.SCRAM_SHA_512, new KafkaCredentials("u", null, null))))
                .hasMessageContaining("credentials.password");
        assertThatThrownBy(() ->
                        KafkaRegistrar.validated(sasl(KafkaOptions.OAUTHBEARER, new KafkaCredentials("u", "p", null))))
                .hasMessageContaining("credentials.token");
        assertThat(KafkaRegistrar.validated(sasl(KafkaOptions.OAUTHBEARER, new KafkaCredentials(null, null, "t"))))
                .isNotNull();
    }

    @Test
    void anAccountOnAPlainConnectionIsRefused() {
        KafkaConnection withAccount = new KafkaConnection(
                KafkaModule.SYSTEM,
                List.of("k1"),
                KafkaOptions.PLAINTEXT,
                null,
                new KafkaCredentials("u", "p", null),
                null,
                null);
        assertThatThrownBy(() -> KafkaRegistrar.validated(withAccount)).hasMessageContaining("only for SASL");
    }

    // ---- what a check reports -------------------------------------------------------------------------------

    private static NodeDescription broker(String id, String address, boolean voter, boolean leader) {
        return new NodeDescription(
                NodeId.of(id),
                id,
                new Membership(Optional.empty(), Designation.NONE, Serving.ACTIVE, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(Endpoint.of(Plane.DATA, KafkaOptions.PROTOCOL, address)),
                Optional.empty(),
                List.of(),
                Attributes.builder()
                        .putRaw("kafka.cluster_id", "Mk3OEYBSD34fcwNTJENDM2Qk")
                        .putRaw("kafka.quorum_voter", voter)
                        .putRaw("kafka.quorum_leader", leader)
                        .build(),
                Optional.empty());
    }

    private static BrokerException refused(String reason, Throwable cause) {
        return new BrokerException(
                Status.UNAVAILABLE,
                new ErrorInfo(reason, ErrorReasons.DOMAIN, Map.of()),
                Dispatch.NOT_SENT,
                null,
                "broker said no",
                cause);
    }

    /** A failure the driver attributed to {@code endpoint}, as {@code Reach} does for a broker it could not reach. */
    private static BrokerException refused(String reason, String endpoint, Throwable cause) {
        return new BrokerException(
                Status.UNAVAILABLE,
                new ErrorInfo(reason, ErrorReasons.DOMAIN, Map.of("kafka.endpoint", endpoint)),
                Dispatch.NOT_SENT,
                null,
                "broker said no",
                cause);
    }

    @Test
    void aPartlyReachedClusterNamesTheNodeItCouldNotReach() {
        NodeDescription one = broker("1", "k1:9092", true, true);
        NodeDescription two = broker("2", "k2:9092", true, false);
        BrokerException unreachable =
                refused(ErrorReasons.UNREACHABLE, new java.net.ConnectException("Connection refused"));
        Partial<List<NodeDescription>> nodes = new Partial<>(
                List.of(one, two),
                Map.of(
                        one.node(),
                        NodeOutcome.APPLIED,
                        two.node(),
                        NodeOutcome.APPLIED,
                        NodeId.of("3"),
                        NodeOutcome.FAILED),
                Map.of(NodeId.of("3"), unreachable));
        when(gateway.verify(any(), any(), any(), any()))
                .thenReturn(new ConnectionReport(nodes, new AccessSnapshot(Map.of(), Instant.now())));

        Checked checked = registrar.check(plaintext("k1"));

        assertThat(checked.passed()).isTrue();
        assertThat(checked.view().clusterId()).isEqualTo("Mk3OEYBSD34fcwNTJENDM2Qk");
        assertThat(checked.view().nodes())
                .extracting(n -> n.id() + ":" + n.outcome() + ":" + n.cause())
                .containsExactly("1:OK:null", "2:OK:null", "3:UNREACHABLE:REFUSED");
        assertThat(checked.view().quorum().available()).isTrue();
        assertThat(checked.view().quorum().leader()).isEqualTo("1");
        assertThat(checked.view().quorum().voters()).isEqualTo(2);
        assertThat(checked.view().version().mode()).isEqualTo("KRaft");
        assertThat(checked.view().version().exact()).isFalse();
        assertThat(checked.view().version().text()).startsWith("at least ");
        assertThat(checked.nodes()).extracting(n -> n.name()).containsExactly("broker-1", "broker-2");
    }

    @Test
    void aNodeCarriesItsVersionAndWhereItSitsAgainstTheSupportedRange() {
        NodeDescription one = withVersion(broker("1", "k1:9092", true, true), "at least 3.0");
        when(gateway.verify(any(), any(), any(), any()))
                .thenReturn(new ConnectionReport(
                        Partial.complete(List.of(one), List.of(one.node())),
                        new AccessSnapshot(Map.of(), Instant.now())));

        Checked checked = registrar.check(plaintext("k1"));

        assertThat(checked.view().nodes().getFirst().version().text()).isEqualTo("at least 3.0");
        assertThat(checked.view().nodes().getFirst().version().support())
                .isEqualTo(io.github.sudoitir.rahdar.platform.broker.BrokerVersion.Support.SUPPORTED);
        assertThat(checked.view().version().exact()).isFalse();
    }

    @Test
    void aVersionThatNamesNoReleaseIsUnknown() {
        assertThat(supportOf("kafka")).isEqualTo(BrokerVersion.Support.UNKNOWN);
        assertThat(supportOf("3")).isEqualTo(BrokerVersion.Support.UNKNOWN);
        assertThat(supportOf("3.")).isEqualTo(BrokerVersion.Support.UNKNOWN);
        assertThat(supportOf("3.x")).isEqualTo(BrokerVersion.Support.UNKNOWN);
        assertThat(supportOf("build 3.0")).isEqualTo(BrokerVersion.Support.SUPPORTED);
    }

    @Test
    void anUnavailableCapabilityCarriesTheDriversRemedy() {
        NodeDescription one = broker("1", "k1:9092", true, true);
        io.github.sudoitir.openbroker.access.Capability quorum =
                new io.github.sudoitir.openbroker.access.Capability("kafka.quorum");
        Map<io.github.sudoitir.openbroker.access.Capability, Assessment> assessments = Map.of(
                quorum,
                Assessment.unavailable(
                        "The controller quorum is not readable.",
                        Optional.of(new io.github.sudoitir.openbroker.access.Remedy(
                                "Upgrade the metadata version.", "kafka-features.sh upgrade", "text/x-shellscript"))));
        when(gateway.verify(any(), any(), any(), any()))
                .thenReturn(new ConnectionReport(
                        Partial.complete(List.of(one), List.of(one.node())),
                        new AccessSnapshot(assessments, Instant.now())));

        var finding = registrar.check(plaintext("k1")).view().access().getFirst();

        assertThat(finding.snippet()).isEqualTo("kafka-features.sh upgrade");
        assertThat(finding.remedy().mediaType()).isEqualTo("text/x-shellscript");
    }

    @Test
    void routingIsNotApplicableAndMoveAndDeleteStateTheAppendOnlyReason() {
        NodeDescription one = broker("1", "k1:9092", true, true);
        Map<io.github.sudoitir.openbroker.access.Capability, Assessment> assessments = Map.of(
                io.github.sudoitir.openbroker.access.Capability.MOVE_MESSAGES,
                Assessment.unavailable("driver words", Optional.empty()));
        when(gateway.verify(any(), any(), any(), any()))
                .thenReturn(new ConnectionReport(
                        Partial.complete(List.of(one), List.of(one.node())),
                        new AccessSnapshot(assessments, Instant.now())));

        var access = registrar.check(plaintext("k1")).view().access();

        assertThat(access)
                .filteredOn(f -> f.capability().equals("routing"))
                .singleElement()
                .satisfies(f -> {
                    assertThat(f.applicable()).isFalse();
                    assertThat(f.reason()).isNotBlank();
                });
        assertThat(access)
                .filteredOn(f -> f.capability().equals("messages.move"))
                .singleElement()
                .satisfies(f -> {
                    assertThat(f.applicable()).isTrue();
                    assertThat(f.status()).isEqualTo("UNAVAILABLE");
                    assertThat(f.reason()).isEqualTo(KafkaRegistrar.APPEND_ONLY_REASON);
                });
    }

    @Test
    void theRegisteredClustersLedgerHasRoutingAsTheOnlyNotApplicableRow() {
        Map<io.github.sudoitir.openbroker.access.Capability, Assessment> assessed = Map.of(
                io.github.sudoitir.openbroker.access.Capability.MOVE_MESSAGES,
                Assessment.unavailable("driver words", Optional.empty()),
                io.github.sudoitir.openbroker.access.Capability.DELETE_MESSAGES,
                Assessment.unavailable("driver words", Optional.empty()),
                io.github.sudoitir.openbroker.access.Capability.COPY_MESSAGES,
                Assessment.unknown("not probed"));

        var access = registrar.access(assessed);

        assertThat(access)
                .filteredOn(f -> !f.applicable())
                .extracting(f -> f.capability())
                .containsExactly("routing");
        assertThat(access)
                .filteredOn(f ->
                        f.capability().equals("messages.move") || f.capability().equals("messages.delete"))
                .hasSize(2)
                .allSatisfy(f -> {
                    assertThat(f.applicable()).isTrue();
                    assertThat(f.status()).isEqualTo("UNAVAILABLE");
                    assertThat(f.reason()).isEqualTo(KafkaRegistrar.APPEND_ONLY_REASON);
                });
        assertThat(access)
                .filteredOn(f -> f.capability().equals("messages.copy"))
                .singleElement()
                .satisfies(f -> assertThat(f.applicable()).isTrue());
    }

    @Test
    void aFeatureTheClustersModeLacksIsNotApplicableWithTheModeReason() {
        // A KRaft-only feature on a ZooKeeper cluster: not something this cluster could be given, so it is listed
        // apart in Supported features with the driver's reason, and hidden everywhere else.
        Map<io.github.sudoitir.openbroker.access.Capability, Assessment> assessed = Map.of(
                io.github.sudoitir.openbroker.access.Capability.COPY_MESSAGES,
                Assessment.unavailable("Only on KRaft clusters.", Assessment.Cause.MODE, Optional.empty()),
                io.github.sudoitir.openbroker.access.Capability.MOVE_MESSAGES,
                Assessment.unavailable("driver words", Assessment.Cause.VERSION, Optional.empty()));

        var access = registrar.access(assessed);

        assertThat(access)
                .filteredOn(f -> f.capability().equals("messages.copy"))
                .singleElement()
                .satisfies(f -> {
                    assertThat(f.applicable()).isFalse();
                    assertThat(f.reason()).isEqualTo("Only on KRaft clusters.");
                });
        assertThat(access)
                .filteredOn(f -> f.capability().equals("messages.move"))
                .singleElement()
                .satisfies(f -> assertThat(f.applicable()).isTrue());
    }

    private static NodeDescription withVersion(NodeDescription node, String version) {
        return new NodeDescription(
                node.node(),
                node.nativeId(),
                node.membership(),
                node.functions(),
                node.endpoints(),
                node.version(),
                node.conditions(),
                Attributes.builder()
                        .putRaw("kafka.cluster_id", "Mk3OEYBSD34fcwNTJENDM2Qk")
                        .putRaw("kafka.cluster_version", version)
                        .putRaw("kafka.cluster_mode", "kraft")
                        .build(),
                node.serverTime());
    }

    private BrokerVersion.Support supportOf(String version) {
        NodeDescription one = withVersion(broker("1", "k1:9092", true, true), version);
        when(gateway.verify(any(), any(), any(), any()))
                .thenReturn(new ConnectionReport(
                        Partial.complete(List.of(one), List.of(one.node())),
                        new AccessSnapshot(Map.of(), Instant.now())));
        return registrar
                .check(plaintext("k1"))
                .view()
                .nodes()
                .getFirst()
                .version()
                .support();
    }

    @Test
    void aClusterWithNoVotersIsZooKeeperAndItsQuorumIsUnavailable() {
        NodeDescription one = broker("1", "k1:9092", false, false);
        when(gateway.verify(any(), any(), any(), any()))
                .thenReturn(new ConnectionReport(
                        Partial.complete(List.of(one), List.of(one.node())),
                        new AccessSnapshot(Map.of(), Instant.now())));

        Checked checked = registrar.check(plaintext("k1"));

        assertThat(checked.view().version().mode()).isEqualTo("ZooKeeper");
        assertThat(checked.view().quorum().available()).isFalse();
        assertThat(checked.view().quorum().reason()).contains("ZooKeeper");
    }

    @Test
    void eachFailureNamesItsCauseAndTheNextAction() {
        assertCause(refused(ErrorReasons.CREDENTIALS_REJECTED, null), "AUTHENTICATION");
        assertCause(refused(ErrorReasons.NOT_AUTHORIZED, null), "AUTHORIZATION");
        assertCause(refused(ErrorReasons.TLS_HANDSHAKE_FAILED, null), "TLS");
        assertCause(refused(ErrorReasons.UNSUPPORTED_VERSION, null), "UNSUPPORTED_VERSION");
        assertCause(refused(ErrorReasons.UNREACHABLE, new java.net.UnknownHostException("k1")), "DNS");
        assertCause(refused(ErrorReasons.UNREACHABLE, new java.net.ConnectException("Connection refused")), "REFUSED");
        assertCause(refused(ErrorReasons.UNREACHABLE, new java.net.SocketTimeoutException("timed out")), "TIMEOUT");
    }

    private void assertCause(BrokerException failure, String cause) {
        doThrow(failure).when(gateway).verify(any(), any(), any(), any());

        Checked checked = registrar.check(plaintext("k1"));

        assertThat(checked.passed()).isFalse();
        assertThat(checked.view().failure().cause()).isEqualTo(cause);
        assertThat(checked.view().failure().next()).isNotBlank();
        assertThat(checked.view().supported()).isEqualTo(!cause.equals("UNSUPPORTED_VERSION"));
    }

    /**
     * The hint is for a failure on an address the cluster named. Here the brokers advertise the bootstrap
     * addresses themselves, so the timeout is in reaching them, not in what they advertise.
     */
    @Test
    void aTimeoutOnTheBootstrapAddressIsNotBlamedOnAdvertisedListeners() {
        doThrow(refused(ErrorReasons.UNREACHABLE, "k1:9092", new java.net.SocketTimeoutException("timed out")))
                .when(gateway)
                .verify(any(), any(), any(), any());
        accepts = true;

        var failure = registrar.check(plaintext("k1")).view().failure();

        assertThat(failure.cause()).isEqualTo("TIMEOUT");
        assertThat(failure.message()).doesNotContain("advertise");
        assertThat(failure.next()).doesNotContain("advertised.listeners");
    }

    @Test
    void aTimeoutOnAnAddressTheClusterNamedSaysTheBrokersAdvertiseAnUnreachableAddress() {
        doThrow(refused(ErrorReasons.UNREACHABLE, "elsewhere:9092", new java.net.SocketTimeoutException("timed out")))
                .when(gateway)
                .verify(any(), any(), any(), any());
        accepts = true;

        var failure = registrar.check(plaintext("k1")).view().failure();

        assertThat(failure.cause()).isEqualTo("ADVERTISED_UNREACHABLE");
        assertThat(failure.message()).startsWith("Brokers advertise addresses Rahdar cannot reach.");
        assertThat(failure.next()).contains("bootstrap server answered").contains("advertised.listeners");
    }

    /** A broker whose SASL login fails is never described as one that advertises an unreachable address. */
    @Test
    void aRejectedLoginIsNotAnAdvertisedAddress() {
        doThrow(refused(ErrorReasons.CREDENTIALS_REJECTED, "k1:9092", null))
                .when(gateway)
                .verify(any(), any(), any(), any());
        accepts = true;

        var failure = registrar.check(plaintext("k1")).view().failure();

        assertThat(failure.cause()).isEqualTo("AUTHENTICATION");
        assertThat(failure.next()).contains("user name").doesNotContain("advertised.listeners");
    }

    @Test
    void aTimeoutWithNothingListeningAtTheBootstrapServerIsAboutTheBootstrapServer() {
        doThrow(refused(ErrorReasons.UNREACHABLE, new java.net.SocketTimeoutException("timed out")))
                .when(gateway)
                .verify(any(), any(), any(), any());
        accepts = false;

        var failure = registrar.check(plaintext("k1")).view().failure();

        assertThat(failure.cause()).isEqualTo("TIMEOUT");
        assertThat(failure.next()).doesNotContain("advertised.listeners").contains("reachable from Rahdar");
    }

    @Test
    void aNameThatDoesNotResolveIsNotMistakenForAnAdvertisedAddress() {
        doThrow(refused(ErrorReasons.UNREACHABLE, new java.net.UnknownHostException("k1")))
                .when(gateway)
                .verify(any(), any(), any(), any());
        accepts = true;

        assertThat(registrar.check(plaintext("k1")).view().failure().next()).doesNotContain("advertised.listeners");
    }

    @Test
    void anAuthorizationFailureSaysTheAccountWasAccepted() {
        doThrow(refused(ErrorReasons.NOT_AUTHORIZED, null)).when(gateway).verify(any(), any(), any(), any());

        assertThat(registrar.check(plaintext("k1")).view().failure().message()).contains("accepted");
    }

    // ---- editing --------------------------------------------------------------------------------------------

    private UUID storedScram() {
        UUID id = UUID.randomUUID();
        when(connections.findById(id))
                .thenReturn(Optional.of(new KafkaConnectionEntity(
                        id, "k1:9092", KafkaOptions.SASL_SSL, KafkaOptions.SCRAM_SHA_512, null)));
        when(settings.coreSettings(id)).thenReturn(new CoreConnectionSettings(id, "app", "stored-pw", null, true));
        return id;
    }

    @Test
    void anOmittedSecretKeepsTheStoredOneWhenNothingAboutTheDestinationChanged() {
        UUID id = storedScram();

        Resolved resolved = registrar.edited(
                id, new KafkaConnectionUpdate(KafkaModule.SYSTEM, null, null, null, null, null, "renamed-client"));

        KafkaConnection connection = (KafkaConnection) resolved.connection();
        assertThat(connection.credentials().password()).isEqualTo("stored-pw");
        assertThat(connection.clientId()).isEqualTo("renamed-client");
        assertThat(resolved.account()).isNull();
    }

    @Test
    void aNewServerNeedsTheSecretAgain() {
        UUID id = storedScram();

        assertThatThrownBy(() -> registrar.edited(
                        id,
                        new KafkaConnectionUpdate(
                                KafkaModule.SYSTEM, List.of("k1:9092", "k9:9092"), null, null, null, null, null)))
                .hasMessageContaining("Enter the password again");
    }

    @Test
    void aNewUserNameNeedsTheSecretAgain() {
        UUID id = storedScram();

        assertThatThrownBy(() -> registrar.edited(
                        id,
                        new KafkaConnectionUpdate(
                                KafkaModule.SYSTEM,
                                null,
                                null,
                                null,
                                new KafkaCredentials("someone", null, null),
                                null,
                                null)))
                .hasMessageContaining("Enter the password again");
    }

    @Test
    void aRotatedPasswordIsStoredAndUsedForTheCheck() {
        UUID id = storedScram();

        Resolved resolved = registrar.edited(
                id,
                new KafkaConnectionUpdate(
                        KafkaModule.SYSTEM, null, null, null, new KafkaCredentials("app", "new-pw", null), null, null));

        assertThat(((KafkaConnection) resolved.connection()).credentials().password())
                .isEqualTo("new-pw");
        assertThat(resolved.account().secret()).isEqualTo("new-pw");
    }

    // ---- OAuth client ---------------------------------------------------------------------------------------

    private static final String TOKEN_URL = "https://login.example/token";

    private static KafkaCredentials oauth(String url, String client, String secret) {
        return new KafkaCredentials(null, null, null, new KafkaOAuth(url, client, secret, "kafka"));
    }

    private static KafkaConnectionUpdate signIn(List<String> servers, KafkaCredentials credentials) {
        return new KafkaConnectionUpdate(KafkaModule.SYSTEM, servers, null, null, credentials, null, null);
    }

    private UUID storedClient() {
        UUID id = UUID.randomUUID();
        when(connections.findById(id))
                .thenReturn(Optional.of(new KafkaConnectionEntity(
                                id, "k1:9092", KafkaOptions.SASL_SSL, KafkaOptions.OAUTHBEARER, null)
                        .withOAuth(TOKEN_URL, "rahdar", new byte[] {5}, "kafka", Map.of("logicalCluster", "lkc-1"))));
        when(settings.coreSettings(id)).thenReturn(new CoreConnectionSettings(id, null, null, null, true));
        when(oauthSecrets.client(eq(id), any(), any()))
                .thenReturn(Optional.of(new KafkaOAuthTokens.Client(
                        TOKEN_URL, "rahdar", "stored-pw", "kafka", Map.of("logicalCluster", "lkc-1"))));
        return id;
    }

    @Test
    void whatGoesBesideTheTokenIsKeptByAnEditThatNamesNoAccountAndReplacedByOneThatDoes() {
        UUID id = storedClient();

        KafkaConnection kept = (KafkaConnection)
                registrar.edited(id, signIn(List.of("k1:9092"), null)).connection();
        KafkaConnection cleared = (KafkaConnection) registrar
                .edited(id, signIn(List.of("k1:9092"), oauth(TOKEN_URL, "rahdar", null)))
                .connection();

        assertThat(registrar.detail(id).oauthExtensions()).containsEntry("logicalCluster", "lkc-1");
        assertThat(kept.credentials().oauth().extensions()).containsEntry("logicalCluster", "lkc-1");
        assertThat(cleared.credentials().oauth().extensions()).isEmpty();
    }

    @Test
    void anEditWithAnExtensionThatHasNoValueIsRefused() {
        UUID id = storedClient();
        Map<String, String> beside = new HashMap<>();
        beside.put("logicalCluster", null);
        KafkaConnectionUpdate edit = signIn(
                List.of("k1:9092"),
                new KafkaCredentials(null, null, null, new KafkaOAuth(TOKEN_URL, "rahdar", null, null, beside)));

        assertThatThrownBy(() -> registrar.edited(id, edit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("logicalCluster needs a value");
    }

    @Test
    void anExtensionTheBrokersCouldNotBeSentIsRefused() {
        for (Map<String, String> beside :
                List.of(Map.of("logical_cluster", "a"), Map.of("auth", "a"), Map.of("logicalCluster", " "))) {
            KafkaCredentials given =
                    new KafkaCredentials(null, null, null, new KafkaOAuth(TOKEN_URL, "rahdar", "s", null, beside));
            assertThatThrownBy(() -> KafkaRegistrar.validated(sasl(KafkaOptions.OAUTHBEARER, given)))
                    .hasMessageContaining("credentials.oauth.extensions");
        }
    }

    @Test
    void anOauthClientNeedsAUrlAnIdAndASecretAndBelongsToOauthbearerOnly() {
        assertThat(KafkaRegistrar.validated(sasl(KafkaOptions.OAUTHBEARER, oauth(TOKEN_URL, "rahdar", "s"))))
                .isNotNull();
        assertThatThrownBy(() -> KafkaRegistrar.validated(sasl(KafkaOptions.PLAIN, oauth(TOKEN_URL, "rahdar", "s"))))
                .hasMessageContaining("only for OAUTHBEARER");
        assertThatThrownBy(() -> KafkaRegistrar.validated(
                        sasl(KafkaOptions.OAUTHBEARER, oauth("ftp://login.example", "rahdar", "s"))))
                .hasMessageContaining("http or https");
        assertThatThrownBy(() -> KafkaRegistrar.validated(
                        sasl(KafkaOptions.OAUTHBEARER, oauth("https://u:p@login.example", "rahdar", "s"))))
                .hasMessageContaining("must not contain an account");
        assertThatThrownBy(() -> KafkaRegistrar.validated(sasl(KafkaOptions.OAUTHBEARER, oauth(TOKEN_URL, " ", "s"))))
                .hasMessageContaining("clientId");
        assertThatThrownBy(() ->
                        KafkaRegistrar.validated(sasl(KafkaOptions.OAUTHBEARER, oauth(TOKEN_URL, "rahdar", null))))
                .hasMessageContaining("clientSecret");
        assertThatThrownBy(() -> KafkaRegistrar.validated(sasl(
                        KafkaOptions.OAUTHBEARER,
                        new KafkaCredentials(null, null, "t", new KafkaOAuth(TOKEN_URL, "rahdar", "s", null)))))
                .hasMessageContaining("one of the two");
    }

    @Test
    void theTokenEndpointIsCheckedByTheEndpointPolicyAndAuditedWithoutTheSecret() {
        KafkaConnection connection = sasl(KafkaOptions.OAUTHBEARER, oauth(TOKEN_URL, "rahdar", "hidden-value"));

        assertThat(registrar.endpoints(connection)).containsEntry("credentials.oauth.tokenUrl", TOKEN_URL);
        assertThat(registrar.auditParams(connection))
                .containsEntry("account", "rahdar")
                .containsEntry("oauthTokenUrl", TOKEN_URL);
        assertThat(registrar.auditParams(connection).toString()).doesNotContain("hidden-value");
        assertThat(connection.toString()).doesNotContain("hidden-value");
        assertThat(registrar.accountOf(connection)).isNull();
    }

    @Test
    void aRefusedClientFailsTheCheckBeforeAnyBrokerIsAsked() {
        when(tokens.token(any())).thenThrow(refused(ErrorReasons.CREDENTIALS_REJECTED, null));

        ConnectionCheck check = registrar
                .check(sasl(KafkaOptions.OAUTHBEARER, oauth(TOKEN_URL, "rahdar", "s")))
                .view();

        assertThat(check.failure().cause()).isEqualTo("AUTHENTICATION");
        assertThat(check.failure().next()).contains("client id");
        verifyNoInteractions(gateway);
    }

    @Test
    void theStoredClientSecretIsKeptOnlyWhereItAlreadyWent() {
        UUID id = storedClient();

        for (KafkaConnectionUpdate same : List.of(
                signIn(null, null),
                signIn(null, oauth(TOKEN_URL, "rahdar", null)),
                signIn(null, oauth(TOKEN_URL, "rahdar", " ")))) {
            Resolved kept = registrar.edited(id, same);
            assertThat(((KafkaConnection) kept.connection())
                            .credentials()
                            .oauth()
                            .clientSecret())
                    .isEqualTo("stored-pw");
            assertThat(kept.account().secret()).isNull();
        }
        for (KafkaConnectionUpdate elsewhere : List.of(
                signIn(List.of("k9:9092"), null),
                signIn(null, oauth("https://other.example/token", "rahdar", null)),
                signIn(null, oauth(TOKEN_URL, "someone", null)))) {
            assertThatThrownBy(() -> registrar.edited(id, elsewhere))
                    .hasMessageContaining("Enter the client secret again");
        }
        Resolved rotated = registrar.edited(id, signIn(null, oauth(TOKEN_URL, "rahdar", "new-pw")));
        assertThat(((KafkaConnection) rotated.connection())
                        .credentials()
                        .oauth()
                        .clientSecret())
                .isEqualTo("new-pw");
    }

    /** A replica without the OAuth columns would send a DATA credential to the brokers as the token. */
    @Test
    void theClientSecretIsSealedOnTheConnectionAndNeverStoredAsTheAccount() {
        UUID id = UUID.randomUUID();
        when(connections.findById(id)).thenReturn(Optional.empty());
        when(oauthSecrets.seal(id, "s")).thenReturn(new byte[] {4});
        KafkaConnection connection = sasl(KafkaOptions.OAUTHBEARER, oauth(TOKEN_URL, "rahdar", "s"));

        registrar.store(id, connection);

        ArgumentCaptor<KafkaConnectionEntity> saved = ArgumentCaptor.forClass(KafkaConnectionEntity.class);
        verify(connections).save(saved.capture());
        assertThat(saved.getValue().getOauthSecret()).containsExactly(4);
        assertThat(saved.getValue().getOauthClientId()).isEqualTo("rahdar");
        assertThat(registrar.accountOf(connection)).isNull();
    }

    /** What a release without the OAuth columns stored after them is the account. */
    @Test
    void columnsLeftBehindByAnOlderReplicaAreNotTheAccount() {
        CoreConnectionSettings none = new CoreConnectionSettings(UUID.randomUUID(), null, null, null, true);
        CoreConnectionSettings account = new CoreConnectionSettings(UUID.randomUUID(), "app", "pw", null, true);
        KafkaConnectionEntity client = new KafkaConnectionEntity(
                        UUID.randomUUID(), "k1:9092", KafkaOptions.SASL_SSL, KafkaOptions.OAUTHBEARER, null)
                .withOAuth(TOKEN_URL, "rahdar", new byte[] {5}, null, null);
        KafkaConnectionEntity scram = new KafkaConnectionEntity(
                        UUID.randomUUID(), "k1:9092", KafkaOptions.SASL_SSL, KafkaOptions.SCRAM_SHA_512, null)
                .withOAuth(TOKEN_URL, "rahdar", new byte[] {5}, null, null);

        assertThat(KafkaOAuthSecrets.inUse(client, none)).isTrue();
        assertThat(KafkaOAuthSecrets.inUse(client, account)).isFalse();
        assertThat(KafkaOAuthSecrets.inUse(scram, account)).isFalse();
    }

    @Test
    void aStoredClientSecretNeverBecomesAToken() {
        UUID id = storedClient();

        assertThatThrownBy(() -> registrar.edited(id, signIn(null, new KafkaCredentials(null, null, null))))
                .hasMessageContaining("Enter the token again");
        Resolved token = registrar.edited(id, signIn(null, new KafkaCredentials(null, null, "a-token")));
        assertThat(((KafkaConnection) token.connection()).credentials().oauth()).isNull();
        assertThat(token.account().username()).isNull();
    }

    @Test
    void movingToAPlainProtocolClearsTheStoredAccount() {
        UUID id = storedScram();

        Resolved resolved = registrar.edited(
                id,
                new KafkaConnectionUpdate(KafkaModule.SYSTEM, null, KafkaOptions.PLAINTEXT, null, null, null, null));

        assertThat(((KafkaConnection) resolved.connection()).credentials()).isNull();
        assertThat(resolved.account().secret()).isNull();
    }

    @Test
    void aNewRegistryCredentialIsUsedAndTheStoredOneIsNotOpened() {
        UUID id = storedConfluent();

        Resolved resolved = registrar.edited(
                id,
                new KafkaConnectionUpdate(
                        KafkaModule.SYSTEM,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "confluent",
                        "https://other.example",
                        "user:new"));

        KafkaConnection connection = (KafkaConnection) resolved.connection();
        assertThat(connection.registryUrl()).isEqualTo("https://other.example");
        assertThat(connection.registryCredentials()).isEqualTo("user:new");
        verify(registrySecrets, never()).open(any(), any());
    }

    @Test
    void changingTheRegistryRefusesToSendTheStoredCredential() {
        UUID id = storedConfluent();

        assertThatThrownBy(() -> registrar.edited(
                        id,
                        new KafkaConnectionUpdate(
                                KafkaModule.SYSTEM,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                "confluent",
                                "https://other",
                                null)))
                .hasMessageContaining("Enter the registry credential again");
        verify(registrySecrets, never()).open(any(), any());
    }

    @Test
    void anUnchangedRegistryKeepsTheStoredCredentialAndClearingDropsIt() {
        UUID id = storedConfluent();
        when(registrySecrets.open(id, new byte[] {9})).thenReturn("user:stored");

        KafkaConnection kept = (KafkaConnection) registrar
                .edited(
                        id,
                        new KafkaConnectionUpdate(
                                KafkaModule.SYSTEM, null, null, null, null, null, "renamed", null, null, null))
                .connection();
        KafkaConnection cleared = (KafkaConnection) registrar
                .edited(
                        id,
                        new KafkaConnectionUpdate(
                                KafkaModule.SYSTEM, null, null, null, null, null, null, "none", null, null))
                .connection();

        assertThat(kept.registryCredentials()).isEqualTo("user:stored");
        assertThat(kept.registryUrl()).isEqualTo("https://registry.example");
        assertThat(cleared.registryKind()).isEqualTo(KafkaOptions.REGISTRY_NONE);
        assertThat(cleared.registryCredentials()).isNull();
        assertThat(cleared.registryUrl()).isNull();
    }

    @Test
    void aConfluentCredentialIsSealedBeforeItIsStoredAndANoneIsNot() {
        UUID id = UUID.randomUUID();
        when(connections.findById(id)).thenReturn(Optional.empty());
        when(registrySecrets.seal(id, "user:secret")).thenReturn(new byte[] {3});

        registrar.store(
                id,
                new KafkaConnection(
                        KafkaModule.SYSTEM,
                        List.of("k1:9092"),
                        KafkaOptions.PLAINTEXT,
                        null,
                        null,
                        null,
                        null,
                        "confluent",
                        "https://r",
                        "user:secret"));
        registrar.store(id, plaintext("k1"));

        verify(connections)
                .save(argThat(row -> "confluent".equals(row.getRegistryKind())
                        && Arrays.equals(new byte[] {3}, row.getRegistrySecret())));
        verify(registrySecrets).seal(id, "user:secret");
        verify(registrySecrets, never()).seal(id, null);
    }

    @Test
    void aStoredRegistryIsReportedWithoutItsCredential() {
        UUID id = storedConfluent();

        KafkaConnectionDetail detail = registrar.detail(id);

        assertThat(detail.registryKind()).isEqualTo("confluent");
        assertThat(detail.registryUrl()).isEqualTo("https://registry.example");
        assertThat(detail.registrySecretStored()).isTrue();
        assertThat(detail.toString()).doesNotContain("user:stored");
    }

    private UUID storedConfluent() {
        UUID id = UUID.randomUUID();
        when(connections.findById(id))
                .thenReturn(Optional.of(new KafkaConnectionEntity(id, "k1:9092", KafkaOptions.PLAINTEXT, null, null)
                        .withRegistry("confluent", "https://registry.example", new byte[] {9})));
        when(settings.coreSettings(id)).thenReturn(new CoreConnectionSettings(id, null, null, null, false));
        return id;
    }

    // ---- Kafka Connect endpoint -------------------------------------------------------------------------------

    private static KafkaConnection withConnect(String url, String credentials) {
        return new KafkaConnection(
                KafkaModule.SYSTEM,
                List.of("k1:9092"),
                KafkaOptions.PLAINTEXT,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                url,
                credentials);
    }

    private UUID storedConnect() {
        UUID id = UUID.randomUUID();
        when(connections.findById(id))
                .thenReturn(Optional.of(new KafkaConnectionEntity(id, "k1:9092", KafkaOptions.PLAINTEXT, null, null)
                        .withConnect("https://connect.example", new byte[] {7})));
        when(settings.coreSettings(id)).thenReturn(new CoreConnectionSettings(id, null, null, null, false));
        when(connectSecrets.open(id, new byte[] {7})).thenReturn("ops:stored");
        return id;
    }

    @Test
    void aConnectUrlIsAnEndpointTheEndpointPolicyChecksAtRegistration() {
        assertThat(registrar.endpoints(withConnect("https://connect.example:8083", null)))
                .containsEntry("connectUrl", "https://connect.example:8083");
        assertThat(registrar.endpoints(withConnect(null, null))).doesNotContainKey("connectUrl");
        assertThat(registrar.endpoints(withConnect(" ", null))).doesNotContainKey("connectUrl");
    }

    @Test
    void aConnectUrlMustBeHttpWithoutAnAccount() {
        assertThat(KafkaRegistrar.validated(withConnect("https://connect.example:8083", null)))
                .isNotNull();
        assertThat(KafkaRegistrar.validated(withConnect(null, null))).isNotNull();
        assertThatThrownBy(() -> KafkaRegistrar.validated(withConnect("ftp://connect.example", null)))
                .hasMessageContaining("connectUrl must be an http or https URL");
        assertThatThrownBy(() -> KafkaRegistrar.validated(withConnect("https://admin:hunter2@connect.example", null)))
                .hasMessageContaining("connectUrl must not contain an account")
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void theConnectCredentialIsSealedAndOnlyItsPresenceIsStored() {
        UUID id = UUID.randomUUID();
        when(connectSecrets.seal(id, "ops:secret")).thenReturn(new byte[] {5});

        registrar.store(id, withConnect("https://connect.example", "ops:secret"));

        verify(connections)
                .save(argThat(row -> "https://connect.example".equals(row.getConnectUrl())
                        && Arrays.equals(new byte[] {5}, row.getConnectSecret())));
    }

    @Test
    void aCredentialWithoutAUrlIsNotStored() {
        UUID id = UUID.randomUUID();

        registrar.store(id, withConnect(null, "ops:secret"));

        verify(connectSecrets, never()).seal(any(), any());
        verify(connections).save(argThat(row -> row.getConnectUrl() == null && row.getConnectSecret() == null));
    }

    @Test
    void aStoredConnectEndpointIsReportedWithoutItsCredential() {
        UUID id = storedConnect();

        KafkaConnectionDetail detail = registrar.detail(id);

        assertThat(detail.connectUrl()).isEqualTo("https://connect.example");
        assertThat(detail.connectSecretStored()).isTrue();
        assertThat(detail.toString()).doesNotContain("ops:stored");
    }

    @Test
    void theConnectCredentialNeverReachesTheAuditParametersOrToString() {
        KafkaConnection connection = withConnect("https://connect.example", "ops:secret-value");

        assertThat(registrar.auditParams(connection).toString()).doesNotContain("secret-value");
        assertThat(registrar.auditParams(connection)).containsEntry("connectSecretStored", true);
        assertThat(connection.toString()).doesNotContain("secret-value");
        assertThat(new KafkaConnectionUpdate(
                                KafkaModule.SYSTEM,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                "https://connect.example",
                                "ops:secret-value")
                        .toString())
                .doesNotContain("secret-value");
    }

    @Test
    void anEditThatLeavesConnectOutKeepsTheStoredUrlAndCredential() {
        UUID id = storedConnect();

        KafkaConnection connection = (KafkaConnection) registrar
                .edited(id, new KafkaConnectionUpdate(KafkaModule.SYSTEM, null, null, null, null, null, "renamed"))
                .connection();

        assertThat(connection.connectUrl()).isEqualTo("https://connect.example");
        assertThat(connection.connectCredentials()).isEqualTo("ops:stored");
    }

    @Test
    void anEmptyConnectCredentialKeepsTheStoredOne() {
        UUID id = storedConnect();

        KafkaConnection connection = (KafkaConnection)
                registrar.edited(id, editConnect("https://connect.example", "")).connection();

        assertThat(connection.connectCredentials()).isEqualTo("ops:stored");
    }

    @Test
    void anEmptyConnectUrlClearsTheEndpointAndItsCredential() {
        UUID id = storedConnect();

        KafkaConnection connection =
                (KafkaConnection) registrar.edited(id, editConnect("", null)).connection();

        assertThat(connection.connectUrl()).isNull();
        assertThat(connection.connectCredentials()).isNull();
    }

    @Test
    void aNewConnectUrlNeedsTheCredentialAgain() {
        UUID id = storedConnect();

        assertThatThrownBy(() -> registrar.edited(id, editConnect("https://elsewhere.example", null)))
                .hasMessageContaining("Enter the Connect credential again");
        KafkaConnection connection = (KafkaConnection) registrar
                .edited(id, editConnect("https://elsewhere.example", "ops:new"))
                .connection();
        assertThat(connection.connectCredentials()).isEqualTo("ops:new");
    }

    private static KafkaConnectionUpdate editConnect(String url, String credentials) {
        return new KafkaConnectionUpdate(
                KafkaModule.SYSTEM, null, null, null, null, null, null, null, null, null, url, credentials);
    }

    @Test
    void aRequestMayCarryAtMostThirtyTwoBootstrapServers() {
        List<String> many =
                IntStream.rangeClosed(1, 33).mapToObj(n -> "k" + n + ":9092").toList();

        assertThat(KafkaRegistrar.parse(many.subList(0, 32))).hasSize(32);
        assertThatThrownBy(() -> KafkaRegistrar.parse(many))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("At most 32");
    }

    @Test
    void onlyTheFirstThreeBootstrapServersAreProbedAndTogetherNotOneAfterAnother() {
        doThrow(refused(ErrorReasons.UNREACHABLE, new java.net.SocketTimeoutException("timed out")))
                .when(gateway)
                .verify(any(), any(), any(), any());
        AtomicInteger probed = new AtomicInteger();
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        CountDownLatch overlapping = new CountDownLatch(3);
        KafkaRegistrar slow = new KafkaRegistrar(
                gateway,
                BrokerDrivers.load(),
                connections,
                settings,
                _ -> {
                    probed.incrementAndGet();
                    maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                    overlapping.countDown();
                    try {
                        // Released once every probe has entered, so a serial probe cannot finish the others.
                        overlapping.await(2, TimeUnit.SECONDS);
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    } finally {
                        inFlight.decrementAndGet();
                    }
                    return false;
                },
                registrySecrets,
                connectSecrets,
                oauthSecrets,
                tokens);
        String[] servers =
                IntStream.rangeClosed(1, 10).mapToObj(n -> "k" + n + ":9092").toArray(String[]::new);

        var failure = slow.check(plaintext(servers)).view().failure();

        assertThat(failure.next()).doesNotContain("advertised.listeners");
        assertThat(probed).hasValue(3);
        assertThat(maxInFlight).as("three probes at once, not ten in turn").hasValue(3);
    }
}
