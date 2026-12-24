package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What an upload may hold, and that nothing of the key is ever said back. */
class CertificateMaterialTest {

    @TempDir
    static Path dir;

    private static TestAuthority rsa;
    private static TestAuthority ec;

    @BeforeAll
    static void authorities() throws Exception {
        rsa = TestAuthority.create(dir, "rsa", "RSA");
        ec = TestAuthority.create(dir, "ec", "EC");
    }

    @Test
    void readsAuthoritiesAndAClientCertificateOfEitherAlgorithm() {
        for (TestAuthority a : new TestAuthority[] {rsa, ec}) {
            CertificateMaterial read = CertificateMaterial.read(a.authorityPem(), a.chainPem(), a.keyPem(), null);

            assertThat(read.clientFacts().orElseThrow().subject()).isEqualTo("CN=localhost");
            assertThat(read.authorityFacts())
                    .singleElement()
                    .satisfies(f -> assertThat(f.subject()).startsWith("CN=Test CA"));
            assertThat(read.expiresAt()).isAfter(Instant.now());
            assertThat(CertificateMaterial.read(read.authoritiesPem(), read.chainPem(), read.keyPem(), null))
                    .isEqualTo(read);
            assertThat(read.toString()).doesNotContain("PRIVATE").doesNotContain("CN=");
        }
    }

    @Test
    void readsTheKeyFromTheCertificatesOwnFile() {
        assertThat(CertificateMaterial.read(null, rsa.keyPem() + rsa.chainPem(), null, null))
                .isEqualTo(CertificateMaterial.read(null, rsa.chainPem(), rsa.keyPem(), null));
    }

    @Test
    void readsAnEd25519KeyAndAnEncryptedOneWithItsPassword() throws Exception {
        TestAuthority ed = TestAuthority.create(dir, "ed", "Ed25519");
        assertThat(CertificateMaterial.read(null, ed.chainPem(), ed.keyPem(), null)
                        .key())
                .isNotNull();

        String password = UUID.randomUUID().toString();
        String encrypted = encrypted(rsa, password);
        assertThat(CertificateMaterial.read(null, rsa.chainPem(), encrypted, password))
                .isEqualTo(CertificateMaterial.read(null, rsa.chainPem(), rsa.keyPem(), null));
        refused(null, rsa.chainPem(), encrypted, "needs its password");
    }

    /** As people make them: {@code openssl pkcs8 -topk8}. */
    private static String encrypted(TestAuthority of, String password) throws Exception {
        Path plain = Files.writeString(dir.resolve("plain.pem"), of.keyPem());
        Path sealed = dir.resolve("sealed.pem");
        Process openssl;
        try {
            openssl = new ProcessBuilder(
                            "openssl",
                            "pkcs8",
                            "-topk8",
                            "-in",
                            plain.toString(),
                            "-out",
                            sealed.toString(),
                            "-passout",
                            "pass:" + password)
                    .inheritIO()
                    .start();
        } catch (IOException e) {
            return Assumptions.abort("openssl is not installed");
        }
        assertThat(openssl.waitFor()).isZero();
        return Files.readString(sealed);
    }

    @Test
    void severalAuthoritiesAreAllTrusted() {
        assertThat(CertificateMaterial.read(rsa.authorityPem() + ec.authorityPem(), null, null, null)
                        .authorities())
                .hasSize(2);
    }

    @Test
    void refusesWhatCannotWorkWithoutQuotingIt() {
        String key = rsa.keyPem();
        refused(null, " ", null, "Give the authorities");
        refused(null, rsa.chainPem(), null, "go together");
        refused(rsa.authorityPem(), null, key, "go together");
        refused("not a certificate", null, null, "not readable PEM");
        refused(null, rsa.chainPem(), ec.keyPem(), "not the client certificate's");
        refused(null, rsa.chainPem(), "nonsense", "not readable");
        refused(rsa.authorityPem() + key, null, null, "hold a private key");
        refused(null, rsa.chainPem() + key, key, "hold a private key");
        refused(null, rsa.chainPem() + key.substring(0, 200), null, "cut off");
    }

    private static void refused(String authorities, String chain, String key, String says) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> CertificateMaterial.read(authorities, chain, key, null))
                .withMessageContaining(says)
                .satisfies(e ->
                        assertThat(e.getMessage()).doesNotContain("nonsense").doesNotContain("MII"));
    }
}
