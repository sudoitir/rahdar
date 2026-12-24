package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.security.TableSealedStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The sealed private keys of uploaded certificates, for key rotation (ADR-0132). */
@Component
class CertificateSealedStore extends TableSealedStore {

    CertificateSealedStore(JdbcTemplate jdbc) {
        super(jdbc, "tls_certificate", "id");
    }

    @Override
    public boolean reachesBrokers() {
        return true;
    }
}
