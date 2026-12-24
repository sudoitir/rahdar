package io.github.sudoitir.rahdar.feature.auditexport.wire;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.auditexport.wire.TlsReceiver.Identity;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TlsTrustTest {

    @Test
    void onlyTheCertificatesOfAFileAreKept(@TempDir Path dir) throws Exception {
        String one = Identity.create(dir, "one", "dns:one.example").pem();
        String two = Identity.create(dir, "two", "dns:two.example").pem();

        String kept = TlsTrust.certificatesOnly("made by alice\n" + one + "# the other\n" + two);

        assertThat(kept).isEqualTo((one + two).strip());
        assertThat(TlsTrust.certificatesOnly(kept)).isEqualTo(kept);
        assertThat(TlsTrust.fingerprints(kept)).hasSize(2);
        assertThat(TlsTrust.certificatesOnly(" ")).isNull();
    }

    @Test
    void aPrivateKeyBesideTheCertificateIsRefusedAndNotRepeated(@TempDir Path dir) throws Exception {
        String certificate = Identity.create(dir, "one", "dns:one.example").pem();

        for (String kind : new String[] {"PRIVATE KEY", "RSA PRIVATE KEY", "EC PRIVATE KEY", "ENCRYPTED PRIVATE KEY"}) {
            String key = "-----BEGIN " + kind + "-----\nc2VjcmV0\n-----END " + kind + "-----\n";
            assertThatThrownBy(() -> TlsTrust.certificatesOnly(certificate + key))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("settings.caPem: ")
                    .hasMessageNotContaining("c2VjcmV0");
        }
    }
}
