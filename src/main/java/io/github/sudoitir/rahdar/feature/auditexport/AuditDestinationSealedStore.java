package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.security.TableSealedStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The sealed secrets of the destinations, for a rotation of the key. */
@Component
class AuditDestinationSealedStore extends TableSealedStore {

    AuditDestinationSealedStore(JdbcTemplate jdbc) {
        super(jdbc, "audit_destination", "id");
    }
}
