package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerNotifications;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CertificateContent;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CertificateView;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** An uploaded certificate is what a connection that names it uses, from the upload to its deletion. */
@SpringBootTest
class CertificateServiceIntegrationTest extends PostgresIntegrationTest {

    @TempDir
    static Path dir;

    private static TestAuthority a;
    private static TestAuthority b;

    @Autowired
    CertificateService service;

    @Autowired
    CertificateBundles bundles;

    @Autowired
    SslBundles registry;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoSpyBean
    BrokerGateway gateway;

    @MockitoSpyBean
    BrokerNotifications notifications;

    private final String name = "cert-" + UUID.randomUUID();
    private final UUID clusterId = UUID.randomUUID();

    @BeforeAll
    static void authorities() throws Exception {
        a = TestAuthority.create(dir, "a", "EC");
        b = TestAuthority.create(dir, "b", "EC");
    }

    @BeforeEach
    void signIn() {
        signInWith(Grant.ScopeType.GLOBAL, null);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM broker_tls WHERE cluster_id = ?", clusterId);
        jdbc.update("DELETE FROM cluster WHERE id = ?", clusterId);
        jdbc.update("DELETE FROM tls_certificate WHERE name = ?", name);
    }

    @Test
    void aConnectionTrustsWhatWasUploadedUntilItIsReplacedOrDeleted() throws Exception {
        CertificateView created = service.create(name, trusting(a));
        assertThat(reaches(a)).isTrue();
        assertThat(reaches(b)).isFalse();

        AtomicInteger rebuilt = new AtomicInteger();
        registry.addBundleUpdateHandler(name, bundle -> rebuilt.incrementAndGet());
        service.replace(created.id(), trusting(b));
        assertThat(rebuilt).hasValue(1);
        assertThat(reaches(a)).isFalse();
        assertThat(reaches(b)).isTrue();

        service.delete(created.id());
        assertThat(reaches(b)).isFalse();

        service.create(name, trusting(a));
        assertThat(reaches(a)).isTrue();
    }

    @Test
    void thePrivateKeyIsSealedAndUsedAndNeverShown() throws Exception {
        CertificateView created = service.create(name, new CertificateContent(null, a.chainPem(), a.keyPem(), null));

        byte[] sealed = jdbc.queryForObject("SELECT sealed FROM tls_certificate WHERE name = ?", byte[].class, name);
        assertThat(new String(sealed, StandardCharsets.ISO_8859_1)).doesNotContain("PRIVATE KEY");
        assertThat(created.toString()).doesNotContain("PRIVATE KEY");
        assertThat(jdbc.queryForList(
                        "SELECT params::text FROM audit_event WHERE action = 'CERTIFICATE_CREATE' AND target_name = ?",
                        String.class,
                        name))
                .singleElement()
                .satisfies(p ->
                        assertThat(p).contains(created.client().fingerprint()).doesNotContain("BEGIN"));
        assertThat(registry.getBundle(name).getManagers().getKeyManagers()).isNotEmpty();
        assertThat(registry.getBundle(name).getStores().getKeyStore().size()).isEqualTo(1);
    }

    @Test
    void anotherReplicaTakesTheChangeFromTheDatabase() throws Exception {
        service.create(name, trusting(a));
        jdbc.update(
                "UPDATE tls_certificate SET authorities = ?, updated_at = now() WHERE name = ?",
                b.authorityPem(),
                name);

        bundles.reload();

        assertThat(reaches(b)).isTrue();
    }

    @Test
    void aReplacementConnectsTheClustersThatUseItAgain() {
        CertificateView created = service.create(name, trusting(a));
        jdbc.update("INSERT INTO cluster (id, name, system) VALUES (?, ?, 'kafka')", clusterId, "uses-" + clusterId);
        jdbc.update("INSERT INTO broker_tls (cluster_id, truststore_ref) VALUES (?, ?)", clusterId, name);

        service.replace(created.id(), trusting(b));

        verify(gateway, timeout(5_000)).rereadBrokers(clusterId);
        verify(notifications, timeout(5_000)).forget(clusterId);
    }

    @Test
    void oneInUseIsNotDeletedAndATakenNameIsRefused() {
        CertificateView created = service.create(name, trusting(a));
        jdbc.update("INSERT INTO cluster (id, name, system) VALUES (?, ?, 'kafka')", clusterId, "uses-" + clusterId);
        jdbc.update("INSERT INTO broker_tls (cluster_id, truststore_ref) VALUES (?, ?)", clusterId, name);

        assertThatThrownBy(() -> service.delete(created.id()))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("uses-" + clusterId);
        assertThatThrownBy(() -> service.create(name, trusting(b))).isInstanceOf(ConflictException.class);
        assertThat(service.list())
                .filteredOn(v -> v.name().equals(name))
                .singleElement()
                .satisfies(v -> assertThat(v.clusters()).containsExactly("uses-" + clusterId));
    }

    @Test
    void someoneWhoManagesOneClusterMayNotChangeWhatAllOfThemTrust() {
        signInWith(Grant.ScopeType.CLUSTER, clusterId);

        assertThatThrownBy(() -> service.create(name, trusting(a))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.list()).isInstanceOf(AccessDeniedException.class);
    }

    private static CertificateContent trusting(TestAuthority authority) {
        return new CertificateContent(authority.authorityPem(), null, null, null);
    }

    private static void signInWith(Grant.ScopeType scope, UUID id) {
        RahdarPrincipal principal = new RahdarPrincipal(
                null, "test-admin", Set.of(new Grant(scope, id, Set.of(ClusterPermissions.CLUSTER_WRITE))), false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    /** Whether a connection using the bundle completes a handshake with a server that the authority vouches for. */
    private boolean reaches(TestAuthority authority) throws Exception {
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(authority.identity(), TestAuthority.PASSWORD);
        SSLContext server = SSLContext.getInstance("TLS");
        server.init(keys.getKeyManagers(), null, null);
        try (SSLServerSocket listening = (SSLServerSocket)
                server.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (SSLSocket accepted = (SSLSocket) listening.accept()) {
                    accepted.startHandshake();
                } catch (IOException e) {
                    // The client refused; it says so itself.
                }
            });
            SSLContext client = registry.getBundle(name).createSslContext();
            try (SSLSocket socket = (SSLSocket) client.getSocketFactory()
                    .createSocket(InetAddress.getLoopbackAddress(), listening.getLocalPort())) {
                socket.startHandshake();
                return true;
            } catch (SSLException e) {
                return false;
            }
        }
    }
}
